package com.vozclara.app.trabajos

import android.content.Context
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.vozclara.app.datos.bd.Trabajo
import com.vozclara.app.datos.bd.TrabajoDao
import com.vozclara.app.datos.bd.TranscripcionDao
import com.vozclara.app.motores.asr.OpcionesAsr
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
) {
    private val wm by lazy { WorkManager.getInstance(contexto) }

    val activos: Flow<List<Trabajo>> get() = trabajos.observarActivos()
    val todos: Flow<List<Trabajo>> get() = trabajos.observarTodos()
    fun ultimo(audioId: Long, tipo: String): Flow<Trabajo?> = trabajos.observarUltimo(audioId, tipo)

    suspend fun encolarTranscripcion(audioId: Long, opciones: OpcionesAsr, desdeMs: Long?, hastaMs: Long?): String {
        val peticion = OneTimeWorkRequestBuilder<TranscripcionWorker>()
            .setInputData(
                workDataOf(
                    TranscripcionWorker.CLAVE_AUDIO to audioId,
                    TranscripcionWorker.CLAVE_OPCIONES to json.encodeToString(OpcionesAsr.serializer(), opciones),
                    TranscripcionWorker.CLAVE_DESDE to (desdeMs ?: -1L),
                    TranscripcionWorker.CLAVE_HASTA to (hastaMs ?: -1L),
                ),
            )
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .addTag(ETIQUETA).addTag(Trabajo.TIPO_TRANSCRIBIR)
            .build()
        val id = peticion.id.toString()
        trabajos.guardar(Trabajo(id = id, tipo = Trabajo.TIPO_TRANSCRIBIR, audioId = audioId))
        wm.enqueueUniqueWork(COLA_ASR, ExistingWorkPolicy.APPEND_OR_REPLACE, peticion)
        return id
    }

    suspend fun cancelar(id: String) {
        wm.cancelWorkById(java.util.UUID.fromString(id))
        val t = trabajos.obtener(id)
        // Si aún no había empezado, el worker no llega a marcarlo: se marca aquí.
        if (t != null && t.estado == Trabajo.EN_COLA) trabajos.terminar(id, Trabajo.CANCELADO, null, null)
    }

    suspend fun limpiarTerminados() = trabajos.limpiarTerminados()

    /** Al arrancar: los trabajos «en curso» sin worker vivo (cierre del proceso) pasan a error y se borran sus restos. */
    suspend fun repararInterrumpidos(motivo: String) {
        val vivos = runCatching { wm.getWorkInfosByTagFlow(ETIQUETA).first() }.getOrDefault(emptyList())
            .filter { !it.state.isFinished }.map { it.id.toString() }
        trabajos.marcarInterrumpidos(vivos.ifEmpty { listOf("") }, motivo)
        transcripciones.borrarHuerfanas()
    }

    companion object {
        const val ETIQUETA = "trabajo"
        const val COLA_ASR = "cola_asr"
        private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }
        fun leerOpciones(texto: String): OpcionesAsr = json.decodeFromString(OpcionesAsr.serializer(), texto)
        fun escribirOpciones(o: OpcionesAsr): String = json.encodeToString(OpcionesAsr.serializer(), o)
    }
}
