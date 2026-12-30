package com.vozclara.app.comun

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import java.io.File
import java.util.Locale

/**
 * Temperaturas del móvil al terminar una prueba (corrección 11): batería (siempre disponible), procesador (zonas térmicas
 * de `/sys/class/thermal` que el sistema deje leer: en muchos móviles ninguna), estado térmico y margen térmico de
 * Android (`getThermalHeadroom`: 1,0 = a punto de limitar la velocidad).
 */
data class Temperaturas(
    val bateriaC: Float?,
    /** La más alta de las zonas del procesador que se pueden leer. */
    val cpuC: Float?,
    /** Zona y valor de las zonas legibles (para el detalle del laboratorio). */
    val zonas: List<Pair<String, Float>>,
    val estadoTermico: Int?,
    val margenTermico: Float?,
) {
    /** « · batería 34,5 °C · CPU 52 °C · estado térmico 0 · margen térmico 0,42» (lo que haya). */
    fun texto(): String = buildString {
        bateriaC?.let { append(" · batería ").append("%.1f".format(Locale.ROOT, it)).append(" °C") }
        cpuC?.let { append(" · CPU ").append("%.0f".format(Locale.ROOT, it)).append(" °C") }
        estadoTermico?.let { append(" · estado térmico ").append(it) }
        margenTermico?.let { append(" · margen térmico ").append("%.2f".format(Locale.ROOT, it)) }
    }

    companion object {
        fun leer(contexto: Context): Temperaturas {
            val bateria = runCatching {
                contexto.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                    ?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)?.takeIf { it != Int.MIN_VALUE }?.div(10f)
            }.getOrNull()
            val pm = contexto.getSystemService(PowerManager::class.java)
            val margen = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                runCatching { pm?.getThermalHeadroom(0)?.takeIf { !it.isNaN() } }.getOrNull()
            } else null
            val zonas = zonasCpu()
            return Temperaturas(bateria, zonas.maxOfOrNull { it.second }, zonas, runCatching { pm?.currentThermalStatus }.getOrNull(), margen)
        }

        /** Zonas térmicas del procesador legibles (tipo con «cpu», «soc», «tsens», «ap», «mtk» o, en un PC, «x86_pkg»), en °C. */
        fun zonasCpu(): List<Pair<String, Float>> = runCatching {
            File("/sys/class/thermal").listFiles { f -> f.name.startsWith("thermal_zone") }.orEmpty().mapNotNull { z ->
                runCatching {
                    val tipo = File(z, "type").readText().trim()
                    val t = tipo.lowercase(Locale.ROOT)
                    if (!(t.contains("cpu") || t.contains("soc") || t.contains("tsens") || t.startsWith("ap") || t.contains("mtk") || t.startsWith("x86_pkg"))) return@runCatching null
                    val v = File(z, "temp").readText().trim().toFloat()
                    // Milésimas de grado (lo normal) o grados.
                    val c = if (v > 1000f) v / 1000f else v
                    if (c in 5f..130f) tipo to c else null
                }.getOrNull()
            }.ifEmpty { sensoresHwmon() }
        }.getOrDefault(emptyList())

        /**
         * PC con AMD (k10temp, zenpower) u otros sin zona térmica de CPU: sensores de /sys/class/hwmon (Tctl/Tdie,
         * «Package id»). En el móvil no suele haber ninguno legible.
         */
        private fun sensoresHwmon(): List<Pair<String, Float>> = runCatching {
            File("/sys/class/hwmon").listFiles().orEmpty().flatMap { h ->
                val nombre = runCatching { File(h, "name").readText().trim() }.getOrDefault("")
                if (nombre !in setOf("k10temp", "zenpower", "coretemp", "cpu_thermal")) return@flatMap emptyList()
                h.listFiles { f -> f.name.matches(Regex("temp\\d+_input")) }.orEmpty().mapNotNull { f ->
                    runCatching {
                        val etiqueta = runCatching { File(h, f.name.replace("_input", "_label")).readText().trim() }.getOrDefault(nombre)
                        val c = f.readText().trim().toFloat() / 1000f
                        if (c in 5f..130f) "$nombre $etiqueta" to c else null
                    }.getOrNull()
                }
            }
        }.getOrDefault(emptyList())
    }
}
