package com.vozclara.escritorio.reproductor

import com.vozclara.escritorio.audio.Ffmpeg
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.io.InputStream
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.SourceDataLine

data class EstadoReproductor(
    val visible: Boolean = false,
    val audioId: Long? = null,
    val nombre: String = "",
    val tratado: Boolean = false,
    /** Archivo que suena (para parar si se borra la versión tratada). */
    val ruta: String = "",
    val posicionMs: Long = 0,
    val duracionMs: Long = 0,
    val reproduciendo: Boolean = false,
    val velocidad: Float = 1f,
    val error: Boolean = false,
)

/**
 * Reproductor del PC (en Android, Media3/ExoPlayer): ffmpeg decodifica desde la posición pedida (con atempo para la
 * velocidad, sin cambiar el tono) y Java Sound lo envía a PipeWire. Buscar o cambiar la velocidad reinicia ffmpeg.
 */
class ReproductorEscritorio {
    private val _estado = MutableStateFlow(EstadoReproductor())
    val estado: StateFlow<EstadoReproductor> = _estado

    private var archivo: File? = null
    private var hilo: Thread? = null
    @Volatile private var sesion = 0
    @Volatile private var pausado = false
    @Volatile private var velocidadHilo = 1f
    private var linea: SourceDataLine? = null
    private val cerrojo = Any()

    companion object {
        const val FR = 48_000
        const val CANALES = 2
        val VELOCIDADES = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)
    }

    fun reproducir(audioId: Long, nombre: String, archivo: File, duracionMs: Long, tratado: Boolean = false, desdeMs: Long = 0) {
        this.archivo = archivo
        _estado.update {
            EstadoReproductor(visible = true, audioId = audioId, nombre = nombre, tratado = tratado, ruta = archivo.path, posicionMs = desdeMs,
                duracionMs = duracionMs, reproduciendo = true, velocidad = it.velocidad)
        }
        arrancar(desdeMs)
    }

    fun pausar() { synchronized(cerrojo) { pausado = true; linea?.stop() }; _estado.update { it.copy(reproduciendo = false) } }

    fun continuar() {
        val e = _estado.value
        if (!e.visible) return
        // Sin hilo, o con la velocidad cambiada en pausa: se vuelve a lanzar ffmpeg desde la posición actual.
        if (hilo?.isAlive != true || velocidadHilo != e.velocidad) { arrancar(e.posicionMs); _estado.update { it.copy(reproduciendo = true) }; return }
        synchronized(cerrojo) { pausado = false; linea?.start() }
        _estado.update { it.copy(reproduciendo = true) }
    }

    fun alternar() = if (_estado.value.reproduciendo) pausar() else continuar()

    fun buscar(ms: Long) {
        val e = _estado.value
        if (!e.visible) return
        val destino = ms.coerceIn(0, maxOf(0, e.duracionMs - 50))
        _estado.update { it.copy(posicionMs = destino) }
        if (e.reproduciendo) arrancar(destino) else detenerHilo()
    }

    fun saltar(deltaMs: Long) = buscar(_estado.value.posicionMs + deltaMs)

    fun cambiarVelocidad(v: Float) {
        _estado.update { it.copy(velocidad = v) }
        if (_estado.value.reproduciendo) arrancar(_estado.value.posicionMs)
    }

    /** Para y cierra el mini-reproductor. */
    fun parar() {
        detenerHilo()
        _estado.update { it.copy(visible = false, reproduciendo = false) }
    }

    private fun detenerHilo() {
        sesion++
        synchronized(cerrojo) { linea?.let { runCatching { it.stop(); it.flush() } } }
        hilo?.interrupt()
        hilo = null
    }

    private fun arrancar(desdeMs: Long) {
        detenerHilo()
        val f = archivo ?: return
        pausado = false
        val miSesion = sesion
        val velocidad = _estado.value.velocidad
        velocidadHilo = velocidad
        hilo = Thread({ bucle(f, desdeMs, velocidad, miSesion) }, "VozClara-reproductor").apply { isDaemon = true; start() }
    }

    private fun bucle(f: File, desdeMs: Long, velocidad: Float, miSesion: Int) {
        val proceso = runCatching { Ffmpeg.proceso(f, FR, CANALES, desdeMs, null, velocidad) }.getOrElse {
            _estado.update { it.copy(error = true, reproduciendo = false) }; return
        }
        val formato = AudioFormat(FR.toFloat(), 16, CANALES, true, false)
        val l = runCatching { AudioSystem.getSourceDataLine(formato).apply { open(formato, FR * CANALES * 2 / 5) } }.getOrElse {
            proceso.destroy(); _estado.update { it.copy(error = true, reproduciendo = false) }; return
        }
        synchronized(cerrojo) { if (miSesion == sesion) linea = l else { runCatching { l.close() }; proceso.destroy(); return } }
        var escritosTotal = 0L
        try {
            l.start()
            val entrada: InputStream = proceso.inputStream
            val bytesF = ByteArray(4 * CANALES * 1024)
            val bytes16 = ByteArray(2 * CANALES * 1024)
            var pendiente = 0
            var ultimo = 0L
            while (miSesion == sesion) {
                val n = entrada.read(bytesF, pendiente, bytesF.size - pendiente)
                if (n < 0) break
                val total = pendiente + n
                val utiles = total - total % (4 * CANALES)
                var j = 0
                var i = 0
                while (i < utiles) {
                    val bits = (bytesF[i].toInt() and 0xFF) or ((bytesF[i + 1].toInt() and 0xFF) shl 8) or
                        ((bytesF[i + 2].toInt() and 0xFF) shl 16) or (bytesF[i + 3].toInt() shl 24)
                    val v = (Float.fromBits(bits).coerceIn(-1f, 1f) * 32767f).toInt()
                    bytes16[j++] = v.toByte(); bytes16[j++] = (v shr 8).toByte()
                    i += 4
                }
                pendiente = total - utiles
                if (pendiente > 0) System.arraycopy(bytesF, utiles, bytesF, 0, pendiente)
                var escritos = 0
                while (escritos < j && miSesion == sesion) {
                    if (pausado) { Thread.sleep(30); continue }
                    escritos += l.write(bytes16, escritos, j - escritos)
                }
                escritosTotal += escritos
                val ahora = System.nanoTime()
                if (ahora - ultimo > 100_000_000L && miSesion == sesion) {
                    ultimo = ahora
                    val ms = desdeMs + (l.longFramePosition * 1000.0 * velocidad / FR).toLong()
                    _estado.update { it.copy(posicionMs = ms.coerceAtMost(it.duracionMs)) }
                }
            }
            if (miSesion == sesion) {
                l.drain()
                // ffmpeg no pudo leer el archivo (falta o está dañado): se avisa en vez de cerrar sin más.
                val fallo = runCatching { proceso.waitFor(2, java.util.concurrent.TimeUnit.SECONDS) && proceso.exitValue() != 0 }.getOrDefault(false)
                val error = fallo && escritosTotal == 0L
                // Terminó: se cierra el mini-reproductor (como en Android).
                synchronized(cerrojo) {
                    if (miSesion == sesion) _estado.update { it.copy(visible = false, reproduciendo = false, posicionMs = 0, error = error) }
                }
            }
        } catch (_: InterruptedException) {
        } catch (e: Exception) {
            System.err.println("VozClara: error de reproducción: ${e.message}")
        } finally {
            proceso.destroy()
            synchronized(cerrojo) { runCatching { l.close() }; if (linea === l) linea = null }
        }
    }
}
