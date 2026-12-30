package com.vozclara.app.motores.laboratorio

import kotlinx.coroutines.cancelAndJoin
import android.content.Context
import android.util.Log
import com.vozclara.app.R
import com.vozclara.app.comun.EstadoGlobal
import com.vozclara.app.comun.Temperaturas
import com.vozclara.app.datos.bd.Audio
import com.vozclara.app.datos.bd.HablanteDao
import com.vozclara.app.datos.bd.TranscripcionDao
import com.vozclara.app.motores.llm.MotorLlmLocal
import com.vozclara.app.motores.llm.MotorLlmNube
import com.vozclara.app.motores.llm.PeticionLlm
import com.vozclara.app.motores.modelos.GestorModelos
import com.vozclara.app.motores.nube.ErrorNube
import com.vozclara.app.motores.nube.GestorNube
import com.vozclara.app.resumen.ExtensionResumen
import com.vozclara.app.resumen.LineaTranscripcion
import com.vozclara.app.resumen.PeticionResumen
import com.vozclara.app.resumen.Prompts
import com.vozclara.app.resumen.Resumidor
import com.vozclara.app.resumen.TipoResumen
import com.vozclara.app.texto.Documento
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
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.io.File
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.coroutineContext

/** Qué evaluar en el laboratorio de resúmenes. Los ids llevan prefijo: `local:<modelo>` o `nube:<proveedor>/<modelo>`. */
data class PeticionLabResumenes(
    val audio: Audio,
    /** Minutos de transcripción (0 = entera). */
    val minutos: Int,
    val modelos: List<String>,
    val tipo: TipoResumen = TipoResumen.IDEAS,
    val extension: ExtensionResumen = ExtensionResumen.MEDIO,
    /** Modelo que puntúa los resúmenes (mismo formato de id); null = sin juez. */
    val juez: String? = null,
)

@Serializable
data class ResultadoResumenLab(
    val id: String,
    val nombre: String,
    val segundos: Float,
    /** Segundos hasta el primer texto de la llamada final (incluye cargar el modelo si no lo estaba). */
    val primerTextoS: Float? = null,
    val llamadas: Int = 0,
    val palabras: Int = 0,
    val objetivo: Int = 0,
    /** Fichas escritas por segundo (estimadas a 3,5 caracteres por ficha) en la llamada final. */
    val fichasPorS: Float = 0f,
    /** Fracción de los términos clave de la transcripción que recoge el resumen. */
    val cobertura: Float? = null,
    /** Fracción de palabras con contenido del resumen que no salen en la transcripción. */
    val ajena: Float? = null,
    val ajenas: List<String> = emptyList(),
    val texto: String = "",
    val detalle: String = "",
    val temperaturas: String = "",
    val error: String? = null,
    /** Notas del juez (0–10): fidelidad, cobertura, claridad, global. */
    val notasJuez: Map<String, Int> = emptyMap(),
    val comentarioJuez: String = "",
    /** Valoración del usuario (1–5; 0 = sin valorar). */
    val estrellas: Int = 0,
)

@Serializable
data class EstadoLabResumenes(
    val enCurso: Boolean = false,
    val paso: String = "",
    val progreso: Float = 0f,
    val ventana: String = "",
    val terminos: List<String> = emptyList(),
    val juez: String? = null,
    val resultados: List<ResultadoResumenLab> = emptyList(),
    val error: String? = null,
)

/**
 * Corrección 14: laboratorio de resúmenes. Toma un trozo de la transcripción de una grabación (o entera) y lo resume con
 * cada modelo elegido (Gemma u otros modelos del móvil y proveedores de nube configurados) con el mismo tipo y extensión.
 * Mide tiempo, llamadas, velocidad de escritura, extensión frente a la pedida, cobertura de los términos clave y
 * palabras que no salen en la transcripción; opcionalmente un modelo «juez» puntúa cada resumen y el usuario los
 * valora con estrellas. Todo va a `laboratorio_resumenes.log`.
 */
@Singleton
class LaboratorioResumenes @Inject constructor(
    @ApplicationContext private val contexto: Context,
    private val modelos: GestorModelos,
    private val local: MotorLlmLocal,
    private val nube: MotorLlmNube,
    private val gestorNube: GestorNube,
    private val global: EstadoGlobal,
    private val transcripciones: TranscripcionDao,
    private val hablantes: HablanteDao,
    private val registro: RegistroLaboratorios,
) {
    private val alcance = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _estado = MutableStateFlow(EstadoLabResumenes())
    val estado: StateFlow<EstadoLabResumenes> = _estado.asStateFlow()
    private var trabajo: Job? = null
    private val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }

    fun archivoRegistro(): File = File(contexto.filesDir, REGISTRO)
    fun leerRegistro(): String = runCatching { archivoRegistro().takeIf { it.exists() }?.readText() }.getOrNull().orEmpty()
    fun borrarRegistro() { archivoRegistro().delete() }
    private fun archivoUltima() = File(contexto.filesDir, ULTIMA)

    init {
        runCatching { json.decodeFromString(EstadoLabResumenes.serializer(), archivoUltima().readText()) }.getOrNull()
            ?.let { _estado.value = it.copy(enCurso = false, paso = "") }
    }

    private fun guardarUltima() {
        runCatching { archivoUltima().writeText(json.encodeToString(EstadoLabResumenes.serializer(), _estado.value.copy(enCurso = false, paso = ""))) }
    }

    /** Nombre legible de un id `local:<modelo>` / `nube:<proveedor>/<modelo>`. */
    fun nombre(id: String): String = when {
        id.startsWith(LOCAL) -> modelos.modelo(id.removePrefix(LOCAL))?.nombre ?: id.removePrefix(LOCAL)
        id.startsWith(NUBE) -> nubeDe(id).let { (p, m) -> "${gestorNube.catalogo.deResumen(p)?.nombre ?: p} · $m" }
        else -> id
    }

    /** Proveedor y modelo de un id de nube (sin modelo, el elegido en Ajustes › Nube). */
    private fun nubeDe(id: String): Pair<String, String> {
        val resto = id.removePrefix(NUBE)
        val p = resto.substringBefore('/')
        val m = resto.substringAfter('/', "").ifBlank {
            gestorNube.catalogo.deResumen(p)?.let { gestorNube.modelo(it, global.ajustes.value?.nube ?: com.vozclara.app.motores.nube.AjustesNube()) }.orEmpty()
        }
        return p to m
    }

    fun empezar(p: PeticionLabResumenes) {
        if (trabajo?.isActive == true) return
        _estado.value = EstadoLabResumenes(enCurso = true, paso = LaboratorioModelos.PREPARANDO, juez = p.juez)
        ServicioLaboratorio.iniciar(contexto)
        trabajo = alcance.launch {
            val aviso = launch {
                val titulo = contexto.getString(R.string.lab_resumenes)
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
                Log.w(TAG, "Fallo del laboratorio de resúmenes", e)
                ComunLab.anotar(archivoRegistro(), "\n=== ${ComunLab.fecha()} · fallo (${p.audio.nombre}): ${e.javaClass.simpleName}: ${e.message}\n")
                val texto = when {
                    e is ErrorSinTexto -> contexto.getString(R.string.labr_error_sin_texto)
                    e is OutOfMemoryError -> contexto.getString(R.string.eval_error_memoria)
                    else -> contexto.getString(R.string.eval_error_otro)
                }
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

    /** Valoración del usuario (1–5) de un resultado; queda en el registro. */
    fun valorar(indice: Int, estrellas: Int) {
        val e = _estado.value
        val r = e.resultados.getOrNull(indice) ?: return
        _estado.value = e.copy(resultados = e.resultados.toMutableList().also { it[indice] = r.copy(estrellas = estrellas.coerceIn(0, 5)) })
        guardarUltima()
        alcance.launch(Dispatchers.IO) { ComunLab.anotar(archivoRegistro(), "  [${ComunLab.fecha()}] valoración de ${r.nombre} (${e.ventana}): $estrellas/5\n") }
    }

    private class ErrorSinTexto : Exception()

    private suspend fun evaluar(p: PeticionLabResumenes) {
        val t = withContext(Dispatchers.IO) { transcripciones.observarActiva(p.audio.id).first()?.takeIf { !it.enCurso } } ?: throw ErrorSinTexto()
        val doc = withContext(Dispatchers.IO) { Documento(transcripciones.segmentos(t.id), hablantes.deTranscripcion(t.id)) }
        val todas = Prompts.lineas(doc)
        if (todas.isEmpty()) throw ErrorSinTexto()
        val lineas = LogicaLaboratorio.ventanaLineas(todas.map { it.inicioMs }, p.minutos * 60_000L).let { r -> todas.subList(r.first, r.last + 1) }
        val desde = lineas.first().inicioMs
        val hasta = todas.getOrNull(todas.indexOf(lineas.last()) + 1)?.inicioMs ?: doc.segmentos.maxOfOrNull { it.finMs } ?: desde
        val textoVentana = "${p.audio.nombre} · ${ComunLab.hora(desde)}–${ComunLab.hora(hasta)}"
        val textoTrans = lineas.joinToString("\n") { it.texto }
        val terminos = LogicaLaboratorio.terminosClave(textoTrans)
        _estado.update { it.copy(ventana = textoVentana, terminos = terminos) }
        val peticion = PeticionResumen(tipo = p.tipo.name, extension = p.extension.name)
        val objetivo = p.extension.palabras
        val textos = Prompts.leer(contexto)
        ComunLab.anotar(archivoRegistro(), "\n=== ${ComunLab.fecha()} · $textoVentana · ${lineas.size} líneas, ≈${Prompts.tokens(textoTrans)} fichas · " +
            "${p.tipo.name.lowercase(Locale.ROOT)} ${p.extension.name.lowercase(Locale.ROOT)} (≈$objetivo palabras)" +
            (p.juez?.let { " · juez ${nombre(it)}" } ?: "") + Temperaturas.leer(contexto).texto() + "\n  términos clave: ${terminos.joinToString(", ")}\n")
        val resultados = ArrayList<ResultadoResumenLab>()
        val pasos = p.modelos.size + if (p.juez != null) p.modelos.size else 0
        for ((k, id) in p.modelos.withIndex()) {
            coroutineContext.ensureActive()
            val nombre = nombre(id)
            _estado.update { it.copy(paso = nombre, progreso = k.toFloat() / pasos) }
            val r = try {
                resumir(id, nombre, peticion, textos, lineas, textoTrans, terminos, objetivo)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                Log.w(TAG, "Fallo con $id", e)
                ResultadoResumenLab(id, nombre, 0f, objetivo = objetivo, temperaturas = Temperaturas.leer(contexto).texto(), error = textoError(e))
            }
            resultados += r
            anotar(r)
            _estado.update { it.copy(resultados = resultados.toList()) }
        }
        // El juez puntúa cada resumen frente a la transcripción (después de todos: un solo modelo local cargado a la vez).
        p.juez?.let { juez ->
            for ((k, r) in resultados.withIndex()) {
                coroutineContext.ensureActive()
                if (r.error != null || r.texto.isBlank()) continue
                _estado.update { it.copy(paso = contexto.getString(R.string.labr_juzgando, r.nombre), progreso = (p.modelos.size + k).toFloat() / pasos) }
                val (notas, comentario) = runCatching { juzgar(juez, textoTrans, r.texto) }.getOrElse { e ->
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    Log.w(TAG, "Fallo del juez", e); emptyMap<String, Int>() to contexto.getString(R.string.labr_juez_fallo)
                }
                resultados[k] = r.copy(notasJuez = notas, comentarioJuez = comentario)
                ComunLab.anotar(archivoRegistro(), "  juez sobre ${r.nombre}: ${notas.entries.joinToString(", ") { "${it.key} ${it.value}" }}" +
                    (if (comentario.isNotBlank()) " · $comentario" else "") + "\n")
                _estado.update { it.copy(resultados = resultados.toList()) }
            }
        }
        _estado.update { it.copy(enCurso = false, paso = "", progreso = 1f) }
        guardarUltima()
    }

    private suspend fun resumir(
        id: String, nombre: String, peticion: PeticionResumen, textos: com.vozclara.app.resumen.TextosPrompt,
        lineas: List<LineaTranscripcion>, textoTrans: String, terminos: List<String>, objetivo: Int,
    ): ResultadoResumenLab {
        var llamadas = 0
        var t0 = System.nanoTime()
        var tFinal = 0L
        var tPrimero = 0L
        var detalle = ""
        // El oyente recibe el texto de la llamada final (directa o con los parciales): de ahí la velocidad de escritura.
        val oyente: (String) -> Unit = { if (tPrimero == 0L && it.isNotEmpty()) tPrimero = System.nanoTime() }
        val texto = if (id.startsWith(LOCAL)) {
            val m = id.removePrefix(LOCAL)
            fun resumidor(limite: Int) = Resumidor(textos, limite, null, m) { pet, alTexto ->
                llamadas++
                tFinal = System.nanoTime(); tPrimero = 0L
                local.generar(m, pet, alTexto, ajustarContexto = true, etapa = "$ETAPA · llamada $llamadas").texto
                    .also { detalle = listOf(local.backend, if (local.especulativa) "MTP" else "").filter { d -> d.isNotBlank() }.joinToString(" + ") }
            }
            // Auditoría c31: como en ResumenWorker, si el modelo solo cargó con menos contexto del previsto (memoria),
            // los trozos no caben y se repite una vez con el límite real en vez de dar error.
            val limite = local.maxTokensEntrada(m)
            try {
                resumidor(limite).resumir(peticion, lineas, alTexto = oyente)
            } catch (e: IllegalStateException) {
                if (e.message != MotorLlmLocal.NO_CABE || local.maxTokensEntrada(m) >= limite) throw e
                // El tiempo y las llamadas cuentan solo el intento que vale (la carga ya está hecha).
                t0 = System.nanoTime(); llamadas = 0; tFinal = 0L; tPrimero = 0L
                resumidor(local.maxTokensEntrada(m)).resumir(peticion, lineas, alTexto = oyente)
            }
        } else {
            val (pid, modelo) = nubeDe(id)
            gestorNube.catalogo.deResumen(pid) ?: throw IllegalStateException("sin proveedor")
            nube.conCadena(listOf(pid), mapOf(pid to modelo)) { pv ->
                detalle = pv.modelo
                Resumidor(textos, pv.maxEntrada, null, "${pv.proveedor.id}/${pv.modelo}") { pet, alTexto ->
                    llamadas++
                    tFinal = System.nanoTime(); tPrimero = 0L
                    pv.generar(pet).texto.also(alTexto)
                }.resumir(peticion, lineas, alTexto = oyente)
            }.first
        }
        val fin = System.nanoTime()
        val seg = (fin - t0) / 1e9f
        val palabras = LogicaLaboratorio.palabras(texto).size
        val escritura = if (tPrimero > 0L && fin > tPrimero) (texto.length / 3.5f) / ((fin - tPrimero) / 1e9f) else 0f
        return ResultadoResumenLab(
            id = id, nombre = nombre, segundos = seg,
            primerTextoS = if (tPrimero > 0L && tFinal > 0L) (tPrimero - tFinal) / 1e9f else null,
            llamadas = llamadas, palabras = palabras, objetivo = objetivo,
            // En la nube la respuesta llega entera: no hay velocidad de escritura que medir.
            fichasPorS = if (id.startsWith(LOCAL)) escritura else 0f,
            cobertura = LogicaLaboratorio.cobertura(terminos, texto),
            ajena = LogicaLaboratorio.fraccionAjena(textoTrans, texto),
            ajenas = LogicaLaboratorio.palabrasAjenas(textoTrans, texto).take(15),
            texto = texto, detalle = detalle, temperaturas = Temperaturas.leer(contexto).texto(),
        )
    }

    /** Pide al juez notas de 0 a 10 del resumen frente a la transcripción (recortada a lo que le cabe). */
    private suspend fun juzgar(juez: String, transcripcion: String, resumen: String): Pair<Map<String, Int>, String> {
        val maxFichas = if (juez.startsWith(LOCAL)) local.maxTokensEntrada(juez.removePrefix(LOCAL))
        else gestorNube.catalogo.deResumen(nubeDe(juez).first)?.maxTokensEntrada?.takeIf { it > 0 } ?: 30_000
        val caben = Prompts.caracteres((maxFichas - Prompts.tokens(resumen) - 400).coerceAtLeast(500))
        val trans = if (transcripcion.length > caben) transcripcion.take(caben) + "\n[…]" else transcripcion
        val pet = PeticionLlm(
            sistema = contexto.getString(R.string.labr_juez_sistema),
            usuario = contexto.getString(R.string.labr_juez_usuario, trans, resumen),
            maxTokensSalida = 300, temperatura = 0f,
        )
        val respuesta = if (juez.startsWith(LOCAL)) local.generar(juez.removePrefix(LOCAL), pet, etapa = "$ETAPA · juez").texto
        else {
            val (pid, modelo) = nubeDe(juez)
            gestorNube.catalogo.deResumen(pid) ?: return emptyMap<String, Int>() to ""
            nube.generar(listOf(pid), mapOf(pid to modelo), pet).respuesta.texto
        }
        val comentario = respuesta.lines().firstOrNull { it.trim().lowercase(Locale.ROOT).startsWith("comentario") }
            ?.substringAfter(':')?.trim().orEmpty().take(300)
        return LogicaLaboratorio.notasJuez(respuesta) to comentario
    }

    private fun textoError(e: Throwable): String = when {
        e is ErrorNube -> contexto.getString(R.string.labr_error_nube, com.vozclara.app.trabajos.MensajesNube.mensaje(contexto, e))
        e.message == MotorLlmLocal.NO_CARGA -> contexto.getString(R.string.eval_error_carga)
        e.message == MotorLlmLocal.FALTA_MODELO -> contexto.getString(R.string.eval_error_sin_motor)
        e is OutOfMemoryError -> contexto.getString(R.string.eval_error_memoria)
        else -> contexto.getString(R.string.eval_error_otro)
    }

    private fun anotar(r: ResultadoResumenLab) {
        ComunLab.anotar(archivoRegistro(), buildString {
            append("  ").append(r.nombre).append(if (r.detalle.isNotBlank()) " (${r.detalle})" else "").append(": ")
            if (r.error != null) { append("error ").append(r.error).append('\n'); return@buildString }
            append("%.1f s · %d llamadas · ".format(Locale.ROOT, r.segundos, r.llamadas))
            r.primerTextoS?.let { append("primer texto %.1f s · ".format(Locale.ROOT, it)) }
            if (r.fichasPorS > 0f) append("≈%.1f fichas/s · ".format(Locale.ROOT, r.fichasPorS))
            append(r.palabras).append(" palabras de ≈").append(r.objetivo)
            r.cobertura?.let { append(" · cobertura %.0f %%".format(Locale.ROOT, it * 100)) }
            r.ajena?.let { append(" · ajenas %.0f %%".format(Locale.ROOT, it * 100)) }
            if (r.ajenas.isNotEmpty()) append(" (").append(r.ajenas.joinToString(", ")).append(')')
            append(r.temperaturas).append('\n')
            append("  «").append(r.texto.replace("\n", "\n   ")).append("»\n")
        })
    }

    companion object {
        private const val TAG = "VozClaraLabResumen"
        private const val CLAVE = "resumenes"
        const val LOCAL = "local:"
        const val NUBE = "nube:"
        const val REGISTRO = "laboratorio_resumenes.log"
        private const val ULTIMA = "laboratorio_resumenes_ultima.json"
        const val ETAPA = "Laboratorio · resumen"
        /** Minutos de transcripción (0 = entera). */
        val MINUTOS = listOf(5, 10, 20, 0)
    }
}
