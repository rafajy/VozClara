package com.vozclara.app.motores.audio

import android.content.Context
import com.vozclara.nativo.Remuestreador
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

/**
 * Prepara el audio para ASR: decodifica (MediaCodec), mezcla a mono, remuestrea a 16 kHz con el
 * remuestreador sinc de `:nativo` y lo guarda como WAV PCM 16 bits (`pcm16k.wav`, caché borrable).
 */
object PreparadorAsr {
    const val FRECUENCIA = 16_000
    private const val CABECERA = 44

    /**
     * Crea (o reutiliza si es más reciente que el original) el WAV de 16 kHz. [progreso] 0–1. Devuelve su duración en ms.
     * [hastaMs]: solo los primeros ms (muestra para «Medir ahora»; entonces no se reutiliza un WAV anterior).
     */
    fun preparar(
        contexto: Context, original: File, destino: File, progreso: (Float) -> Unit, cancelado: () -> Boolean, hastaMs: Long = 0L,
    ): Long {
        // Auditoría c31: una transcripción y un laboratorio sobre el mismo audio escribían a la vez el mismo «.tmp».
        // Con el cerrojo, el segundo espera y reutiliza el WAV que deja el primero; mientras espera, «Parar» o
        // «Cancelar» responden (se mira [cancelado] cada 200 ms).
        val cerrojo = cerrojos.computeIfAbsent(destino.absolutePath) { java.util.concurrent.locks.ReentrantLock() }
        while (!cerrojo.tryLock(200, java.util.concurrent.TimeUnit.MILLISECONDS)) {
            if (cancelado()) throw InterruptedException("preparación cancelada mientras esperaba")
        }
        try {
            return prepararSinCerrojo(contexto, original, destino, progreso, cancelado, hastaMs)
        } finally {
            cerrojo.unlock()
        }
    }

    /** Un cerrojo por WAV de destino (uno por audio: pocos, no hace falta vaciarlo). */
    private val cerrojos = java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.locks.ReentrantLock>()

    private fun prepararSinCerrojo(
        contexto: Context, original: File, destino: File, progreso: (Float) -> Unit, cancelado: () -> Boolean, hastaMs: Long,
    ): Long {
        if (hastaMs <= 0 && destino.isFile && destino.lastModified() >= original.lastModified() && destino.length() > CABECERA) {
            return duracionMs(destino)
        }
        val temporal = File(destino.parentFile, destino.name + ".tmp")
        val pistas = DecodificadorAudio.abrir(contexto, FuenteMedia.Archivo(original))
        val durTotalUs = runCatching { pistas.formatoAudio.getLong(android.media.MediaFormat.KEY_DURATION) }.getOrDefault(0L)
        var remuestreador: Remuestreador? = null
        var frecuenciaEntrada = 0
        var escritas = 0L
        var leidasEntrada = 0L
        var mono = FloatArray(0)
        var cancelada = false
        val limite = if (hastaMs > 0) hastaMs * FRECUENCIA / 1000 else Long.MAX_VALUE
        // Bloque 5: escritura con búfer (antes, una escritura al disco por cada trama del códec).
        java.io.BufferedOutputStream(java.io.FileOutputStream(temporal), 1 shl 18).use { out ->
            out.write(ByteArray(CABECERA))
            var bytes = ByteArray(0)
            fun escribir(m: FloatArray) {
                val n = minOf(m.size.toLong(), limite - escritas).toInt()
                if (n <= 0) return
                if (bytes.size < n * 2) bytes = ByteArray(n * 2)
                for (i in 0 until n) {
                    val v = (m[i].coerceIn(-1f, 1f) * 32767f).roundToInt()
                    bytes[2 * i] = v.toByte(); bytes[2 * i + 1] = (v shr 8).toByte()
                }
                out.write(bytes, 0, n * 2)
                escritas += n
            }
            try {
                DecodificadorAudio.decodificar(pistas, hastaUs = if (hastaMs > 0) hastaMs * 1000 else Long.MAX_VALUE) { bloque, n, frec, canales ->
                    if (cancelado()) { cancelada = true; return@decodificar false }
                    if (remuestreador == null || frec != frecuenciaEntrada) {
                        remuestreador?.let { escribir(it.terminar()); it.close() }
                        frecuenciaEntrada = frec
                        remuestreador = if (frec == FRECUENCIA) null else Remuestreador(frec, FRECUENCIA)
                    }
                    val muestras = n / canales
                    if (mono.size < muestras) mono = FloatArray(muestras)
                    for (i in 0 until muestras) {
                        var s = 0f
                        for (c in 0 until canales) s += bloque[i * canales + c]
                        mono[i] = s / canales
                    }
                    leidasEntrada += muestras
                    val r = remuestreador
                    escribir(if (r == null) mono.copyOf(muestras) else r.procesar(mono, muestras))
                    if (durTotalUs > 0 && frec > 0) progreso((leidasEntrada * 1_000_000.0 / frec / durTotalUs).toFloat().coerceIn(0f, 1f))
                    escritas < limite
                }
                remuestreador?.let { escribir(it.terminar()) }
            } finally {
                remuestreador?.close()
            }
        }
        RandomAccessFile(temporal, "rw").use { raf -> raf.seek(0); raf.write(EscritorWav.cabeceraWav(FRECUENCIA, 1, 16, escritas * 2)) }
        if (cancelada) { temporal.delete(); throw InterruptedException("cancelado") }
        destino.delete()
        temporal.renameTo(destino)
        return escritas * 1000 / FRECUENCIA
    }

    fun duracionMs(wav: File): Long = (wav.length() - CABECERA).coerceAtLeast(0) / 2 * 1000 / FRECUENCIA

    /** Lee [desdeMs, hastaMs) del WAV de 16 kHz como flotantes en [-1, 1]. */
    fun leer(wav: File, desdeMs: Long, hastaMs: Long): FloatArray {
        val desde = desdeMs * FRECUENCIA / 1000
        val hasta = minOf(hastaMs * FRECUENCIA / 1000, (wav.length() - CABECERA) / 2)
        val n = (hasta - desde).coerceAtLeast(0).toInt()
        val bytes = ByteArray(n * 2)
        RandomAccessFile(wav, "r").use { it.seek(CABECERA + desde * 2); it.readFully(bytes) }
        val sb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        return FloatArray(n) { sb.get(it) / 32768f }
    }
}
