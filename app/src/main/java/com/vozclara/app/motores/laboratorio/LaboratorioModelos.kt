package com.vozclara.app.motores.laboratorio

import kotlinx.coroutines.cancelAndJoin
import com.vozclara.app.R
import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.util.Log
import com.vozclara.app.comun.RegistroRendimiento
import com.vozclara.app.comun.Temperaturas
import com.vozclara.app.datos.archivos.ArchivosAudio
import com.vozclara.app.datos.bd.Audio
import com.vozclara.app.motores.asr.AudioPcm
import com.vozclara.app.motores.asr.Cpu
import com.vozclara.app.motores.asr.MotorWhisperLocal
import com.vozclara.app.motores.asr.OpcionesAsr
import com.vozclara.app.motores.asr.vivo.ConfigVivo
import com.vozclara.app.motores.asr.vivo.FabricaVivo
import com.vozclara.app.motores.asr.vivo.LatenciaVivo
import com.vozclara.app.motores.asr.vivo.MotorTranscripcionVivo
import com.vozclara.app.motores.asr.vivo.MotorVivoFrases
import com.vozclara.app.motores.asr.vivo.MotorVivoLocal
import com.vozclara.app.motores.asr.vivo.MotorVivoSherpa
import com.vozclara.app.motores.asr.vivo.OyenteVivo
import com.vozclara.app.motores.asr.vivo.SelectorVivo
import com.vozclara.app.motores.asr.vivo.TextoVivo
import com.vozclara.app.motores.audio.PreparadorAsr
import com.vozclara.app.motores.modelos.GestorModelos
import com.vozclara.app.motores.modelos.ModeloWhisper
import com.vozclara.app.captura.AjustesGrabacion
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.coroutineContext

/** Cómo llega el audio a los modelos en vivo en el laboratorio. */
@Serializable
enum class ModoVivoLab {
    /** El audio de la grabación, a ritmo real (como si llegara del micrófono, sin pasar por el aire). */
    DIRECTO,
    /** Suena por el altavoz del móvil y se capta con su micrófono (como en las pruebas con el móvil). */
    ALTAVOZ,
}

/** Qué evaluar (Ajustes › Laboratorio de modelos). */
data class PeticionLab(
    val audio: Audio,
    val duracionS: Int,
    val grabacion: List<String>,
    val vivo: List<String>,
    val modoVivo: ModoVivoLab = ModoVivoLab.DIRECTO,
    /** Repasar las frases del vivo con Parakeet (como en la app); sin repaso se mide el modelo en vivo solo. */
    val repaso: Boolean = true,
    /** Los modelos Whisper, también sin KleidiAI (para comparar). */
    val compararKleidiai: Boolean = false,
    /** Corrección 16: modelo de referencia elegido (uno de [grabacion]); null = el más preciso del lote. */
    val referencia: String? = null,
    /** Corrección 16: matriz con el error de cada modelo frente a cada uno de los demás. */
    val matriz: Boolean = false,
    /** Corrección 16: añadir la transcripción fusionada de los modelos de grabación, evaluada como uno más. */
    val fusion: Boolean = false,
)

/**
 * Corrección 16: error por palabra de cada modelo (columna) frente a cada uno de los demás tomado como referencia
 * (fila). [errores][i][j] es el error de [nombres][j] frente a [nombres][i]; null en la diagonal.
 */
@Serializable
data class MatrizErrores(val nombres: List<String>, val errores: List<List<Float?>>) {
    /** Error medio de cada modelo frente a todos los demás (bajo = el que más coincide con el resto). */
    fun medias(): List<Float?> = nombres.indices.map { j ->
        errores.indices.filter { it != j }.mapNotNull { errores[it][j] }.takeIf { it.isNotEmpty() }?.average()?.toFloat()
    }

    companion object {
        fun de(nombres: List<String>, textos: List<String>): MatrizErrores = MatrizErrores(
            nombres, textos.indices.map { i -> textos.indices.map { j -> if (i == j) null else LogicaLaboratorio.wer(textos[i], textos[j]) } },
        )
    }
}

/** Resultado de un modelo. */
@Serializable
data class ResultadoLab(
    val modelo: String,
    val nombre: String,
    /** «grabación», «vivo», «vivo · altavoz»… */
    val tipo: String,
    val cargaMs: Long,
    val segundos: Float,
    /** × tiempo real (grabación); 0 en vivo (va siempre a ritmo real). */
    val velocidad: Float,
    /** Error por palabra frente a la referencia (null si es la referencia o no hay). */
    val wer: Float?,
    val texto: String,
    val temperaturas: String,
    /** Vivo: retraso medio (ms) entre el fin de una frase y su confirmación; null si no aplica. */
    val retrasoMs: Long? = null,
    val frases: Int? = null,
    val repasadas: Int? = null,
    val descartadoMs: Long? = null,
    val error: String? = null,
    val palabrasNuevas: List<String> = emptyList(),
)

@Serializable
data class EstadoLab(
    val enCurso: Boolean = false,
    val paso: String = "",
    /** 0–1 del total de modelos. */
    val progreso: Float = 0f,
    /** «Grabación X, de 12:30 a 13:30» */
    val ventana: String = "",
    val referencia: String? = null,
    val resultados: List<ResultadoLab> = emptyList(),
    /** Fallo de la evaluación entera (no de un modelo): se muestra siempre, aunque no se haya llegado a elegir el trozo. */
    val error: String? = null,
    /** c29: texto de la referencia tal como lo dio el modelo, y el que se usa ahora (corregido por el usuario o no). */
    val referenciaOriginal: String? = null,
    val textoReferencia: String? = null,
    /** Id del modelo de referencia (su tarjeta también recibe error si se corrige el texto). */
    val referenciaId: String? = null,
    /** Corrección 16: matriz de errores entre los modelos (si se pidió). */
    val matriz: MatrizErrores? = null,
)

/**
 * Recalcula el error de todos los resultados sin fallo frente a [referencia] (corregida por el usuario): también el del
 * modelo de referencia, que deja de ser «perfecto» por definición.
 */
fun reevaluarResultados(resultados: List<ResultadoLab>, referencia: String): List<ResultadoLab> = resultados.map { r ->
    if (r.error != null) r
    else r.copy(wer = LogicaLaboratorio.wer(referencia, r.texto), palabrasNuevas = LogicaLaboratorio.palabrasNuevas(referencia, r.texto).take(20))
}

/**
 * Laboratorio de modelos (corrección 11): toma un trozo al azar con voz continua de una grabación ([LogicaLaboratorio])
 * y lo transcribe con cada modelo elegido. Los de grabación, como una transcripción normal; los de vivo, simulando la
 * grabación (audio a ritmo real, o por el altavoz y el micrófono). Mide velocidad, carga, retraso, temperaturas y el
 * error por palabra frente al modelo de grabación más preciso del lote; cada modelo deja una línea en el registro de
 * rendimiento y los textos van a `laboratorio_modelos.log` (Ajustes › Laboratorio de modelos › Ver registro).
 */
@Singleton
class LaboratorioModelos @Inject constructor(
    @ApplicationContext private val contexto: Context,
    private val modelos: GestorModelos,
    private val archivos: ArchivosAudio,
    private val whisper: MotorWhisperLocal,
    private val registro: RegistroLaboratorios,
) {
    private val alcance = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _estado = MutableStateFlow(EstadoLab())
    val estado: StateFlow<EstadoLab> = _estado.asStateFlow()
    private var trabajo: Job? = null
    private val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }

    /** Trozo de la última evaluación (WAV 16 kHz mono) para escucharlo y corregir la referencia. */
    fun archivoTrozo(): File = File(contexto.filesDir, TROZO)
    private fun archivoUltima(): File = File(contexto.filesDir, ULTIMA)

    init {
        // La última evaluación sobrevive al cierre de la app (para escuchar el trozo y corregir la referencia otro día).
        runCatching { json.decodeFromString(EstadoLab.serializer(), archivoUltima().readText()) }.getOrNull()
            ?.let { _estado.value = it.copy(enCurso = false, paso = "") }
    }

    private fun guardarUltima() {
        runCatching { archivoUltima().writeText(json.encodeToString(EstadoLab.serializer(), _estado.value.copy(enCurso = false, paso = ""))) }
    }

    /** Recalcula la precisión de todos los modelos con el texto de referencia corregido y lo apunta en el registro. */
    fun reevaluar(referencia: String) {
        val e = _estado.value
        if (e.enCurso || e.resultados.isEmpty() || referencia.isBlank()) return
        val nuevos = reevaluarResultados(e.resultados, referencia)
        _estado.value = e.copy(resultados = nuevos, textoReferencia = referencia, error = null)
        guardarUltima()
        alcance.launch(Dispatchers.IO) {
            val corregida = referencia != e.referenciaOriginal
            escribirDetalle(buildString {
                append("\n=== ${fecha()} · reevaluación de ${e.ventana} con la referencia ")
                append(if (corregida) "corregida a mano" else "original").append('\n')
                if (corregida) append("  referencia: «").append(referencia).append("»\n")
                nuevos.filter { it.error == null }.sortedBy { it.wer ?: 1f }.forEach { r ->
                    append("  ").append(r.nombre).append(" (").append(r.tipo).append("): WER ")
                    append("%.1f %%".format(Locale.ROOT, (r.wer ?: 0f) * 100))
                    if (r.palabrasNuevas.isNotEmpty()) append(" · distintas: ").append(r.palabrasNuevas.joinToString(", "))
                    append('\n')
                }
            })
        }
    }

    fun archivoRegistro(): File = File(contexto.filesDir, REGISTRO)
    fun leerRegistro(): String = runCatching { archivoRegistro().takeIf { it.exists() }?.readText() }.getOrNull().orEmpty()
    fun borrarRegistro() { archivoRegistro().delete() }

    fun empezar(p: PeticionLab) {
        if (trabajo?.isActive == true) return
        // Respuesta inmediata en la pantalla, antes de que empiece la corrutina.
        _estado.value = EstadoLab(enCurso = true, paso = PREPARANDO)
        // Corrección 14: en primer plano mientras evalúa (con micrófono si el vivo va por el altavoz).
        ServicioLaboratorio.iniciar(contexto, microfono = p.modoVivo == ModoVivoLab.ALTAVOZ && p.vivo.isNotEmpty())
        trabajo = alcance.launch {
            val aviso = launch {
                val titulo = contexto.getString(R.string.ajustes_evaluacion)
                estado.collect { e ->
                    if (e.enCurso) registro.publicar(CLAVE_REGISTRO, AvanceLaboratorio(titulo, e.paso.ifBlank { e.ventana }, e.progreso) { parar() })
                }
            }
            try {
                evaluar(p)
            } catch (e: kotlinx.coroutines.CancellationException) {
                _estado.update { it.copy(enCurso = false, paso = "") }
                // Lo evaluado hasta «Parar» (o hasta cerrar la app) queda como última evaluación.
                runCatching { guardarUltima() }
                throw e
            } catch (e: Throwable) {
                Log.w(TAG, "Fallo del laboratorio", e)
                val texto = if (e is OutOfMemoryError) contexto.getString(R.string.eval_error_memoria) else textoError(e.message)
                runCatching { escribirDetalle("\n=== ${fecha()} · fallo de la evaluación (${p.audio.nombre}): ${e.javaClass.simpleName}: ${e.message}\n") }
                _estado.update { it.copy(enCurso = false, paso = "", error = texto) }
                guardarUltima()
            } finally {
                // Se espera a que el aviso acabe: un publicar() en curso no puede volver a apuntarlo tras terminar().
                kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { aviso.cancelAndJoin() }
                registro.terminar(CLAVE_REGISTRO)
            }
        }
    }

    fun parar() { trabajo?.cancel() }

    private suspend fun evaluar(p: PeticionLab) {
        _estado.value = EstadoLab(enCurso = true, paso = PREPARANDO)
        val wav = File(archivos.carpeta(p.audio.id), ArchivosAudio.NOMBRE_PCM16K)
        // Auditoría c31: «Parar» también corta la preparación del audio (antes había que esperar a que terminara).
        val durMs = withContext(Dispatchers.IO) {
            try {
                PreparadorAsr.preparar(contexto, archivos.absoluta(p.audio.rutaOriginal), wav, {}, { !isActive })
            } catch (e: InterruptedException) {
                ensureActive(); throw e
            }
        }
        // Ventana al azar con voz continua (sin silencios de más de 2 s).
        val ventanaMs = (p.duracionS * 1000L).coerceAtMost(durMs)
        val (desde, hasta) = withContext(Dispatchers.Default) { ComunLab.elegirVentana(wav, durMs, ventanaMs) }
        val textoVentana = "${p.audio.nombre} · ${hora(desde)}–${hora(hasta)}"
        _estado.update { it.copy(ventana = textoVentana) }
        withContext(Dispatchers.IO) { guardarTrozo(wav, desde, hasta) }
        val tareas = p.grabacion.flatMap { id ->
            val m = modelos.modelo(id)
            if (p.compararKleidiai && m?.esWhisper == true) listOf(id to true, id to false) else listOf(id to null)
        }.map { (id, k) -> Tarea(id, false, k) } + p.vivo.map { Tarea(it, true, null) }
        // Referencia: la elegida (corrección 16) o el modelo de grabación más preciso del lote.
        val referencia = p.referencia?.takeIf { it in p.grabacion }?.let { modelos.modelo(it) }
            ?: p.grabacion.mapNotNull { modelos.modelo(it) }
                .sortedWith(compareByDescending<ModeloWhisper> { it.precision }.thenBy { if (it.wer > 0f) it.wer else 99f }).firstOrNull()
        // Textos de los modelos de grabación para la fusión, con su peso (precisión del catálogo); la referencia primero.
        val paraFusion = ArrayList<Pair<ResultadoLab, Float>>()
        val resultados = ArrayList<ResultadoLab>()
        var refTexto: String? = null
        val cabecera = "\n=== ${fecha()} · $textoVentana (${ventanaMs / 1000} s) · vivo ${p.modoVivo.name.lowercase(Locale.ROOT)}" +
            (if (p.repaso) " con repaso" else " sin repaso") + " · referencia ${referencia?.nombre ?: "ninguna"}${Temperaturas.leer(contexto).texto()}\n"
        escribirDetalle(cabecera)
        // Primero la referencia, para poder dar el error de los demás según van terminando.
        val orden = tareas.sortedBy { if (!it.vivo && it.id == referencia?.id && it.kleidiai != false) 0 else 1 }
        for ((k, t) in orden.withIndex()) {
            coroutineContext.ensureActive()
            val m = modelos.modelo(t.id) ?: continue
            _estado.update { it.copy(paso = m.nombre, progreso = k.toFloat() / orden.size) }
            val r = try {
                if (t.vivo) vivo(m, wav, desde, hasta, p) else grabacion(m, wav, durMs, desde, hasta, t.kleidiai)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                Log.w(TAG, "Fallo con ${m.id}", e)
                val tipo = if (t.vivo) tipoVivo(p, p.repaso) else tipoGrabacion(t.kleidiai)
                ResultadoLab(m.id, m.nombre, tipo, 0, 0f, 0f, null, "", Temperaturas.leer(contexto).texto(), error = textoError(e.message))
            }
            val esRef = !t.vivo && m.id == referencia?.id && t.kleidiai != false && r.error == null
            if (esRef) refTexto = r.texto
            if (!t.vivo && t.kleidiai != false && r.error == null && r.texto.isNotBlank()) paraFusion += r to m.precision / 5f
            val conWer = refTexto?.takeIf { !esRef && r.error == null }?.let { ref ->
                r.copy(wer = LogicaLaboratorio.wer(ref, r.texto), palabrasNuevas = LogicaLaboratorio.palabrasNuevas(ref, r.texto).take(20))
            } ?: r
            resultados += conWer
            anotar(conWer, esRef, referencia?.id)
            _estado.update { it.copy(resultados = resultados.toList(), referencia = referencia?.nombre) }
        }
        // Corrección 16: transcripción fusionada (votación por palabras) de los modelos de grabación, como uno más.
        if (p.fusion && paraFusion.size >= 2) {
            coroutineContext.ensureActive()
            _estado.update { it.copy(paso = contexto.getString(R.string.eval_fusionando), progreso = 0.99f) }
            val t0 = System.nanoTime()
            val texto = withContext(Dispatchers.Default) {
                com.vozclara.app.motores.asr.FusionTranscripciones.fusionarTextos(paraFusion.map { it.first.texto }, paraFusion.map { it.second })
            }
            val seg = paraFusion.sumOf { it.first.segundos.toDouble() }.toFloat() + (System.nanoTime() - t0) / 1e9f
            val audioS = (hasta - desde) / 1000f
            val r = ResultadoLab(
                ID_FUSION, contexto.getString(R.string.eval_fusion_nombre, paraFusion.size),
                contexto.getString(R.string.eval_tipo_fusion, paraFusion.joinToString(" + ") { it.first.nombre }),
                0, seg, if (seg > 0) audioS / seg else 0f, null, texto, Temperaturas.leer(contexto).texto(),
            )
            val conWer = refTexto?.let { ref -> r.copy(wer = LogicaLaboratorio.wer(ref, texto), palabrasNuevas = LogicaLaboratorio.palabrasNuevas(ref, texto).take(20)) } ?: r
            resultados += conWer
            anotar(conWer, false, referencia?.id)
        } else if (p.fusion) escribirDetalle(contexto.getString(R.string.eval_fusion_insuficiente))
        // Corrección 16: matriz de errores entre todos los resultados sin fallo (también la fusión).
        val matriz = if (p.matriz) withContext(Dispatchers.Default) {
            val validos = resultados.filter { it.error == null && it.texto.isNotBlank() }
            val repetidos = validos.groupingBy { it.nombre }.eachCount()
            MatrizErrores.de(validos.map { if ((repetidos[it.nombre] ?: 0) > 1) "${it.nombre} (${it.tipo})" else it.nombre }, validos.map { it.texto })
                .takeIf { it.nombres.size >= 2 }
        } else null
        matriz?.let { escribirDetalle(textoMatriz(it)) } ?: if (p.matriz) escribirDetalle(contexto.getString(R.string.eval_matriz_insuficiente)) else Unit
        _estado.update {
            it.copy(enCurso = false, paso = "", progreso = 1f, resultados = resultados.toList(), referenciaOriginal = refTexto,
                textoReferencia = refTexto, referenciaId = referencia?.id, matriz = matriz)
        }
        guardarUltima()
    }

    /** Copia el trozo evaluado del PCM 16 kHz a un WAV propio (como mucho 5 min: ≈9,6 MB). */
    private fun guardarTrozo(wav: File, desdeMs: Long, hastaMs: Long) = ComunLab.guardarTrozo(wav, desdeMs, hastaMs, archivoTrozo())

    // Las partes se unen aquí con « · »: Android quita los espacios del principio y del final de los textos de recursos.
    private fun tipoGrabacion(kleidiai: Boolean?) = listOfNotNull(
        contexto.getString(R.string.eval_tipo_grabacion),
        when (kleidiai) { true -> contexto.getString(R.string.eval_tipo_kleidiai); false -> contexto.getString(R.string.eval_tipo_sin_kleidiai); null -> null },
    ).joinToString(" · ")

    private fun tipoVivo(p: PeticionLab, conRepaso: Boolean) = listOfNotNull(
        contexto.getString(R.string.eval_tipo_vivo),
        contexto.getString(if (p.modoVivo == ModoVivoLab.ALTAVOZ) R.string.eval_tipo_altavoz else R.string.eval_tipo_directo),
        if (conRepaso) contexto.getString(R.string.eval_tipo_repaso) else null,
    ).joinToString(" · ")

    /** Mensaje legible para las claves internas de error de los motores. */
    private fun textoError(clave: String?): String = contexto.getString(when (clave) {
        MotorWhisperLocal.MODELO_NO_CARGA -> R.string.eval_error_carga
        ERROR_MICROFONO -> R.string.eval_error_microfono
        ERROR_SIN_MOTOR -> R.string.eval_error_sin_motor
        com.vozclara.app.motores.asr.vivo.MotorVivoLocal.RETRASO -> R.string.eval_error_retraso
        else -> R.string.eval_error_otro
    })

    private data class Tarea(val id: String, val vivo: Boolean, val kleidiai: Boolean?)

    /** La matriz en el registro: una fila por referencia, columnas numeradas como las filas. */
    private fun textoMatriz(m: MatrizErrores): String = buildString {
        append("  matriz de errores (fila = referencia, columna = modelo evaluado, % de error por palabra):\n")
        m.nombres.forEachIndexed { i, n -> append("   ${i + 1}. $n\n") }
        append("      ").append(m.nombres.indices.joinToString("") { "%7d".format(Locale.ROOT, it + 1) }).append('\n')
        m.errores.forEachIndexed { i, fila ->
            append("%5d ".format(Locale.ROOT, i + 1))
            append(fila.joinToString("") { e -> e?.let { "%7.1f".format(Locale.ROOT, it * 100) } ?: "      —" }).append('\n')
        }
        append(" media ").append(m.medias().joinToString("") { e -> e?.let { "%7.1f".format(Locale.ROOT, it * 100) } ?: "      —" }).append('\n')
    }

    private suspend fun grabacion(m: ModeloWhisper, wav: File, durMs: Long, desde: Long, hasta: Long, kleidiai: Boolean?): ResultadoLab {
        val tipo = tipoGrabacion(kleidiai)
        val t0 = System.nanoTime()
        var primero = 0L
        val res = whisper.transcribir(
            AudioPcm(wav, durMs, desde, hasta),
            OpcionesAsr(m.id, kleidiai = kleidiai, etapa = ETAPA_GRABACION),
            { _, _ -> }, { if (primero == 0L) primero = System.nanoTime() },
        ) {}
        val seg = (System.nanoTime() - t0) / 1e9f
        val audioS = (hasta - desde) / 1000f
        return ResultadoLab(
            m.id, m.nombre, tipo, if (primero > 0) (primero - t0) / 1_000_000 else 0, seg, if (seg > 0) audioS / seg else 0f, null,
            res.segmentos.joinToString(" ") { it.texto.trim() }, Temperaturas.leer(contexto).texto(),
        )
    }

    private suspend fun vivo(m: ModeloWhisper, wav: File, desde: Long, hasta: Long, p: PeticionLab): ResultadoLab = withContext(Dispatchers.Default) {
        val hilos = Cpu.hilosRecomendados(4)
        val repaso = if (p.repaso) SelectorVivo.repaso(AjustesGrabacion(vivoRepaso = true), modelos.catalogo, modelos::instalado) else null
        val esLocalWhisper = m.esWhisper
        val config = ConfigVivo(
            if (esLocalWhisper) MotorWhisperLocal.ID else MotorVivoSherpa.ID, m.id, LatenciaVivo.NORMAL, "", hilos, m.nombre,
            repaso = repaso.takeIf { !esLocalWhisper },
        )
        val motor: MotorTranscripcionVivo = if (esLocalWhisper) MotorVivoLocal(contexto.assets, modelos.archivo(m.id), config)
        else FabricaVivo.crear(modelos, config) ?: throw IllegalStateException(ERROR_SIN_MOTOR)
        var errorMotor: String? = null
        val oyente = object : OyenteVivo {
            override fun texto(t: TextoVivo) {}
            override fun error(clave: String, detalle: String) { if (errorMotor == null) errorMotor = textoError(clave) }
        }
        // El audio se lee antes de arrancar el motor: si la lectura fallara con el motor en marcha, su hilo y su modelo
        // quedarían vivos sin nadie que los parase.
        val pcm = PreparadorAsr.leer(wav, desde, hasta)
        val medida = RegistroRendimiento.empezar(contexto, "Laboratorio · vivo")
        val tCarga = System.nanoTime()
        motor.iniciar(oyente)
        val cargaMs = (System.nanoTime() - tCarga) / 1_000_000
        val t0 = System.nanoTime()
        try {
            if (p.modoVivo == ModoVivoLab.ALTAVOZ) porAltavoz(pcm, motor) else aRitmoReal(pcm, motor)
        } catch (e: Throwable) {
            motor.cancelar(); medida.terminar(0, hilos, "${m.id}, fallo"); throw e
        }
        val segmentos = motor.terminar(FIN_MAX_MS)
        val seg = (System.nanoTime() - t0) / 1e9f
        val frases = motor as? MotorVivoFrases
        val tipo = tipoVivo(p, repaso != null && frases != null)
        medida.terminar(0, hilos, "${m.id}, $tipo")
        ResultadoLab(
            m.id, m.nombre, tipo, cargaMs, seg, 0f, null, segmentos.joinToString(" ") { it.texto.trim() }, Temperaturas.leer(contexto).texto(),
            retrasoMs = frases?.retrasoMedioMs, frases = frases?.frases ?: segmentos.size, repasadas = frases?.repasadas,
            descartadoMs = frases?.descartadoMs, error = errorMotor,
        )
    }

    /** Bloques de 20 ms a su hora, como llegan del micrófono. */
    private suspend fun aRitmoReal(pcm: FloatArray, motor: MotorTranscripcionVivo) {
        val bloque = PreparadorAsr.FRECUENCIA / 50
        val t0 = System.nanoTime()
        var k = 0
        while (k < pcm.size) {
            coroutineContext.ensureActive()
            val n = minOf(bloque, pcm.size - k)
            motor.enviar(pcm.copyOfRange(k, k + n), n)
            k += n
            val objetivo = t0 + k * 1_000_000_000L / PreparadorAsr.FRECUENCIA
            val espera = (objetivo - System.nanoTime()) / 1_000_000
            if (espera > 0) delay(espera)
        }
    }

    /** Suena por el altavoz y se capta con el micrófono (lo que oiría el móvil en una reunión, con su eco y su ruido). */
    @SuppressLint("MissingPermission")
    private suspend fun porAltavoz(pcm: FloatArray, motor: MotorTranscripcionVivo) = withContext(Dispatchers.IO) {
        val fs = PreparadorAsr.FRECUENCIA
        val minRec = AudioRecord.getMinBufferSize(fs, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_FLOAT)
        val rec = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, fs, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_FLOAT, maxOf(minRec, fs))
        if (rec.state != AudioRecord.STATE_INITIALIZED) { rec.release(); throw IllegalStateException(ERROR_MICROFONO) }
        val pista = try { AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(fs).setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setBufferSizeInBytes(fs * 4)
            .build() } catch (e: Throwable) { rec.release(); throw e }
        try {
            rec.startRecording()
            pista.play()
            val escritor = launch(Dispatchers.IO) {
                var k = 0
                while (k < pcm.size) {
                    ensureActive()
                    val n = pista.write(pcm, k, minOf(fs / 10, pcm.size - k), AudioTrack.WRITE_BLOCKING)
                    if (n <= 0) break
                    k += n
                }
            }
            val buf = FloatArray(fs / 50)
            val fin = System.nanoTime() + (pcm.size * 1_000_000_000L / fs) + 1_500_000_000L
            while (System.nanoTime() < fin) {
                coroutineContext.ensureActive()
                val n = rec.read(buf, 0, buf.size, AudioRecord.READ_BLOCKING)
                if (n > 0) motor.enviar(buf, n)
            }
            escritor.cancel()
        } finally {
            runCatching { pista.stop() }; pista.release()
            runCatching { rec.stop() }; rec.release()
        }
    }

    private fun anotar(r: ResultadoLab, esRef: Boolean, refId: String?) {
        val linea = buildString {
            append('[').append(fecha()).append("] Laboratorio · ").append(r.tipo).append(" (").append(r.modelo).append("): ")
            if (r.error != null) append("error ").append(r.error).append(" · ")
            if (r.velocidad > 0f) append("%.1f× · ".format(Locale.ROOT, r.velocidad))
            append("%.1f s · ".format(Locale.ROOT, r.segundos))
            if (r.cargaMs > 0) append("primer texto/carga ").append(r.cargaMs).append(" ms · ")
            when {
                esRef -> append("referencia · ")
                r.wer != null -> append("WER %.1f %% frente a %s · ".format(Locale.ROOT, r.wer * 100, refId))
            }
            r.retrasoMs?.let { append("retraso medio ").append(it).append(" ms · ") }
            r.frases?.let { append("frases ").append(it).append(" · ") }
            r.repasadas?.let { append("repasadas ").append(it).append(" · ") }
            r.descartadoMs?.takeIf { it > 0 }?.let { append("audio descartado ").append(it).append(" ms · ") }
            append("palabras ").append(LogicaLaboratorio.palabras(r.texto).size)
            append(r.temperaturas)
        }
        RegistroRendimiento.escribirLinea(contexto, linea)
        escribirDetalle(linea + "\n" + (if (r.palabrasNuevas.isNotEmpty()) "  distintas de la referencia: ${r.palabrasNuevas.joinToString(", ")}\n" else "") + "  «${r.texto}»\n")
    }

    private fun escribirDetalle(t: String) = synchronized(this) {
        runCatching {
            val f = archivoRegistro()
            f.appendText(t)
            if (f.length() > MAX_BYTES) f.writeText(f.readText().takeLast(MAX_BYTES / 2).substringAfter("\n==="))
        }
    }

    private fun fecha() = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).format(Date())
    private fun hora(ms: Long): String {
        val s = ms / 1000
        return if (s >= 3600) "%d:%02d:%02d".format(Locale.ROOT, s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(Locale.ROOT, s / 60, s % 60)
    }

    companion object {
        private const val TAG = "VozClaraLab"
        private const val CLAVE_REGISTRO = "modelos"
        const val REGISTRO = "laboratorio_modelos.log"
        private const val MAX_BYTES = 512 * 1024
        const val MAX_SILENCIO_MS = 2_000
        private const val FIN_MAX_MS = 30_000L
        const val PREPARANDO = "…"
        private const val TROZO = "laboratorio_trozo.wav"
        private const val ULTIMA = "laboratorio_ultima.json"
        /** Etapa de las mediciones del laboratorio: no cuentan como transcripciones reales en Rendimiento de voz. */
        const val ETAPA_GRABACION = "Laboratorio · grabación"
        /** Corrección 16: id del resultado de la transcripción fusionada. */
        const val ID_FUSION = "fusion"
        private const val ERROR_MICROFONO = "sin_microfono"
        private const val ERROR_SIN_MOTOR = "sin_motor"
        val DURACIONES_S = listOf(30, 60, 120, 300)
    }
}
