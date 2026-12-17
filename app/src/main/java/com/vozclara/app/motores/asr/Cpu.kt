package com.vozclara.app.motores.asr

import com.vozclara.nativo.NucleosCpu
import java.io.File

/** Información de la CPU para elegir hilos. */
object Cpu {
    /** Índices de CPU posibles (de /sys: availableProcessors() puede dejar fuera núcleos apagados en ese momento). */
    private fun todos(): IntArray = runCatching {
        File("/sys/devices/system/cpu/possible").readText().trim().split(',').flatMap { r ->
            val p = r.split('-').map { it.trim().toInt() }
            if (p.size == 2) (p[0]..p[1]).toList() else listOf(p[0])
        }.toIntArray()
    }.getOrNull()?.takeIf { it.isNotEmpty() } ?: IntArray(Runtime.getRuntime().availableProcessors()) { it }

    private fun frecuencias(): List<Pair<Int, Long>> = todos().toList().mapNotNull { i ->
        runCatching { i to File("/sys/devices/system/cpu/cpu$i/cpufreq/cpuinfo_max_freq").readText().trim().toLong() }.getOrNull()
    }

    /** Índices de los núcleos «grandes»: los que llegan al menos al 70 % de la frecuencia máxima del SoC. */
    fun indicesGrandes(): List<Int> = grandes

    // Las frecuencias máximas no cambian: se leen una vez (enNucleosRapidos se llama a menudo, p. ej. por bloque).
    private val grandes: List<Int> by lazy {
        val f = frecuencias()
        if (f.isEmpty()) return@lazy emptyList()
        val max = f.maxOf { it.second }
        f.filter { it.second >= max * 0.7 }.map { it.first }
    }

    /** Núcleos «grandes» (2–8). */
    fun nucleosGrandes(): Int {
        val total = Runtime.getRuntime().availableProcessors()
        val n = indicesGrandes().size.takeIf { it > 0 } ?: (total / 2)
        return n.coerceIn(2, 8)
    }

    /**
     * Ejecuta [bloque] en el hilo actual preparado para cálculo pesado (bloque 4 de rendimiento) y le pasa cuántos hilos
     * usar. Android puede limitar los núcleos de un hilo (en el móvil de pruebas, sherpa-onnx avisó de «3 CPU» con 4
     * hilos pedidos): con más hilos que núcleos, las esperas entre hilos de ggml/ONNX Runtime se disparan. Aquí:
     * 1. Se pide la afinidad a todos los núcleos (el sistema la recorta a los que permite) y prioridad normal.
     * 2. [soloGrandes]: si se permiten al menos 2 núcleos grandes, se fija la afinidad a ellos (los hilos de un mismo
     *    cálculo esperan al más lento; mezclar núcleos lentos frena a todos). Si no, los permitidos.
     * 3. Hilos = los pedidos, sin pasar de los núcleos elegidos.
     * Los hilos que cree el bloque (whisper.cpp, ONNX Runtime, ejecutores) heredan la afinidad. Al terminar se
     * restauran la afinidad y la prioridad del hilo (puede ser de un grupo compartido de corrutinas).
     */
    fun <T> enNucleosRapidos(pedidos: Int, etiqueta: String, soloGrandes: Boolean = true, bloque: (hilos: Int) -> T): T {
        val antes = runCatching { NucleosCpu.afinidad() }.getOrNull()
        val tid = android.os.Process.myTid()
        val prioridad = runCatching { android.os.Process.getThreadPriority(tid) }.getOrDefault(0)
        var cambiada = false
        try {
            if (prioridad > android.os.Process.THREAD_PRIORITY_DEFAULT) {
                cambiada = runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_DEFAULT) }.isSuccess
            }
            runCatching { NucleosCpu.fijarAfinidad(todos()) }
            val permitidos = runCatching { NucleosCpu.afinidad().toList() }.getOrNull().orEmpty()
            val grandes = indicesGrandes().filter { it in permitidos }
            val usar = if (soloGrandes && grandes.size >= 2) grandes else permitidos
            if (usar.isNotEmpty() && usar != permitidos) runCatching { NucleosCpu.fijarAfinidad(usar.toIntArray()) }
            val hilos = if (usar.isEmpty()) pedidos.coerceAtLeast(1) else pedidos.coerceIn(1, usar.size)
            runCatching {
                android.util.Log.i(
                    "VozClaraCpu",
                    "$etiqueta: antes ${antes?.toList()} · permitidos $permitidos · usa $usar · hilos $hilos (pedidos $pedidos) · prioridad $prioridad",
                )
            }
            return bloque(hilos)
        } finally {
            // Se vuelve a «todos» (no a la máscara de antes, que pudo estar recortada por el sistema en segundo plano y,
            // en núcleos Linux ≥ 6.2, se conservaría al volver a primer plano). El sistema recorta lo que no permita.
            if (antes != null) runCatching { NucleosCpu.fijarAfinidad(todos()) }
            if (cambiada) runCatching { android.os.Process.setThreadPriority(prioridad) }
        }
    }
}
