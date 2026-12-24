package com.vozclara.app.trabajos

import android.content.Context
import com.vozclara.app.MainActivity
import com.vozclara.app.R
import com.vozclara.app.comun.EstadoGlobal
import com.vozclara.app.comun.ModoUso
import com.vozclara.app.comun.Red
import com.vozclara.app.datos.ajustes.AccionTras
import com.vozclara.app.datos.ajustes.Ajustes
import com.vozclara.app.datos.bd.AudioDao
import com.vozclara.app.datos.bd.Resumen
import com.vozclara.app.datos.bd.ResumenDao
import com.vozclara.app.datos.bd.TranscripcionDao
import com.vozclara.app.datos.bd.TratamientoDao
import com.vozclara.app.motores.asr.ContextoNube
import com.vozclara.app.motores.asr.Cpu
import com.vozclara.app.motores.asr.Eleccion
import com.vozclara.app.motores.asr.SelectorMotores
import com.vozclara.app.motores.hablantes.PreajustesHablantes
import com.vozclara.app.motores.modelos.CatalogoModelos
import com.vozclara.app.motores.modelos.GestorModelos
import com.vozclara.app.motores.nube.GestorNube
import com.vozclara.app.resumen.AjustesResumen
import com.vozclara.app.resumen.EleccionResumen
import com.vozclara.app.resumen.ElementoResumen
import com.vozclara.app.resumen.ExtensionResumen
import com.vozclara.app.resumen.PeticionResumen
import com.vozclara.app.resumen.SelectorResumen
import com.vozclara.app.resumen.TipoResumen
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

/** Pasos de «Hacerlo todo» (docs/01_ESPECIFICACION.md §0.4). */
enum class PasoFlujo { MEJORAR, TRANSCRIBIR, RESUMIR }

/**
 * «Hacerlo todo» y la acción tras grabar o importar: **Mejorar automáticamente → Transcribir con hablantes (auto) →
 * Resumen**, con los ajustes por defecto (los del modo Simple). Cada paso es un trabajo normal de la cola; al terminar
 * bien, su worker llama a [continuar] con los pasos que faltan. Si uno falla o se cancela, la cadena se detiene.
 * Sin interfaz por medio: los servicios de nube que piden un aviso de privacidad aún no aceptado se saltan.
 */
@Singleton
class FlujoAutomatico @Inject constructor(
    @ApplicationContext private val contexto: Context,
    private val global: EstadoGlobal,
    private val cola: ColaTrabajos,
    private val audios: AudioDao,
    private val transcripciones: TranscripcionDao,
    private val tratamiento: TratamientoDao,
    private val resumenes: ResumenDao,
    private val trabajos: com.vozclara.app.datos.bd.TrabajoDao,
    private val modelos: GestorModelos,
    private val nube: GestorNube,
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private suspend fun ajustes(): Ajustes = global.ajustes.filterNotNull().first()

    /** «Hacerlo todo» con los pasos elegidos en Ajustes generales. */
    suspend fun hacerloTodo(audioId: Long) {
        val g = ajustes().generales
        iniciar(audioId, pasosDe(g.todoMejorar, g.todoTranscribir, g.todoResumir))
    }

    /** Acción automática tras grabar o importar (Ajustes generales). */
    suspend fun trasNuevoAudio(audioId: Long) {
        val g = ajustes().generales
        val pasos = when (g.accionTras) {
            AccionTras.NADA -> return
            AccionTras.MEJORAR -> listOf(PasoFlujo.MEJORAR)
            AccionTras.TRANSCRIBIR -> listOf(PasoFlujo.TRANSCRIBIR)
            AccionTras.TODO -> pasosDe(g.todoMejorar, g.todoTranscribir, g.todoResumir)
        }
        iniciar(audioId, pasos)
    }

    private val arrancando = kotlinx.coroutines.sync.Mutex()

    /**
     * Empieza una cadena. Si el audio ya tiene trabajos en marcha (doble toque, o ya se está procesando) no hace nada;
     * los pasos ya hechos se saltan en [continuar].
     */
    suspend fun iniciar(audioId: Long, pasos: List<PasoFlujo>) {
        val ocupado = arrancando.withLock {
            trabajos.observarActivos().first().any { it.audioId == audioId }.also { if (!it) continuar(audioId, pasos) }
        }
        if (ocupado) android.util.Log.i("VozClaraFlujo", "Audio $audioId ya en proceso: no se repite")
    }

    /** Lanza el primer paso de [pasos] (el resto va con su trabajo). */
    suspend fun continuar(audioId: Long, pasos: List<PasoFlujo>) {
        val paso = pasos.firstOrNull() ?: return
        val resto = pasos.drop(1)
        val audio = audios.obtener(audioId) ?: return
        if (audio.borradoEn != null) return
        when (paso) {
            PasoFlujo.MEJORAR ->
                // Si ya tiene tratamiento, no se toca: se pasa al siguiente paso.
                if (tratamiento.activas(audioId).isNotEmpty()) continuar(audioId, resto)
                else cola.encolarTratamiento(audioId, autoMejora = true, flujo = codificar(resto))
            PasoFlujo.TRANSCRIBIR ->
                // Ya transcrito: no se repite (ni se gasta cupo de nube); se pasa al siguiente paso. Auditoría c31: el texto
                // en vivo es preliminar y no cuenta (decisión de la fase 07): antes, tras grabar con texto en vivo, «Hacerlo
                // todo» no transcribía con calidad.
                if (transcripciones.observarActiva(audioId).first()?.let { !it.enCurso && it.tipo != com.vozclara.app.datos.bd.Transcripcion.TIPO_VIVO } == true)
                    continuar(audioId, resto)
                else transcribir(audioId, audio.duracionMs, audio.nombre, resto)
            PasoFlujo.RESUMIR ->
                // Con un resumen hecho o en marcha no se pide otro.
                if (resumenes.observarDe(audioId).first().none { it.estado == com.vozclara.app.datos.bd.Resumen.HECHO || it.estado == com.vozclara.app.datos.bd.Resumen.EN_CURSO })
                    resumir(audioId, audio.nombre)
        }
    }

    private suspend fun transcribir(audioId: Long, duracionMs: Long, nombre: String, resto: List<PasoFlujo>) {
        val a = ajustes()
        val huellaOk = modelos.huella?.let { modelos.instalado(it.id) } ?: false
        val ctx = ContextoNube(
            catalogo = nube.catalogo, ajustes = a.nube, configurados = nube.configurados(nube.claves.guardadas.value),
            usos = nube.contador.estados(), hayRed = Red.nubeDisponible(contexto, a.rendimiento.nubeSoloWifi), duracionMs = duracionMs,
        )
        val e = SelectorMotores.elegir(ModoUso.SIMPLE, a.transcripcion, modelos.catalogo, modelos::instalado, Cpu.nucleosGrandes(), ctx, true)
        val opciones = when (e) {
            is Eleccion.Local -> e.opciones
            is Eleccion.Nube -> {
                val permitidos = e.opciones.nube.filter { id -> sinAvisoPendiente(id, a) }
                when {
                    permitidos.isNotEmpty() -> e.opciones.copy(nube = permitidos)
                    e.opciones.modelo.isNotBlank() && modelos.instalado(e.opciones.modelo) -> e.opciones.copy(nube = emptyList())
                    else -> null
                }
            }
            else -> null
        } ?: return detener(nombre, R.string.flujo_sin_transcribir, MainActivity.ACCION_ABRIR_TRANSCRIBIR)
        // Hablantes: con la huella de voz descargada (o si la nube los reconoce); si no, se transcribe sin ellos.
        val nubeHablantes = opciones.nube.firstOrNull()?.let { nube.proveedor(it)?.hablantes } == true
        val hablantes = if (huellaOk || nubeHablantes) PreajustesHablantes.resolver(ModoUso.SIMPLE, a.transcripcion.hablantes, Cpu.nucleosGrandes()) else null
        // Respeta «Transcribir el audio mejorado» aunque el flujo use la elección automática (Simple).
        cola.encolarTranscripcion(audioId, opciones.copy(conHablantes = hablantes != null, usarTratado = a.transcripcion.usarTratado), null, null, hablantes, flujo = codificar(resto))
    }

    /**
     * Modelo local con el que se hará el resumen si [pasos] lo incluye y no irá a la nube (para precargarlo mientras se
     * transcribe); null si no.
     */
    /** Fichas de salida del resumen del flujo (según la extensión de los ajustes), para precargar Gemma (bloque 7). */
    suspend fun salidaResumenPrevista(): Int =
        com.vozclara.app.resumen.Prompts.maxSalida(com.vozclara.app.resumen.PeticionResumen(extension = ajustes().resumen.extension))

    suspend fun resumenLocalPrevisto(pasos: List<PasoFlujo>): String? {
        if (PasoFlujo.RESUMIR !in pasos) return null
        val a = ajustes()
        val local = (listOfNotNull(CatalogoModelos.llmPredeterminado(modelos.catalogo)) + modelos.catalogo.llm).firstOrNull { modelos.instalado(it.id) }?.id
            ?: return null
        val e = SelectorResumen.elegir(
            ModoUso.SIMPLE, a.resumen, nube.catalogo, a.nube, nube.configurados(nube.claves.guardadas.value), nube.contador.estados(),
            Red.nubeDisponible(contexto, a.rendimiento.nubeSoloWifi), local, modelos::instalado,
        )
        return when (e) {
            is EleccionResumen.Local -> e.modelo.takeIf { modelos.instalado(it) }
            is EleccionResumen.Nube ->
                e.respaldoLocal?.takeIf { e.cadena.none { id -> sinAvisoPendiente(id, a) } && modelos.instalado(it) }
            else -> null
        }
    }

    private suspend fun resumir(audioId: Long, nombre: String) {
        val a = ajustes()
        val t = transcripciones.observarActiva(audioId).first() ?: return detener(nombre, R.string.flujo_sin_resumir, MainActivity.ACCION_ABRIR_RESUMIR)
        val local = (listOfNotNull(CatalogoModelos.llmPredeterminado(modelos.catalogo)) + modelos.catalogo.llm).firstOrNull { modelos.instalado(it.id) }?.id
            ?: CatalogoModelos.llmPredeterminado(modelos.catalogo)?.id
        val e = SelectorResumen.elegir(
            ModoUso.SIMPLE, a.resumen, nube.catalogo, a.nube, nube.configurados(nube.claves.guardadas.value), nube.contador.estados(),
            Red.nubeDisponible(contexto, a.rendimiento.nubeSoloWifi), local, modelos::instalado,
        )
        val base = PeticionResumen(
            plantilla = AjustesResumen.PLANTILLA_AUTO, tipo = TipoResumen.IDEAS.name, extension = ExtensionResumen.MEDIO.name,
            elementos = listOf(ElementoResumen.PUNTOS_CLAVE.name),
        )
        val p = when (e) {
            is EleccionResumen.Local -> base.copy(local = e.modelo)
            is EleccionResumen.Nube -> {
                val permitidos = e.cadena.filter { id -> sinAvisoPendiente(id, a) }
                when {
                    permitidos.isNotEmpty() -> base.copy(nube = permitidos, modelosNube = e.modelos, respaldoLocal = e.respaldoLocal)
                    e.respaldoLocal != null && modelos.instalado(e.respaldoLocal) -> base.copy(local = e.respaldoLocal)
                    else -> null
                }
            }
            else -> null
        } ?: return detener(nombre, R.string.flujo_sin_resumir, MainActivity.ACCION_ABRIR_RESUMIR)
        val id = resumenes.insertar(
            Resumen(
                audioId = audioId, transcripcionId = t.id, lote = System.currentTimeMillis(), plantilla = p.plantilla, tipo = p.tipo,
                extension = p.extension, peticionJson = json.encodeToString(PeticionResumen.serializer(), p),
            ),
        )
        cola.encolarResumen(id, audioId)
    }

    /** Un servicio se puede usar sin preguntar: no entrena con los datos (o ya se aceptó) y no se pidió avisar siempre. */
    private fun sinAvisoPendiente(id: String, a: Ajustes): Boolean {
        if (a.privacidad.avisarNube) return false
        val p = nube.proveedor(id) ?: return false
        return !p.entrenaConDatos || id in a.nube.avisosAceptados
    }

    private fun detener(nombre: String, motivo: Int, accion: String) {
        Notificaciones.avisar(
            contexto, AVISO_FLUJO + (nombre.hashCode() and 0xff), contexto.getString(R.string.flujo_detenido_titulo, nombre),
            contexto.getString(motivo), R.drawable.ic_notif_transcribir, accion,
        )
    }

    companion object {
        private const val AVISO_FLUJO = 9_000

        fun pasosDe(mejorar: Boolean, transcribir: Boolean, resumir: Boolean): List<PasoFlujo> = buildList {
            if (mejorar) add(PasoFlujo.MEJORAR)
            if (transcribir) add(PasoFlujo.TRANSCRIBIR)
            if (resumir) add(PasoFlujo.RESUMIR)
        }

        fun codificar(pasos: List<PasoFlujo>): String? = pasos.takeIf { it.isNotEmpty() }?.joinToString(",") { it.name }

        fun decodificar(texto: String?): List<PasoFlujo> =
            texto.orEmpty().split(',').mapNotNull { n -> PasoFlujo.entries.firstOrNull { it.name == n.trim() } }
    }
}
