package com.vozclara.app.motores.asr

import java.io.File

/** Información de la CPU para elegir hilos. */
object Cpu {
    /** Núcleos «grandes»: los que llegan al menos al 70 % de la frecuencia máxima del SoC (2–8). */
    fun nucleosGrandes(): Int {
        val total = Runtime.getRuntime().availableProcessors()
        val frecuencias = (0 until total).mapNotNull { i ->
            runCatching { File("/sys/devices/system/cpu/cpu$i/cpufreq/cpuinfo_max_freq").readText().trim().toLong() }.getOrNull()
        }
        val n = if (frecuencias.isEmpty()) total / 2 else {
            val max = frecuencias.max()
            frecuencias.count { it >= max * 0.7 }
        }
        return n.coerceIn(2, 8)
    }
}
