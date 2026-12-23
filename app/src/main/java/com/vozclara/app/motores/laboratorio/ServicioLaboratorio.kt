package com.vozclara.app.motores.laboratorio

import android.content.Context
import android.os.Build
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.vozclara.app.R
import com.vozclara.app.trabajos.Notificaciones
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import javax.inject.Singleton

/** Avance de un laboratorio en marcha (para la notificación del servicio). */
data class AvanceLaboratorio(val titulo: String, val paso: String, val progreso: Float, val parar: () -> Unit)

/**
 * Corrección 14: laboratorios en marcha (modelos de voz, hablantes, resúmenes). Cada uno se apunta al empezar y se borra
 * al terminar; [TrabajoLaboratorio] sigue esta lista para mantener la app en primer plano mientras haya alguno.
 */
@Singleton
class RegistroLaboratorios @Inject constructor() {
    private val _activos = MutableStateFlow<Map<String, AvanceLaboratorio>>(emptyMap())
    val activos: StateFlow<Map<String, AvanceLaboratorio>> = _activos.asStateFlow()

    fun publicar(clave: String, avance: AvanceLaboratorio) = _activos.update { it + (clave to avance) }
    fun terminar(clave: String) = _activos.update { it - clave }
    fun pararTodos() = _activos.value.values.forEach { runCatching { it.parar() } }
}

/** Corrección 14: pone la app en primer plano mientras evalúa un laboratorio. */
object ServicioLaboratorio {
    private const val NOMBRE = "laboratorio_primer_plano"

    /**
     * Pide el primer plano (llamar con la app delante, al pulsar «Evaluar»). En la c30 era un servicio propio, pero
     * Android 17 lo rechazaba en el móvil de pruebas («Starting FGS with type none», aunque pedía mediaProcessing). Ahora
     * es un trabajo de WorkManager, el mismo camino que ya usan las transcripciones en ese móvil. WorkManager mantiene
     * la CPU despierta mientras dura. El laboratorio en vivo por el altavoz no recibe el tipo «micrófono», así que hay
     * que seguir con la app delante.
     */
    @Suppress("UNUSED_PARAMETER")
    fun iniciar(contexto: Context, microfono: Boolean = false) {
        runCatching {
            WorkManager.getInstance(contexto).enqueueUniqueWork(
                NOMBRE, ExistingWorkPolicy.APPEND_OR_REPLACE, OneTimeWorkRequestBuilder<TrabajoLaboratorio>().addTag(NOMBRE).build(),
            )
        }.onFailure { android.util.Log.w("VozClaraLaboratorio", "No se pudo pedir el primer plano del laboratorio", it) }
    }
}

/**
 * Trabajo en primer plano (mediaProcessing en Android 15+, dataSync antes) mientras haya algún laboratorio apuntado en
 * [RegistroLaboratorios]. La notificación lleva el paso, el progreso y «Cancelar», que para todos los laboratorios.
 */
@HiltWorker
class TrabajoLaboratorio @AssistedInject constructor(
    @Assisted contexto: Context,
    @Assisted parametros: WorkerParameters,
    private val registro: RegistroLaboratorios,
) : CoroutineWorker(contexto, parametros) {

    override suspend fun getForegroundInfo(): ForegroundInfo = info(registro.activos.value)

    override suspend fun doWork(): Result {
        try {
            runCatching { setForeground(info(registro.activos.value)) }
                .onFailure { android.util.Log.w(TAG, "No se pudo pasar a primer plano", it) }
            // Si el laboratorio no llega a apuntarse (falló antes), el trabajo no se queda colgado.
            withTimeoutOrNull(15_000) { registro.activos.first { it.isNotEmpty() } } ?: return Result.success()
            var ultimo = 0L
            registro.activos.first { activos ->
                if (activos.isNotEmpty() && System.currentTimeMillis() - ultimo >= 1_000) {
                    ultimo = System.currentTimeMillis()
                    runCatching { setForeground(info(activos)) }
                }
                activos.isEmpty()
            }
            return Result.success()
        } catch (e: CancellationException) {
            // Solo «Cancelar» en la notificación para los laboratorios; si lo para el sistema (p. ej. sin primer plano,
            // al llegar al tope de un trabajo normal), siguen como antes de esta corrección.
            if (Build.VERSION.SDK_INT >= 31 && stopReason == WorkInfo.STOP_REASON_CANCELLED_BY_APP) registro.pararTodos()
            else android.util.Log.i(TAG, "Primer plano del laboratorio parado por el sistema (motivo ${if (Build.VERSION.SDK_INT >= 31) stopReason else -1})")
            throw e
        }
    }

    private fun info(activos: Map<String, AvanceLaboratorio>): ForegroundInfo {
        val a = activos.values.firstOrNull()
        val cuantos = activos.size
        val titulo = a?.titulo ?: applicationContext.getString(R.string.lab_servicio_titulo)
        val texto = listOfNotNull(
            a?.paso?.takeIf { it.isNotBlank() },
            if (cuantos > 1) applicationContext.resources.getQuantityString(R.plurals.lab_servicio_mas, cuantos - 1, cuantos - 1) else null,
        ).joinToString(" · ")
        return Notificaciones.primerPlano(
            applicationContext, id, ID_NOTIF, titulo, texto, if (a == null || a.progreso <= 0f) -1f else a.progreso,
            R.drawable.ic_notif_transcribir,
        )
    }

    private companion object {
        const val TAG = "VozClaraLaboratorio"
        const val ID_NOTIF = 1003
    }
}
