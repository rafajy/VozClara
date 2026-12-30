package com.vozclara.app.motores.laboratorio

import kotlinx.coroutines.cancelAndJoin
import android.content.Context
import android.util.Log
import com.vozclara.app.R
import com.vozclara.app.comun.ModoUso
import com.vozclara.app.comun.RegistroRendimiento
import com.vozclara.app.comun.Temperaturas
import com.vozclara.app.datos.archivos.ArchivosAudio
import com.vozclara.app.datos.bd.Audio
import com.vozclara.app.datos.bd.HablanteDao
import com.vozclara.app.datos.bd.TranscripcionDao
import com.vozclara.app.motores.asr.AudioPcm
import com.vozclara.app.motores.asr.Cpu
import com.vozclara.app.motores.asr.ErrorTranscripcion
import com.vozclara.app.motores.audio.PreparadorAsr
import com.vozclara.app.motores.hablantes.AjustesHablantes
import com.vozclara.app.motores.hablantes.MotorHablantesLocal
import com.vozclara.app.motores.hablantes.PreajusteHablantes
import com.vozclara.app.motores.hablantes.PreajustesHablantes
import com.vozclara.app.motores.modelos.GestorModelos
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.io.File
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.coroutineContext

/** Qué evaluar en el laboratorio de hablantes. */
data class PeticionLabHablantes(
    val audio: Audio,
    val duracionS: Int,
    val huellas: List<String>,
    /** Ids de segmentación; [MotorHablantesLocal.SEGMENTACION_INCLUIDA] = la pyannote 3.0 de la app. */
    val segmentaciones: List<String>,
    /** Personas que hablan de verdad en el trozo (0 = no se sabe). */
    val reales: Int = 0,
    /** Con [reales] > 0: agrupar en ese número exacto (mide solo cómo separa las voces). */
    val fijarNumero: Boolean = false,
    val preajuste: PreajusteHablantes = PreajusteHablantes.EQUILIBRADO,
    /** Usar como referencia los hablantes de la transcripción guardada (si los tiene). */
    val referenciaTranscripcion: Boolean = true,
)

@Serializable
data class ResultadoHablantesLab(
    val huella: String,
    val segmentacion: String,
    val nombre: String,
    val segundos: Float,
    /** × tiempo real. */
    val velocidad: Float,
    val hablantes: Int,
    val turnos: Int,
    /** Discrepancia (0–1, como el DER) frente a la referencia; null si es la referencia o no hay. */
    val discrepancia: Float? = null,
    val tramos: List<TramoHablante> = emptyList(),
    val temperaturas: String = "",
    val error: String? = null,
)

@Serializable
data class EstadoLabHablantes(
    val enCurso: Boolean = false,
    val paso: String = "",
    val progreso: Float = 0f,
    val ventana: String = "",
    val desdeMs: Long = 0,
    val hastaMs: Long = 0,
    /** Personas reales indicadas por el usuario (0 = no se sabe). */
    val reales: Int = 0,
    /** Descripción de la referencia («hablantes de la transcripción guardada» o el nombre de un resultado). */
    val referencia: String? = null,
    val tramosReferencia: List<TramoHablante> = emptyList(),
    /** Índice del resultado usado como referencia (-1 = la transcripción guardada o ninguna). */
    val indiceReferencia: Int = -1,
    val resultados: List<ResultadoHablantesLab> = emptyList(),
    val error: String? = null,
)

/**
 * Corrección 14: laboratorio de hablantes. Toma un trozo al azar de una grabación y reconoce sus hablantes con cada
 * combinación de huella de voz y segmentación elegida. Mide tiempo, velocidad, número de hablantes y turnos, y la
 * discrepancia (como el DER) frente a una referencia: los hablantes de la transcripción guardada (corregidos a mano en
 * Texto, si se quiere) o el resultado que el usuario marque. El trozo se puede escuchar; todo va a
 * `laboratorio_hablantes.log` y una línea por combinación al registro de rendimiento.
 */
@Singleton
class LaboratorioHablantes @Inject constructor(
    @ApplicationContext private val contexto: Context,
    private val modelos: GestorModelos,
    private val archivos: ArchivosAudio,
    private val motor: MotorHablantesLocal,
    private val transcripciones: TranscripcionDao,
    private val hablantes: HablanteDao,
    private val registro: RegistroLaboratorios,
) {
    private val alcance = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _estado = MutableStateFlow(EstadoLabHablantes())
    val estado: StateFlow<EstadoLabHablantes> = _estado.asStateFlow()
    private var trabajo: Job? = null
    private val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }

    fun archivoTrozo(): File = File(contexto.filesDir, TROZO)
    fun archivoRegistro(): File = File(contexto.filesDir, REGISTRO)
    fun leerRegistro(): String = runCatching { archivoRegistro().takeIf { it.exists() }?.readText() }.getOrNull().orEmpty()
    fun borrarRegistro() { archivoRegistro().delete() }
    private fun archivoUltima() = File(contexto.filesDir, ULTIMA)

    init {
        runCatching { json.decodeFromString(EstadoLabHablantes.serializer(), archivoUltima().readText()) }.getOrNull()
            ?.let { _estado.value = it.copy(enCurso = false, paso = "") }
    }

    private fun guardarUltima() {
        runCatching { archivoUltima().writeText(json.encodeToString(EstadoLabHablantes.serializer(), _estado.value.copy(enCurso = false, paso = ""))) }
    }

    fun empezar(p: PeticionLabHablantes) {
        if (trabajo?.isActive == true) return
        _estado.value = EstadoLabHablantes(enCurso = true, paso = LaboratorioModelos.PREPARANDO)
        ServicioLaboratorio.iniciar(contexto)
        trabajo = alcance.launch {
            val aviso = launch {
                val titulo = contexto.getString(R.string.lab_hablantes)
                estado.collect { e -> if (e.enCurso) registro.publicar(CLAVE, AvanceLaboratorio(titulo, e.paso, e.progreso) { parar() }) }
            }
            try {
                evaluar(p)
            } catch (e: kotlinx.coroutines.CancellationException) {
                _estado.update { it.copy(enCurso = false, paso = "") }
                // Lo evaluado hasta «Parar» (o hasta cerrar la app) queda como última evaluación.
                runCatching { guardarUltima() }
                throw e
            } catch (e: Throwable) {
                Log.w(TAG, "Fallo del laboratorio de hablantes", e)
                ComunLab.anotar(archivoRegistro(), "\n=== ${ComunLab.fecha()} · fallo (${p.audio.nombre}): ${e.javaClass.simpleName}: ${e.message}\n")
                val texto = if (e is OutOfMemoryError) contexto.getString(R.string.eval_error_memoria) else contexto.getString(R.string.eval_error_otro)
                _estado.update { it.copy(enCurso = false, paso = "", error = texto) }
                guardarUltima()
            } finally {
                // Se espera a que el aviso acabe: un publicar() en curso no puede volver a apuntarlo tras terminar().
                kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { aviso.cancelAndJoin() }
                registro.terminar(CLAVE)
            }
        }
    }

    fun parar() { trabajo?.cancel() }

    /** Toma el resultado [indice] como referencia y recalcula la discrepancia de todos (-1 = la transcripción guardada). */
    fun usarReferencia(indice: Int) {
        val e = _estado.value
        if (e.enCurso) return
        val ref = if (indice >= 0) e.resultados.getOrNull(indice)?.takeIf { it.error == null } ?: return else null
        val tramosRef = ref?.tramos ?: e.tramosReferencia
        if (tramosRef.isEmpty()) return
        // Fuera del hilo principal: el emparejamiento exhaustivo puede tardar con muchos hablantes.
        alcance.launch(Dispatchers.Default) {
        val nuevos = e.resultados.mapIndexed { i, r ->
            if (r.error != null) r else r.copy(
                discrepancia = if (i == indice) null
                else LogicaLaboratorio.discrepancia(tramosRef, r.tramos, e.desdeMs, e.hastaMs, soloConfusion = ref == null),
            )
        }
        _estado.value = e.copy(
            resultados = nuevos, indiceReferencia = indice,
            referencia = ref?.nombre ?: contexto.getString(R.string.labh_ref_transcripcion),
        )
        guardarUltima()
        withContext(Dispatchers.IO) {
            ComunLab.anotar(archivoRegistro(), buildString {
                append("\n=== ${ComunLab.fecha()} · nueva referencia para ${e.ventana}: ${ref?.nombre ?: contexto.getString(R.string.labh_ref_transcripcion)}\n")
                nuevos.filter { it.error == null }.forEach { r -> append("  ").append(r.nombre).append(": ").append(textoDiscrepancia(r.discrepancia)).append('\n') }
            })
        }
        }
    }

    private suspend fun evaluar(p: PeticionLabHablantes) {
        val wav = File(archivos.carpeta(p.audio.id), ArchivosAudio.NOMBRE_PCM16K)
        // Auditoría c31: «Parar» también corta la preparación del audio (antes había que esperar a que terminara).
        val durMs = withContext(Dispatchers.IO) {
            try {
                PreparadorAsr.preparar(contexto, archivos.absoluta(p.audio.rutaOriginal), wav, {}, { !isActive })
            } catch (e: InterruptedException) {
                ensureActive(); throw e
            }
        }
        // Trozo al azar con voz (en una conversación caben pausas: hasta 5 s de silencio).
        val (desde, hasta) = withContext(Dispatchers.Default) { ComunLab.elegirVentana(wav, durMs, p.duracionS * 1000L, MAX_SILENCIO_MS) }
        val textoVentana = "${p.audio.nombre} · ${ComunLab.hora(desde)}–${ComunLab.hora(hasta)}"
        _estado.update { it.copy(ventana = textoVentana, desdeMs = desde, hastaMs = hasta, reales = p.reales) }
        withContext(Dispatchers.IO) { ComunLab.guardarTrozo(wav, desde, hasta, archivoTrozo()) }
        // Referencia: los hablantes de la transcripción activa dentro del trozo.
        val ref = if (p.referenciaTranscripcion) withContext(Dispatchers.IO) { tramosTranscripcion(p.audio.id, desde, hasta) } else emptyList()
        val textoRef = if (ref.isNotEmpty()) contexto.getString(R.string.labh_ref_transcripcion) else null
        _estado.update { it.copy(referencia = textoRef, tramosReferencia = ref) }
        val combinaciones = p.huellas.flatMap { h -> p.segmentaciones.map { s -> h to s } }
        val hilos = Cpu.nucleosGrandes()
        val base = PreajustesHablantes.resolver(
            ModoUso.AVANZADO,
            AjustesHablantes(numero = if (p.fijarNumero && p.reales > 0) p.reales else 0, preajuste = p.preajuste, reconocerConocidas = false),
            hilos,
        ).copy(reconocerConocidas = false)
        ComunLab.anotar(archivoRegistro(), "\n=== ${ComunLab.fecha()} · $textoVentana (${(hasta - desde) / 1000} s) · preajuste ${p.preajuste.name.lowercase(Locale.ROOT)}" +
            (if (p.reales > 0) " · personas reales ${p.reales}${if (p.fijarNumero) " (número fijo)" else ""}" else "") +
            " · referencia ${textoRef ?: "el primer resultado"}${Temperaturas.leer(contexto).texto()}\n")
        val resultados = ArrayList<ResultadoHablantesLab>()
        var indiceRef = -1
        for ((k, c) in combinaciones.withIndex()) {
            coroutineContext.ensureActive()
            val (h, s) = c
            val nombre = nombre(h, s)
            _estado.update { it.copy(paso = nombre, progreso = k.toFloat() / combinaciones.size) }
            val medida = RegistroRendimiento.empezar(contexto, ETAPA)
            val t0 = System.nanoTime()
            val r = try {
                val res = motor.diarizar(AudioPcm(wav, durMs, desde, hasta), base.copy(huella = h, segmentacion = s), emptyList()) { f ->
                    _estado.update { it.copy(progreso = (k + f.coerceIn(0f, 1f)) / combinaciones.size) }
                }
                val seg = (System.nanoTime() - t0) / 1e9f
                val tramos = unir(res.turnos.map { TramoHablante(it.inicioMs, it.finMs, it.hablante) })
                val v = if (seg > 0) (hasta - desde) / 1000f / seg else 0f
                medida.terminar(hasta - desde, hilos, "$h · $s · ${res.hablantes.size} hablantes")
                ResultadoHablantesLab(h, s, nombre, seg, v, res.hablantes.size, tramos.size, tramos = tramos, temperaturas = Temperaturas.leer(contexto).texto())
            } catch (e: kotlinx.coroutines.CancellationException) {
                medida.terminar(0, hilos, "$h · $s · parado"); throw e
            } catch (e: Throwable) {
                Log.w(TAG, "Fallo con $h / $s", e)
                medida.terminar(0, hilos, "$h · $s · error ${e.javaClass.simpleName}")
                ResultadoHablantesLab(h, s, nombre, 0f, 0f, 0, 0, temperaturas = Temperaturas.leer(contexto).texto(), error = textoError(e))
            }
            // Sin transcripción con hablantes, el primer resultado bueno hace de referencia.
            if (ref.isEmpty() && indiceRef < 0 && r.error == null) {
                indiceRef = resultados.size
                _estado.update { it.copy(referencia = r.nombre, indiceReferencia = indiceRef) }
            }
            val tramosRef = if (ref.isNotEmpty()) ref else resultados.getOrNull(indiceRef)?.tramos
            val conDisc = if (r.error == null && tramosRef != null && resultados.size != indiceRef)
                r.copy(discrepancia = LogicaLaboratorio.discrepancia(tramosRef, r.tramos, desde, hasta, soloConfusion = ref.isNotEmpty())) else r
            resultados += conDisc
            anotar(conDisc, p.reales)
            _estado.update { it.copy(resultados = resultados.toList()) }
        }
        _estado.update { it.copy(enCurso = false, paso = "", progreso = 1f) }
        guardarUltima()
    }

    /** Hablantes de la transcripción activa dentro de [desde, hasta) (cada id de hablante, un número). */
    private suspend fun tramosTranscripcion(audioId: Long, desde: Long, hasta: Long): List<TramoHablante> {
        val t = transcripciones.observarActiva(audioId).first()?.takeIf { it.conHablantes && !it.enCurso } ?: return emptyList()
        val ids = HashMap<Long, Int>()
        return transcripciones.segmentos(t.id).filter { it.hablanteId != null && it.finMs > desde && it.inicioMs < hasta }
            .map { TramoHablante(it.inicioMs.coerceAtLeast(desde), it.finMs.coerceAtMost(hasta), ids.getOrPut(it.hablanteId!!) { ids.size }) }
            .let { unir(it) }
    }

    /** Une los tramos seguidos del mismo hablante (menos tramos que guardar y que dibujar). */
    private fun unir(t: List<TramoHablante>): List<TramoHablante> {
        val r = ArrayList<TramoHablante>()
        for (x in t.sortedBy { it.inicioMs }) {
            val u = r.lastOrNull()
            if (u != null && u.hablante == x.hablante && x.inicioMs - u.finMs <= 300) r[r.lastIndex] = u.copy(finMs = maxOf(u.finMs, x.finMs))
            else r += x
        }
        return r
    }

    private fun nombre(huella: String, segmentacion: String): String {
        val h = modelos.modelo(huella)?.nombre ?: huella
        val s = if (segmentacion == MotorHablantesLocal.SEGMENTACION_INCLUIDA) contexto.getString(R.string.labh_pyannote)
        else modelos.modelo(segmentacion)?.nombre ?: segmentacion
        return "$h · $s"
    }

    private fun textoError(e: Throwable): String = contexto.getString(when ((e as? ErrorTranscripcion)?.message ?: e.message) {
        MotorHablantesLocal.HUELLA_NO_INSTALADA, MotorHablantesLocal.SEGMENTACION_NO_INSTALADA -> R.string.eval_error_sin_motor
        MotorHablantesLocal.MODELO_NO_CARGA -> R.string.eval_error_carga
        else -> if (e is OutOfMemoryError) R.string.eval_error_memoria else R.string.eval_error_otro
    })

    private fun textoDiscrepancia(d: Float?) = d?.let { "discrepancia %.1f %%".format(Locale.ROOT, it * 100) } ?: "referencia"

    private fun anotar(r: ResultadoHablantesLab, reales: Int) {
        ComunLab.anotar(archivoRegistro(), buildString {
            append("  ").append(r.nombre).append(": ")
            if (r.error != null) { append("error ").append(r.error).append('\n'); return@buildString }
            append("%.1f s · %.1f× · ".format(Locale.ROOT, r.segundos, r.velocidad))
            append(r.hablantes).append(" hablantes")
            if (reales > 0) append(" (reales ").append(reales).append(')')
            append(" · ").append(r.turnos).append(" turnos · ").append(textoDiscrepancia(r.discrepancia))
            append(r.temperaturas).append('\n')
        })
    }

    companion object {
        private const val TAG = "VozClaraLabHablantes"
        private const val CLAVE = "hablantes"
        const val REGISTRO = "laboratorio_hablantes.log"
        private const val TROZO = "laboratorio_hablantes_trozo.wav"
        private const val ULTIMA = "laboratorio_hablantes_ultima.json"
        private const val MAX_SILENCIO_MS = 5_000
        const val ETAPA = "Laboratorio · hablantes"
        val DURACIONES_S = listOf(60, 120, 300, 600)
    }
}
