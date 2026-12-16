package com.vozclara.app.trabajos

import android.content.Context
import android.os.PowerManager
import androidx.work.Constraints
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OutOfQuotaPolicy
import com.vozclara.app.datos.ajustes.AjustesRendimiento
import kotlinx.coroutines.delay

/**
 * Ajustes › Configuración de rendimiento aplicados a la cola de trabajos (los actualiza [com.vozclara.app.VozClaraApp]).
 * Las condiciones de batería y carga se piden a WorkManager; el calor se comprueba al empezar cada trabajo.
 */
object Condiciones {
    @Volatile var rendimiento: AjustesRendimiento = AjustesRendimiento()

    /**
     * Prepara una petición de trabajo: con «Procesar solo cargando» o «Ahorro de batería», WorkManager espera a que se
     * cumplan (los trabajos urgentes de Android no admiten esas condiciones, así que entonces no se marcan como urgentes).
     */
    fun <B : OneTimeWorkRequest.Builder> preparar(b: B, r: AjustesRendimiento = rendimiento): B {
        if (r.soloCargando || r.ahorroBateria) {
            b.setConstraints(
                Constraints.Builder()
                    .setRequiresCharging(r.soloCargando)
                    .setRequiresBatteryNotLow(r.ahorroBateria)
                    .build(),
            )
        } else {
            b.setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
        }
        return b
    }

    /** Red que exigen las descargas de modelos. */
    fun redDescargas(r: AjustesRendimiento = rendimiento): NetworkType =
        if (r.descargasSoloWifi) NetworkType.UNMETERED else NetworkType.CONNECTED

    /** «Pausar si el móvil se calienta»: espera (hasta [maxMs]) mientras el estado térmico sea grave o peor. */
    suspend fun esperarTemperatura(contexto: Context, alEsperar: () -> Unit = {}, maxMs: Long = 10 * 60_000L) {
        if (!rendimiento.pausarCalor) return
        val pm = contexto.getSystemService(PowerManager::class.java) ?: return
        var esperado = 0L
        var avisado = false
        while (pm.currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE && esperado < maxMs) {
            if (!avisado) { alEsperar(); avisado = true }
            delay(PASO_MS); esperado += PASO_MS
        }
    }

    private var activosResumen = 0
    private val cerrojo = Any()

    /** Turno para un resumen: como mucho «Máximo de trabajos simultáneos» a la vez. */
    suspend fun <T> conTurnoResumen(bloque: suspend () -> T): T {
        while (true) {
            val ok = synchronized(cerrojo) {
                if (activosResumen < rendimiento.maxSimultaneos.coerceIn(1, 4)) { activosResumen++; true } else false
            }
            if (ok) break
            delay(500)
        }
        try { return bloque() } finally { synchronized(cerrojo) { activosResumen-- } }
    }

    private const val PASO_MS = 15_000L
}
