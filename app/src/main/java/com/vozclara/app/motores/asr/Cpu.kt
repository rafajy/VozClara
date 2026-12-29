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

    /**
     * Núcleos que el sistema deja usar a la app **ahora** (corrección 8). Se lee la afinidad del hilo principal
     * (`/proc/self/status`), que la app no cambia: refleja el cpuset en el que Android pone el proceso, que puede
     * cambiar a mitad de un trabajo (pantalla apagada, segundo plano). Vacío si no se puede leer.
     */
    fun permitidosAhora(): List<Int> = runCatching {
        File("/proc/self/status").useLines { l -> l.firstOrNull { it.startsWith("Cpus_allowed_list:") } }
            ?.substringAfter(':')?.trim()?.let(::parsearLista).orEmpty()
    }.getOrDefault(emptyList())

    internal fun parsearLista(s: String): List<Int> = s.split(',').filter { it.isNotBlank() }.flatMap { r ->
        val p = r.split('-').map { it.trim().toInt() }
        if (p.size == 2) (p[0]..p[1]).toList() else listOf(p[0])
    }

    /**
     * Hilos de cálculo para un trabajo que pide [pedidos] con los núcleos permitidos ahora (corrección 8): como mucho
     * los grandes permitidos (si hay al menos 2) y, si los permitidos no sobran, uno menos que ellos, para que el resto
     * de la app (lectura, VAD del tramo siguiente, base de datos) no quite el núcleo a un hilo de cálculo que los demás
     * esperan. Sin datos, [pedidos].
     */
    fun hilosRecomendados(pedidos: Int, permitidos: List<Int> = permitidosAhora()): Int =
        hilosPara(pedidos, permitidos, indicesGrandes())

    internal fun hilosPara(pedidos: Int, permitidos: List<Int>, grandesSoc: List<Int>): Int {
        val p = pedidos.coerceAtLeast(1)
        if (permitidos.isEmpty()) return p
        val grandes = grandesSoc.filter { it in permitidos }
        val usar = if (grandes.size >= 2) grandes.size else permitidos.size
        var h = minOf(p, usar)
        if (permitidos.size <= h) h = permitidos.size - 1
        return h.coerceAtLeast(1)
    }

    /** Tiempo de CPU (ms) consumido por todo el proceso, de `/proc/self/stat` (utime + stime); -1 si no se puede leer. */
    fun tiempoCpuProcesoMs(): Long = runCatching {
        val s = File("/proc/self/stat").readText()
        // El nombre (campo 2) va entre paréntesis y puede tener espacios: se cuenta desde el último ')'.
        val c = s.substring(s.lastIndexOf(')') + 2).split(' ')
        (c[11].toLong() + c[12].toLong()) * 1000L / TICKS_POR_SEGUNDO
    }.getOrDefault(-1L)

    private const val TICKS_POR_SEGUNDO = 100L

    /** Frecuencia actual (MHz) de cada núcleo, en orden; 0 si no se puede leer. */
    fun frecuenciasActualesMhz(): List<Int> = todos().map { i ->
        runCatching { File("/sys/devices/system/cpu/cpu$i/cpufreq/scaling_cur_freq").readText().trim().toLong() / 1000 }.getOrDefault(0L).toInt()
    }

    /** Núcleos físicos entre [indices] (los hilos hermanos de hiperhilo comparten thread_siblings_list). */
    private fun fisicos(indices: List<Int>): Int = indices.map { i ->
        runCatching { File("/sys/devices/system/cpu/cpu$i/topology/thread_siblings_list").readText().trim() }.getOrDefault("$i")
    }.distinct().size

    /** Núcleos «grandes» (2–8). */
    fun nucleosGrandes(): Int {
        val total = Runtime.getRuntime().availableProcessors()
        val grandes = indicesGrandes()
        // En el PC (hiperhilo) dos hilos lógicos comparten núcleo: se cuentan los físicos (medido: un 10 % más rápido).
        val n = (if (com.vozclara.app.comun.Plataforma.PC) fisicos(grandes) else grandes.size).takeIf { it > 0 } ?: (total / 2)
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
    fun <T> enNucleosRapidos(pedidos: Int, etiqueta: String, soloGrandes: Boolean = true, registrar: Boolean = true, bloque: (hilos: Int) -> T): T {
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
            // Corrección 8: si los núcleos permitidos no sobran (segundo plano), uno libre para el resto de la app.
            val hilos = if (usar.isEmpty()) pedidos.coerceAtLeast(1)
            else pedidos.coerceIn(1, usar.size).let { h -> if (permitidos.size in 1..h) (permitidos.size - 1).coerceAtLeast(1) else h }
            if (registrar) runCatching {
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
