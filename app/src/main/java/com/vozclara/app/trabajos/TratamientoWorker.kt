package com.vozclara.app.trabajos

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkInfo
import androidx.work.WorkManager
import kotlinx.coroutines.flow.first
import androidx.work.WorkerParameters
import com.vozclara.app.MainActivity
import com.vozclara.app.R
import com.vozclara.app.datos.bd.AudioDao
import com.vozclara.app.datos.bd.Trabajo
import com.vozclara.app.datos.bd.TrabajoDao
import com.vozclara.app.datos.bd.TratamientoDao
import com.vozclara.app.motores.audio.FormatoNoCompatible
import com.vozclara.app.tratamiento.Herramienta
import com.vozclara.app.tratamiento.MotorTratamiento
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext

/**
 * Genera la versión tratada de un audio con su cadena de operaciones activa (en primer plano, con progreso y
 * «Cancelar»). Los trabajos de un mismo audio van encadenados: si se aplica otra operación mientras se renderiza,
 * el siguiente parte de la versión que deje este y solo aplica lo nuevo.
 */
@HiltWorker
class TratamientoWorker @AssistedInject constructor(
    @Assisted contexto: Context,
    @Assisted parametros: WorkerParameters,
    private val audios: AudioDao,
    private val trabajos: TrabajoDao,
    private val tratamiento: TratamientoDao,
    private val motor: MotorTratamiento,
) : CoroutineWorker(contexto, parametros) {

    private val idTrabajo = id.toString()
    private val idNotificacion = 5000 + (id.hashCode() and 0x3ff)
    private var nombreAudio = ""
    private var ultima = 0L

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val audio = audios.obtener(inputData.getLong(CLAVE_AUDIO, -1))
        if (audio == null) {
            trabajos.terminar(idTrabajo, Trabajo.ERROR, texto(R.string.trabajo_error_audio), null)
            return@withContext Result.failure()
        }
        if (trabajos.obtener(idTrabajo)?.estado == Trabajo.CANCELADO) return@withContext Result.success()
        nombreAudio = audio.nombre
        runCatching { setForeground(primerPlano(-1f, texto(R.string.etapa_preparando))) }
        trabajos.actualizar(idTrabajo, Trabajo.EN_CURSO, 0f, texto(R.string.etapa_preparando), null)
        val ops = tratamiento.activas(audio.id)
        try {
            val v = motor.render(audio, { p, i -> informar(p, i, ops.getOrNull(i)?.tipo) }, { isStopped })
            trabajos.terminar(idTrabajo, Trabajo.HECHO, null, v?.id)
            Result.success()
        } catch (e: CancellationException) {
            withContext(NonCancellable) {
                // Cancelado por el usuario o sustituido por otro render: CANCELADO. Parada del sistema: vuelve a la cola
                // y WorkManager lo reintentará.
                val t = trabajos.obtener(idTrabajo)
                val enWm = runCatching { WorkManager.getInstance(applicationContext).getWorkInfoByIdFlow(id).first()?.state == WorkInfo.State.CANCELLED }
                    .getOrDefault(false)
                if (t == null || t.estado == Trabajo.CANCELADO || t.etapa == ColaTrabajos.ETAPA_CANCELANDO || enWm || !isStopped) {
                    trabajos.terminar(idTrabajo, Trabajo.CANCELADO, null, null)
                } else trabajos.actualizar(idTrabajo, Trabajo.EN_COLA, 0f, "", null)
            }
            throw e
        } catch (e: Throwable) {
            val msg = if (e is FormatoNoCompatible) texto(R.string.trabajo_error_audio) else texto(R.string.tratar_error_render)
            trabajos.terminar(idTrabajo, Trabajo.ERROR, msg, null)
            Notificaciones.avisar(applicationContext, idNotificacion + 10_000, texto(R.string.tratar_error_titulo, nombreAudio), msg,
                R.drawable.ic_notif_tratar, MainActivity.ACCION_ABRIR_TRATAR)
            Result.failure()
        }
    }

    /** Guarda el avance como mucho dos veces por segundo (se llama desde el hilo del DSP). */
    private fun informar(p: Float, indice: Int, tipo: String?) {
        val ahora = System.currentTimeMillis()
        if (ahora - ultima < 500) return
        ultima = ahora
        val etapa = Herramienta.de(tipo.orEmpty())?.let { texto(R.string.tratar_etapa_op, texto(it.titulo)) }
            ?: if (indice < 0 && p < 0.5f) texto(R.string.etapa_preparando) else texto(R.string.tratar_etapa_guardando)
        runBlocking { trabajos.actualizar(idTrabajo, Trabajo.EN_CURSO, p, etapa, null) }
        runCatching { runBlocking { setForeground(primerPlano(p, etapa)) } }
    }

    override suspend fun getForegroundInfo() = primerPlano(0f, texto(R.string.etapa_preparando))

    private fun texto(res: Int, vararg args: Any): String = applicationContext.getString(res, *args)

    private fun primerPlano(progreso: Float, etapa: String) = Notificaciones.primerPlano(
        applicationContext, id, idNotificacion, texto(R.string.notif_tratando, nombreAudio), etapa, progreso,
        R.drawable.ic_notif_tratar, MainActivity.ACCION_ABRIR_TRATAR,
    )

    companion object {
        const val CLAVE_AUDIO = "audio"
    }
}
