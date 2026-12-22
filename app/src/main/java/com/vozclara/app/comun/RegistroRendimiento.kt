package com.vozclara.app.comun

import android.content.Context
import android.os.PowerManager
import com.vozclara.app.motores.asr.Cpu
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * Registro de rendimiento (corrección 8): una línea por etapa pesada (transcribir, mejora por IA…) con lo que hace
 * falta para saber **por qué** un trabajo real va más lento que «Rendimiento de voz › Medir ahora»:
 * - velocidad (× tiempo real) y núcleos ocupados de media por la app (tiempo de CPU del proceso / tiempo transcurrido).
 *   Si los núcleos ocupados son muchos menos que los hilos, la app estuvo esperando o congelada por el sistema; si son
 *   los esperados y aun así va lenta, los núcleos iban a poca frecuencia (pantalla apagada, calor).
 * - fracción del tiempo con la pantalla apagada, núcleos permitidos (mín./máx.), frecuencia media de los núcleos
 *   rápidos y estado térmico máximo, muestreados cada [PASO_S] s.
 * Se ve y se exporta junto al registro de errores (Ajustes › Diagnóstico). Solo en el móvil; sin contenido del audio.
 */
object RegistroRendimiento {
    private const val NOMBRE = "registro_rendimiento.log"
    private const val MAX_BYTES = 128 * 1024
    private const val PASO_S = 5L
    private val muestreador = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "VozClaraMuestreo").apply { isDaemon = true } }

    fun archivo(contexto: Context): File = File(contexto.filesDir, NOMBRE)

    fun leer(contexto: Context): String = runCatching { archivo(contexto).takeIf { it.exists() }?.readText() }.getOrNull().orEmpty()

    fun borrar(contexto: Context) { archivo(contexto).delete() }

    /** Empieza a medir una etapa; llamar a [Medida.terminar] al acabar (también si falla o se cancela). */
    fun empezar(contexto: Context, etapa: String): Medida = Medida(contexto.applicationContext, etapa)

    class Medida internal constructor(private val contexto: Context, private val etapa: String) {
        private val t0 = System.nanoTime()
        private val cpu0 = Cpu.tiempoCpuProcesoMs()
        private val pm = contexto.getSystemService(PowerManager::class.java)
        private val grandes = Cpu.indicesGrandes()
        @Volatile private var muestras = 0
        @Volatile private var apagada = 0
        @Volatile private var minPermitidos = Int.MAX_VALUE
        @Volatile private var maxPermitidos = 0
        @Volatile private var sumaFrec = 0L
        @Volatile private var termico = 0
        private val tarea: ScheduledFuture<*>? = runCatching {
            muestreador.scheduleWithFixedDelay({ muestrear() }, 0, PASO_S, TimeUnit.SECONDS)
        }.getOrNull()
        @Volatile private var hecho = false

        /** Fracción del tiempo medido hasta ahora con la pantalla apagada (0–1). */
        val fraccionApagada: Float get() = if (muestras == 0) 0f else apagada.toFloat() / muestras

        private fun muestrear() = synchronized(this) {
            runCatching {
                muestras++
                if (pm?.isInteractive == false) apagada++
                val p = Cpu.permitidosAhora().size
                if (p > 0) { minPermitidos = minOf(minPermitidos, p); maxPermitidos = maxOf(maxPermitidos, p) }
                val f = Cpu.frecuenciasActualesMhz()
                val rapidos = grandes.mapNotNull { f.getOrNull(it) }.filter { it > 0 }
                if (rapidos.isNotEmpty()) sumaFrec += rapidos.average().toLong()
                termico = maxOf(termico, pm?.currentThermalStatus ?: 0)
            }
        }

        /**
         * Cierra la medida y escribe la línea. [audioMs]: audio procesado (0 si no aplica); [hilos]: hilos de cálculo;
         * [nota]: detalle libre (modelo, cancelado…). Devuelve la velocidad (× tiempo real) o 0.
         */
        fun terminar(audioMs: Long, hilos: Int, nota: String = ""): Float = synchronized(this) {
            if (hecho) return 0f
            hecho = true
            tarea?.cancel(false)
            muestrear()
            val segundos = (System.nanoTime() - t0) / 1e9
            val cpu1 = Cpu.tiempoCpuProcesoMs()
            val ocupados = if (cpu0 >= 0 && cpu1 >= 0 && segundos > 0) (cpu1 - cpu0) / 1000.0 / segundos else -1.0
            val velocidad = if (audioMs > 0 && segundos > 0) (audioMs / 1000.0 / segundos).toFloat() else 0f
            val fecha = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).format(Date())
            val linea = buildString {
                append('[').append(fecha).append("] ").append(etapa)
                if (nota.isNotBlank()) append(" (").append(nota).append(')')
                append(": ")
                if (audioMs > 0) append("%.0f s de audio en %.1f s → %.1f× · ".format(Locale.ROOT, audioMs / 1000.0, segundos, velocidad))
                else append("%.1f s · ".format(Locale.ROOT, segundos))
                if (hilos > 0) append("hilos $hilos · ")
                append("núcleos ocupados ")
                append(if (ocupados >= 0) "%.1f".format(Locale.ROOT, ocupados) else "?")
                append(" · pantalla apagada ").append((fraccionApagada * 100).toInt()).append(" %")
                if (maxPermitidos > 0) append(" · núcleos permitidos ").append(if (minPermitidos == maxPermitidos) "$maxPermitidos" else "$minPermitidos–$maxPermitidos")
                if (muestras > 0 && sumaFrec > 0) append(" · rápidos a ").append(sumaFrec / muestras).append(" MHz")
                append(" · térmico ").append(termico)
                // Corrección 11: temperaturas al terminar.
                append(Temperaturas.leer(contexto).texto())
                append('\n')
            }
            android.util.Log.i("VozClaraRend", linea.trim())
            escribir(linea)
            return velocidad
        }

        private fun escribir(linea: String) = escribirLinea(contexto, linea)
    }

    /** Añade una línea al registro (también el laboratorio de modelos), recortándolo si crece demasiado. */
    fun escribirLinea(contexto: Context, linea: String) = synchronized(RegistroRendimiento) {
        runCatching {
            val f = archivo(contexto)
            f.appendText(if (linea.endsWith('\n')) linea else "$linea\n")
            if (f.length() > MAX_BYTES) f.writeText(f.readText().takeLast(MAX_BYTES / 2).substringAfter('\n'))
        }
    }
}
