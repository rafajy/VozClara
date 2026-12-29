package android.media

import com.vozclara.escritorio.audio.Ffmpeg
import java.io.File
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.SourceDataLine

/**
 * Sustituto de escritorio de MediaPlayer (lo usa el laboratorio para escuchar el trozo evaluado): ffmpeg decodifica y
 * Java Sound reproduce, en un hilo propio. No toca el reproductor global de la app.
 */
class MediaPlayer {
    fun interface OnCompletionListener { fun onCompletion(mp: MediaPlayer) }

    private var archivo: File? = null
    private var alTerminar: OnCompletionListener? = null
    private var hilo: Thread? = null
    @Volatile private var sesion = 0
    @Volatile private var posicion = 0L
    @Volatile var isPlaying: Boolean = false
        private set
    var duration: Int = 0
        private set
    val currentPosition: Int get() = posicion.toInt()

    fun setAudioAttributes(a: AudioAttributes) {}
    fun setDataSource(ruta: String) { archivo = File(ruta) }
    fun prepare() {
        val f = archivo ?: throw IllegalStateException("Sin archivo")
        duration = Ffmpeg.probar(f).duracionMs.toInt()
    }
    fun setOnCompletionListener(l: OnCompletionListener) { alTerminar = l }

    @Synchronized fun start() {
        if (isPlaying) return
        val f = archivo ?: return
        isPlaying = true
        val mia = ++sesion
        val desde = posicion
        hilo = Thread({ bucle(f, desde, mia) }, "VozClara-lab-sonido").apply { isDaemon = true; start() }
    }

    @Synchronized fun pause() { isPlaying = false; sesion++ }

    @Synchronized fun seekTo(ms: Int) {
        posicion = ms.toLong().coerceIn(0, duration.toLong())
        if (isPlaying) { sesion++; isPlaying = false; start() }
    }

    fun stop() = pause()
    fun release() { pause(); archivo = null }

    private fun bucle(f: File, desdeMs: Long, mia: Int) {
        val fr = 48_000; val canales = 2
        var linea: SourceDataLine? = null
        val proceso = runCatching { Ffmpeg.proceso(f, fr, canales, desdeMs, null, null) }.getOrNull() ?: run { isPlaying = false; return }
        var terminado = false
        try {
            val formato = javax.sound.sampled.AudioFormat(fr.toFloat(), 16, canales, true, false)
            linea = AudioSystem.getSourceDataLine(formato).apply { open(formato, fr * canales * 2 / 5); start() }
            val entrada = proceso.inputStream
            val buf = ByteArray(4096 * 4 * canales)
            val salida = ByteArray(4096 * 2 * canales)
            var tramas = 0L
            while (mia == sesion) {
                var n = 0
                while (n < buf.size) { val r = entrada.read(buf, n, buf.size - n); if (r < 0) break; n += r }
                val m = n / 4
                if (m == 0) { terminado = true; break }
                for (i in 0 until m) {
                    val b = (buf[4 * i].toInt() and 0xff) or ((buf[4 * i + 1].toInt() and 0xff) shl 8) or
                        ((buf[4 * i + 2].toInt() and 0xff) shl 16) or (buf[4 * i + 3].toInt() shl 24)
                    val s = (java.lang.Float.intBitsToFloat(b).coerceIn(-1f, 1f) * 32767f).toInt()
                    salida[2 * i] = s.toByte(); salida[2 * i + 1] = (s shr 8).toByte()
                }
                linea.write(salida, 0, m * 2)
                tramas += m / canales
                posicion = desdeMs + tramas * 1000 / fr
            }
            if (terminado && mia == sesion) linea.drain()
        } catch (_: Throwable) {
        } finally {
            runCatching { linea?.close() }
            proceso.destroy()
            if (mia == sesion) {
                isPlaying = false
                if (terminado) { posicion = 0; alTerminar?.onCompletion(this) }
            }
        }
    }
}
