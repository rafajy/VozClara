package com.vozclara.app.tratamiento

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import com.vozclara.nativo.Dsp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.inject.Inject
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Audio de la ventana de pre-escucha: antes (A) y después (B), intercalados, a la misma frecuencia y longitud. */
class AudioVentana(val frecuencia: Int, val canales: Int, val antes: FloatArray, val despues: FloatArray) {
    val tramas: Int get() = antes.size / canales
    val duracionMs: Long get() = tramas * 1000L / frecuencia
}

/** Espectrograma en [columnas] × [filas] valores 0–1 (fila 0 = graves), por columnas. */
class Espectrograma(val columnas: Int, val filas: Int, val valores: FloatArray)

/**
 * Pre-escucha (E §4 › Pre-escucha): calcula la ventana (≤ 30 s) antes y después de la cadena en memoria y la
 * reproduce con un AudioTrack propio, de modo que A/B cambia de fuente en la misma muestra, sin cortes.
 * Las herramientas que miden el audio (normalizar, perfil de ruido) miden solo la ventana.
 */
class PreEscucha @Inject constructor(private val motor: MotorTratamiento) {
    private val _sonando = MutableStateFlow(false)
    val sonando: StateFlow<Boolean> = _sonando.asStateFlow()
    /** Posición en la ventana (ms). */
    private val _posicionMs = MutableStateFlow(0L)
    val posicionMs: StateFlow<Long> = _posicionMs.asStateFlow()

    @Volatile private var audio: AudioVentana? = null
    @Volatile var usarDespues: Boolean = true
    @Volatile private var trama = 0
    @Volatile private var hilo: Thread? = null
    @Volatile private var seguir = false

    /** Decodifica la ventana de [fuente] y le aplica [pasos] (sin los de [bypass]). Bloquea: llamar fuera del hilo principal. */
    fun calcular(fuente: File, desdeMs: Long, hastaMs: Long, pasos: List<PasoDsp>, bypass: Set<Int>, cancelado: () -> Boolean): AudioVentana {
        val dir = File(motor.cache, "pre_${System.nanoTime()}").apply { mkdirs() }
        try {
            var pcm = motor.decodificar(fuente, File(dir, "a.f32"), desdeMs, hastaMs, {}, cancelado)
            val antes = leer(pcm.archivo)
            var otro = File(dir, "b.f32")
            var alguno = false
            pasos.forEachIndexed { i, paso ->
                if (i in bypass) return@forEachIndexed
                val r = motor.aplicarPaso(pcm, otro, paso, -1L, -1L, 0L) { !cancelado() }
                if (r[0] == Dsp.CANCELADO) throw CancellationException()
                if (r[0] < 0) throw ErrorTratamiento("DSP ${paso.tipo}: ${r[0]}")
                val sig = PcmCrudo(otro, pcm.frecuencia, pcm.canales)
                otro = pcm.archivo
                pcm = sig
                alguno = true
            }
            val despues = if (alguno) leer(pcm.archivo) else antes.copyOf()
            // Misma longitud (las herramientas que cambian la duración no se pre-escuchan).
            return AudioVentana(pcm.frecuencia, pcm.canales, antes, despues.copyOf(antes.size))
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun leer(f: File): FloatArray {
        val bytes = FileInputStream(f).use { it.readBytes() }
        val r = FloatArray(bytes.size / 4)
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(r)
        return r
    }

    /** Cambia el audio de la ventana sin parar (bypass, ajustes): sigue sonando en la misma posición si cabe. */
    fun cargar(a: AudioVentana, desdeInicio: Boolean) {
        audio = a
        if (desdeInicio || trama >= a.tramas) trama = 0
        _posicionMs.value = trama * 1000L / a.frecuencia
    }

    fun reproducir() {
        val a = audio ?: return
        if (hilo != null) return
        if (trama >= a.tramas - 1) trama = 0
        seguir = true
        _sonando.value = true
        hilo = Thread({ bucle() }, "VozClaraPreEscucha").apply { start() }
    }

    fun pausar() {
        seguir = false
        hilo?.join(500)
        hilo = null
        _sonando.value = false
    }

    fun irA(ms: Long) {
        val a = audio ?: return
        trama = (ms * a.frecuencia / 1000).toInt().coerceIn(0, a.tramas)
        _posicionMs.value = ms.coerceIn(0, a.duracionMs)
    }

    fun cerrar() { pausar(); audio = null; trama = 0; _posicionMs.value = 0 }

    private fun bucle() {
        val a0 = audio ?: return
        val mascara = if (a0.canales >= 2) AudioFormat.CHANNEL_OUT_STEREO else AudioFormat.CHANNEL_OUT_MONO
        val canalesSalida = min(a0.canales, 2)
        val min = AudioTrack.getMinBufferSize(a0.frecuencia, mascara, AudioFormat.ENCODING_PCM_FLOAT).coerceAtLeast(4096)
        val pista = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(a0.frecuencia).setChannelMask(mascara).setEncoding(AudioFormat.ENCODING_PCM_FLOAT).build())
                .setBufferSizeInBytes(min * 2).setTransferMode(AudioTrack.MODE_STREAM).build()
        }.getOrNull()
        if (pista == null) { _sonando.value = false; hilo = null; return }
        val bloque = 1024
        val buf = FloatArray(bloque * canalesSalida)
        try {
            pista.play()
            while (seguir) {
                val a = audio ?: break
                if (a.frecuencia != a0.frecuencia || a.canales != a0.canales) break
                val fuente = if (usarDespues) a.despues else a.antes
                val n = min(bloque, a.tramas - trama)
                if (n <= 0) break
                for (i in 0 until n) for (c in 0 until canalesSalida) buf[i * canalesSalida + c] = fuente[(trama + i) * a.canales + c]
                val escritas = pista.write(buf, 0, n * canalesSalida, AudioTrack.WRITE_BLOCKING)
                if (escritas <= 0) break
                trama += escritas / canalesSalida
                // Posición que suena (descontando lo que hay en el búfer de la pista).
                val enBufer = (min * 2 / 4 / canalesSalida)
                _posicionMs.value = max(0, trama - enBufer) * 1000L / a.frecuencia
            }
            if (seguir) pista.stop() else { pista.pause(); pista.flush() }
        } catch (_: Throwable) {
        } finally {
            pista.release()
            if (seguir) { trama = audio?.tramas ?: 0; _posicionMs.value = audio?.duracionMs ?: 0 }
            seguir = false
            hilo = null
            _sonando.value = false
        }
    }

    companion object {
        const val VENTANA_MS = 30_000L

        /**
         * Ventana de pre-escucha dentro del ámbito [ini, fin): el ámbito entero si dura ≤ 30 s; si no, 30 s desde el
         * cabezal si está dentro, o desde el inicio del ámbito (o desde el final menos 30 s si no caben).
         */
        fun ventana(ini: Long, fin: Long, cabezal: Long): Pair<Long, Long> {
            if (fin - ini <= VENTANA_MS) return ini to fin
            val desde = if (cabezal in ini until fin) cabezal else ini
            val d = min(desde, fin - VENTANA_MS)
            return d to d + VENTANA_MS
        }

        /** Mueve la ventana a [desde] sin salir del ámbito. */
        fun mover(ini: Long, fin: Long, largo: Long, desde: Long): Pair<Long, Long> {
            val d = desde.coerceIn(ini, max(ini, fin - largo))
            return d to min(fin, d + largo)
        }

        /** Espectrograma (Hann de 1024, magnitud en dB de −90 a −10, bandas logarítmicas de 60 Hz al Nyquist). */
        fun espectrograma(x: FloatArray, canales: Int, fs: Int, columnas: Int = 240, filas: Int = 64): Espectrograma {
            val n = 1024
            val tramas = x.size / canales
            val cols = min(columnas, max(1, tramas / 256))
            val out = FloatArray(cols * filas)
            val ventana = FloatArray(n) { (0.5 - 0.5 * cos(2 * PI * it / (n - 1))).toFloat() }
            val re = DoubleArray(n); val im = DoubleArray(n)
            val fMin = 60.0; val fMax = fs / 2.0
            // Bin de inicio de cada fila (escala logarítmica).
            val limites = IntArray(filas + 1) { r -> (fMin * Math.pow(fMax / fMin, r.toDouble() / filas) / fs * n).toInt().coerceIn(1, n / 2) }
            for (c in 0 until cols) {
                val centro = ((c + 0.5) / cols * tramas).toInt()
                for (i in 0 until n) {
                    val t = centro - n / 2 + i
                    var v = 0.0
                    if (t in 0 until tramas) { for (k in 0 until canales) v += x[t * canales + k]; v /= canales }
                    re[i] = v * ventana[i]; im[i] = 0.0
                }
                fft(re, im)
                for (r in 0 until filas) {
                    val a = limites[r]; val b = max(a + 1, limites[r + 1])
                    var e = 0.0
                    for (k in a until min(b, n / 2)) e = max(e, re[k] * re[k] + im[k] * im[k])
                    val db = 10 * log10(e / (n * n / 16.0) + 1e-12)
                    out[c * filas + r] = ((db + 90) / 80).toFloat().coerceIn(0f, 1f)
                }
            }
            return Espectrograma(cols, filas, out)
        }

        /** FFT radix-2 en el sitio. */
        private fun fft(re: DoubleArray, im: DoubleArray) {
            val n = re.size
            var j = 0
            for (i in 1 until n) {
                var bit = n shr 1
                while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
                j = j xor bit
                if (i < j) { var t = re[i]; re[i] = re[j]; re[j] = t; t = im[i]; im[i] = im[j]; im[j] = t }
            }
            var len = 2
            while (len <= n) {
                val ang = -2 * PI / len
                val wr = cos(ang); val wi = sin(ang)
                for (i in 0 until n step len) {
                    var cr = 1.0; var ci = 0.0
                    for (k in 0 until len / 2) {
                        val ar = re[i + k + len / 2] * cr - im[i + k + len / 2] * ci
                        val ai = re[i + k + len / 2] * ci + im[i + k + len / 2] * cr
                        re[i + k + len / 2] = re[i + k] - ar; im[i + k + len / 2] = im[i + k] - ai
                        re[i + k] += ar; im[i + k] += ai
                        val t = cr * wr - ci * wi; ci = cr * wi + ci * wr; cr = t
                    }
                }
                len = len shl 1
            }
        }
    }
}
