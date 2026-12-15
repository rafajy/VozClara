package com.vozclara.app.captura.grabacion

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.net.Uri
import android.os.SystemClock
import com.vozclara.app.captura.ConfigGrabacion
import com.vozclara.app.motores.audio.DecodificadorAudio
import com.vozclara.app.motores.audio.FuenteMedia
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit

/** Origen de las muestras de una grabación (float intercalado). */
interface FuenteCaptura {
    val frecuencia: Int
    val canales: Int
    fun iniciar()
    /** Devuelve el nº de valores leídos en [destino]; −1 = no hay más (fin de la simulación). */
    fun leer(destino: FloatArray): Int
    fun pausar()
    fun reanudar()
    fun liberar()
}

class MicroNoDisponible : Exception()

/** Micrófono con AudioRecord en PCM float, fuente de Android, micro externo y efectos AGC/supresión de ruido. */
class FuenteMicrofono(contexto: Context, config: ConfigGrabacion) : FuenteCaptura {
    override val frecuencia = config.frecuencia
    override val canales = config.canales
    private val grabador: AudioRecord
    private var agc: AutomaticGainControl? = null
    private var ns: NoiseSuppressor? = null
    /** true si se pidió micro externo y no había ninguno conectado. */
    var sinMicroExterno = false
        private set

    init {
        val mascara = if (canales == 2) AudioFormat.CHANNEL_IN_STEREO else AudioFormat.CHANNEL_IN_MONO
        val minimo = AudioRecord.getMinBufferSize(frecuencia, mascara, AudioFormat.ENCODING_PCM_FLOAT)
        if (minimo <= 0) throw MicroNoDisponible()
        @SuppressLint("MissingPermission") // El permiso se pide en la pantalla Grabar antes de iniciar el servicio.
        val g = AudioRecord(config.fuente.valorAndroid, frecuencia, mascara, AudioFormat.ENCODING_PCM_FLOAT, maxOf(minimo * 4, frecuencia * canales * 4 / 5))
        if (g.state != AudioRecord.STATE_INITIALIZED) { g.release(); throw MicroNoDisponible() }
        grabador = g
        if (config.microExterno) {
            val am = contexto.getSystemService(AudioManager::class.java)
            val externo = am.getDevices(AudioManager.GET_DEVICES_INPUTS).firstOrNull {
                it.type in setOf(AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET)
            }
            if (externo != null) g.preferredDevice = externo else sinMicroExterno = true
        }
        config.agc?.let { activo -> if (AutomaticGainControl.isAvailable()) agc = AutomaticGainControl.create(g.audioSessionId)?.apply { enabled = activo } }
        config.supresionRuido?.let { activo -> if (NoiseSuppressor.isAvailable()) ns = NoiseSuppressor.create(g.audioSessionId)?.apply { enabled = activo } }
    }

    override fun iniciar() = grabador.startRecording()
    override fun leer(destino: FloatArray): Int {
        val n = grabador.read(destino, 0, destino.size, AudioRecord.READ_BLOCKING)
        // Códigos de error (ERROR_DEAD_OBJECT, ERROR_INVALID_OPERATION…): se para y se guarda lo grabado.
        if (n < 0) throw MicroNoDisponible()
        return n
    }
    override fun pausar() = grabador.stop()
    override fun reanudar() = grabador.startRecording()
    override fun liberar() {
        runCatching { grabador.stop() }
        agc?.release(); ns?.release(); grabador.release()
    }
}

/**
 * Solo depuración (Laboratorio › «Simular grabación desde archivo»): decodifica un archivo y lo entrega
 * a velocidad real, como si sonara por el micrófono. Permite probar la grabación sin nadie hablando.
 */
class FuenteSimulada(contexto: Context, uri: Uri) : FuenteCaptura {
    private val pistas = DecodificadorAudio.abrir(contexto, FuenteMedia.Contenido(uri))
    override val frecuencia: Int = pistas.formatoAudio.getInteger(android.media.MediaFormat.KEY_SAMPLE_RATE)
    override val canales: Int = pistas.formatoAudio.getInteger(android.media.MediaFormat.KEY_CHANNEL_COUNT).coerceIn(1, 2)
    private val cola = ArrayBlockingQueue<FloatArray>(16)
    private val fin = FloatArray(0)
    @Volatile private var cerrada = false
    private var pendiente: FloatArray? = null
    private var posPendiente = 0
    private var referenciaNs = 0L
    private var tramasEntregadas = 0L
    private val productor = Thread({
        runCatching {
            DecodificadorAudio.decodificar(pistas) { m, n, _, c ->
                val bloque = if (c == canales) m.copyOf(n) else FloatArray(n / c * canales) { i -> m[(i / canales) * c + minOf(i % canales, c - 1)] }
                while (!cerrada && !cola.offer(bloque, 100, TimeUnit.MILLISECONDS)) { /* espera hueco */ }
                !cerrada
            }
        }
        // Fin (o error de decodificación): la grabación simulada se detiene sola.
        runCatching { while (!cerrada && !cola.offer(fin, 100, TimeUnit.MILLISECONDS)) { /* espera hueco */ } }
    }, "VozClara-simulacion")

    override fun iniciar() { referenciaNs = SystemClock.elapsedRealtimeNanos(); productor.start() }

    override fun leer(destino: FloatArray): Int {
        var p = pendiente
        if (p == null || posPendiente >= p.size) {
            p = cola.poll(1, TimeUnit.SECONDS) ?: return 0
            if (p === fin) return -1
            pendiente = p; posPendiente = 0
        }
        val n = minOf(destino.size - destino.size % canales, p.size - posPendiente)
        System.arraycopy(p, posPendiente, destino, 0, n)
        posPendiente += n
        tramasEntregadas += n / canales
        // Ritmo real: espera hasta el instante en que estas muestras «habrían sonado».
        val objetivo = referenciaNs + tramasEntregadas * 1_000_000_000L / frecuencia
        val espera = (objetivo - SystemClock.elapsedRealtimeNanos()) / 1_000_000
        if (espera > 0) Thread.sleep(espera)
        return n
    }

    override fun pausar() {}
    override fun reanudar() { referenciaNs = SystemClock.elapsedRealtimeNanos() - tramasEntregadas * 1_000_000_000L / frecuencia }
    override fun liberar() { cerrada = true; productor.interrupt() }
}
