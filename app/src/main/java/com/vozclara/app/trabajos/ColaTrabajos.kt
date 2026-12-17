package com.vozclara.app.trabajos

import android.content.Context
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.vozclara.app.datos.bd.Trabajo
import com.vozclara.app.datos.bd.TrabajoDao
import com.vozclara.app.datos.bd.TranscripcionDao
import com.vozclara.app.motores.asr.OpcionesAsr
import com.vozclara.app.motores.hablantes.OpcionesHablantes
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Cola de trabajos largos (WorkManager). Las transcripciones van en una cadena única («cola_asr») para que
 * se hagan de una en una, en orden (cola por lotes). El estado visible se guarda en la tabla `trabajo`.
 */
@Singleton
class ColaTrabajos @Inject constructor(
    @ApplicationContext private val contexto: Context,
    private val trabajos: TrabajoDao,
    private val transcripciones: TranscripcionDao,
    private val resumenes: com.vozclara.app.datos.bd.ResumenDao,
    private val archivos: com.vozclara.app.datos.archivos.ArchivosAudio,
) {
    private val wm by lazy { WorkManager.getInstance(contexto) }

    val activos: Flow<List<Trabajo>> get() = trabajos.observarActivos()
    val todos: Flow<List<Trabajo>> get() = trabajos.observarTodos()
    fun ultimo(audioId: Long, tipo: String): Flow<Trabajo?> = trabajos.observarUltimo(audioId, tipo)

    /** Último trabajo de transcripción o de hablantes de un audio. */
    fun ultimoAsr(audioId: Long): Flow<Trabajo?> = trabajos.observarUltimoDe(audioId, listOf(Trabajo.TIPO_TRANSCRIBIR, Trabajo.TIPO_HABLANTES))

    /**
     * Encola una transcripción ([hablantes] != null: con hablantes). Con [baseId] solo se reconocen los hablantes
     * de esa transcripción (sin volver a transcribir).
     */
    suspend fun encolarTranscripcion(
        audioId: Long, opciones: OpcionesAsr, desdeMs: Long?, hastaMs: Long?,
        hablantes: OpcionesHablantes? = null, baseId: Long? = null,
        /** «Hacerlo todo»: pasos que faltan tras este (ver [FlujoAutomatico]). */
        flujo: String? = null,
    ): String {
        val tipo = if (baseId != null) Trabajo.TIPO_HABLANTES else Trabajo.TIPO_TRANSCRIBIR
        val peticion = Condiciones.preparar(OneTimeWorkRequestBuilder<TranscripcionWorker>())
            .setInputData(
                workDataOf(
                    TranscripcionWorker.CLAVE_AUDIO to audioId,
                    TranscripcionWorker.CLAVE_OPCIONES to json.encodeToString(OpcionesAsr.serializer(), opciones),
                    TranscripcionWorker.CLAVE_DESDE to (desdeMs ?: -1L),
                    TranscripcionWorker.CLAVE_HASTA to (hastaMs ?: -1L),
                    TranscripcionWorker.CLAVE_HABLANTES to hablantes?.let { json.encodeToString(OpcionesHablantes.serializer(), it) },
                    TranscripcionWorker.CLAVE_BASE to (baseId ?: -1L),
                    CLAVE_FLUJO to flujo,
                ),
            )
            .addTag(ETIQUETA).addTag(tipo)
            .build()
        val id = peticion.id.toString()
        trabajos.guardar(Trabajo(id = id, tipo = tipo, audioId = audioId))
        // Cada transcripción es un trabajo independiente (si una falla o se cancela, las demás siguen);
        // el orden y el «de una en una» los garantiza [turnoAsr].
        wm.enqueue(peticion)
        return id
    }

    /**
     * Renderiza la versión tratada de un audio con su cadena actual. Un render nuevo sustituye al que hubiera en curso
     * o en cola (REPLACE): siempre se renderiza la cadena entera, así que el anterior ya no sirve.
     */
    suspend fun encolarTratamiento(audioId: Long, autoMejora: Boolean = false, flujo: String? = null): String {
        trabajos.cancelarActivos(audioId, Trabajo.TIPO_TRATAR)
        val peticion = Condiciones.preparar(OneTimeWorkRequestBuilder<TratamientoWorker>())
            .setInputData(workDataOf(TratamientoWorker.CLAVE_AUDIO to audioId, TratamientoWorker.CLAVE_AUTO to autoMejora, CLAVE_FLUJO to flujo))
            .addTag(ETIQUETA).addTag(Trabajo.TIPO_TRATAR)
            .build()
        val id = peticion.id.toString()
        trabajos.guardar(Trabajo(id = id, tipo = Trabajo.TIPO_TRATAR, audioId = audioId))
        wm.enqueueUniqueWork("tratar_$audioId", androidx.work.ExistingWorkPolicy.REPLACE, peticion)
        return id
    }

    /**
     * Encola un resumen ya creado en la tabla `resumen`. Cada uno es un trabajo independiente: con la nube se hacen
     * en paralelo; con el modelo local esperan su turno dentro del motor.
     */
    suspend fun encolarResumen(resumenId: Long, audioId: Long): String {
        val peticion = Condiciones.preparar(OneTimeWorkRequestBuilder<ResumenWorker>())
            .setInputData(workDataOf(ResumenWorker.CLAVE_RESUMEN to resumenId))
            .addTag(ETIQUETA).addTag(Trabajo.TIPO_RESUMIR)
            .build()
        val id = peticion.id.toString()
        trabajos.guardar(Trabajo(id = id, tipo = Trabajo.TIPO_RESUMIR, audioId = audioId))
        resumenes.ponerTrabajo(resumenId, id)
        wm.enqueue(peticion)
        return id
    }

    /** Turno de transcripción: solo un modelo grande en memoria a la vez; los demás esperan «En cola». */
    val turnoAsr = kotlinx.coroutines.sync.Mutex()

    /** Cancela el render de un audio (en curso o en cola). */
    suspend fun cancelarTratamiento(audioId: Long) {
        trabajos.cancelarActivos(audioId, Trabajo.TIPO_TRATAR)
        wm.cancelUniqueWork("tratar_$audioId")
    }

    /** Devuelve true si el trabajo estaba en marcha (su worker se encargará de marcar lo que haga falta). */
    suspend fun cancelar(id: String): Boolean {
        val t = trabajos.obtener(id)
        // Se marca antes de cancelar: el worker distingue así la cancelación del usuario de una parada del sistema.
        if (t != null && t.estado == Trabajo.EN_CURSO) {
            trabajos.actualizar(id, Trabajo.EN_CURSO, t.progreso, ETAPA_CANCELANDO, null)
        }
        wm.cancelWorkById(java.util.UUID.fromString(id))
        // Si aún no había empezado, el worker no llega a marcarlo: se marca aquí.
        if (t != null && t.estado == Trabajo.EN_COLA) {
            trabajos.terminar(id, Trabajo.CANCELADO, null, null)
            // Una transcripción parada por el sistema espera en la cola con lo ya hecho: se borra con su punto de control.
            t.resultadoId?.let { borrarAMedias(it) }
        }
        return t != null && t.estado == Trabajo.EN_CURSO
    }

    /** Borra la transcripción [id] y su punto de control si quedó a medias. */
    suspend fun borrarAMedias(id: Long) {
        val tr = transcripciones.obtener(id)?.takeIf { it.enCurso } ?: return
        transcripciones.borrar(tr.id)
        PuntoAsr.archivo(archivos.carpeta(tr.audioId), tr.id).delete()
    }

    suspend fun limpiarTerminados() = trabajos.limpiarTerminados()

    /** Al arrancar: los trabajos «en curso» sin worker vivo (cierre del proceso) pasan a error y se borran sus restos. */
    suspend fun repararInterrumpidos(motivo: String) {
        val vivos = runCatching { wm.getWorkInfosByTagFlow(ETIQUETA).first() }.getOrDefault(emptyList())
            .filter { !it.state.isFinished }.map { it.id.toString() }
        trabajos.marcarInterrumpidos(vivos.ifEmpty { listOf("") }, motivo)
        transcripciones.borrarHuerfanas()
        resumenes.marcarInterrumpidos(vivos.ifEmpty { listOf("") }, motivo)
    }

    companion object {
        const val ETIQUETA = "trabajo"
        const val ETAPA_CANCELANDO = "cancelando"
        /** Pasos de «Hacerlo todo» que faltan tras el trabajo (ver [FlujoAutomatico]). */
        const val CLAVE_FLUJO = "flujo"
        private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }
        fun leerOpciones(texto: String): OpcionesAsr = json.decodeFromString(OpcionesAsr.serializer(), texto)
        fun escribirOpciones(o: OpcionesAsr): String = json.encodeToString(OpcionesAsr.serializer(), o)
        fun leerHablantes(texto: String): OpcionesHablantes = json.decodeFromString(OpcionesHablantes.serializer(), texto)
    }
}
