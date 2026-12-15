package com.vozclara.app.motores.audio

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import com.vozclara.app.captura.FormatoGrabacion
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

/** Recibe muestras float intercaladas (−1…1) y las guarda en un archivo. */
interface EscritorAudio {
    fun escribir(intercalado: FloatArray, n: Int)
    fun cerrar()
}

/** Crea el escritor adecuado para el formato de grabación. */
fun crearEscritor(formato: FormatoGrabacion, destino: File, frecuencia: Int, canales: Int, bits: Int, bitrate: Int): EscritorAudio =
    when (formato) {
        FormatoGrabacion.WAV -> EscritorWav(destino, frecuencia, canales, bits)
        else -> EscritorCodificado(destino, formato, frecuencia, canales, bitrate)
    }

/** WAV PCM de 16 o 24 bits con escritura incremental; la cabecera se completa al cerrar. */
class EscritorWav(private val destino: File, private val frecuencia: Int, private val canales: Int, bits: Int) : EscritorAudio {
    private val bits = if (bits == 24) 24 else 16
    private val salida = BufferedOutputStream(FileOutputStream(destino), 1 shl 16)
    private var bytesDatos = 0L
    private var temporal = ByteArray(0)

    init { salida.write(cabeceraWav(frecuencia, canales, this.bits, 0)) }

    override fun escribir(intercalado: FloatArray, n: Int) {
        val bpm = bits / 8
        if (temporal.size < n * bpm) temporal = ByteArray(n * bpm)
        var o = 0
        for (i in 0 until n) {
            val x = intercalado[i].coerceIn(-1f, 1f)
            if (bits == 16) {
                val v = (x * 32767f).roundToInt()
                temporal[o++] = v.toByte(); temporal[o++] = (v shr 8).toByte()
            } else {
                val v = (x * 8_388_607f).roundToInt()
                temporal[o++] = v.toByte(); temporal[o++] = (v shr 8).toByte(); temporal[o++] = (v shr 16).toByte()
            }
        }
        salida.write(temporal, 0, o)
        bytesDatos += o
    }

    override fun cerrar() {
        salida.flush(); salida.close()
        RandomAccessFile(destino, "rw").use { it.seek(0); it.write(cabeceraWav(frecuencia, canales, bits, bytesDatos)) }
    }

    companion object {
        /** Cabecera RIFF/WAVE de 44 bytes (PCM). Los tamaños se limitan a 4 GiB. */
        fun cabeceraWav(frecuencia: Int, canales: Int, bits: Int, bytesDatos: Long): ByteArray {
            val datos = bytesDatos.coerceAtMost(0xFFFF_FFFFL - 36)
            val alineacion = canales * bits / 8
            return ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
                put("RIFF".toByteArray()); putInt((36 + datos).toInt()); put("WAVE".toByteArray())
                put("fmt ".toByteArray()); putInt(16); putShort(1); putShort(canales.toShort())
                putInt(frecuencia); putInt(frecuencia * alineacion); putShort(alineacion.toShort()); putShort(bits.toShort())
                put("data".toByteArray()); putInt(datos.toInt())
            }.array()
        }
    }
}

/**
 * AAC (M4A), Opus (OGG) o FLAC con MediaCodec. AAC y Opus se empaquetan con MediaMuxer; FLAC se escribe
 * como flujo nativo (`fLaC` + STREAMINFO + tramas) y al cerrar se completa el número total de muestras.
 */
class EscritorCodificado(
    private val destino: File,
    private val formato: FormatoGrabacion,
    private val frecuencia: Int,
    private val canales: Int,
    bitrate: Int,
) : EscritorAudio {
    private val mime = when (formato) {
        FormatoGrabacion.M4A_AAC -> MediaFormat.MIMETYPE_AUDIO_AAC
        FormatoGrabacion.OPUS -> MediaFormat.MIMETYPE_AUDIO_OPUS
        else -> MediaFormat.MIMETYPE_AUDIO_FLAC
    }
    private val codec: MediaCodec = MediaCodec.createEncoderByType(mime)
    private val muxer: MediaMuxer? = when (formato) {
        FormatoGrabacion.M4A_AAC -> MediaMuxer(destino.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        FormatoGrabacion.OPUS -> MediaMuxer(destino.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_OGG)
        else -> null
    }
    private val flac: BufferedOutputStream? = if (muxer == null) BufferedOutputStream(FileOutputStream(destino), 1 shl 16) else null
    private var cabeceraFlac = false
    private var pista = -1
    private var muestrasEscritas = 0
    private var tramasEnviadas = 0L
    private val info = MediaCodec.BufferInfo()
    private var pcm = ByteArray(0)

    init {
        val f = MediaFormat.createAudioFormat(mime, frecuencia, canales).apply {
            if (bitrate > 0) setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
            if (formato == FormatoGrabacion.M4A_AAC) setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            if (formato == FormatoGrabacion.FLAC) setInteger(MediaFormat.KEY_FLAC_COMPRESSION_LEVEL, 5)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 64 * 1024)
        }
        codec.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()
    }

    override fun escribir(intercalado: FloatArray, n: Int) {
        if (pcm.size < n * 2) pcm = ByteArray(n * 2)
        for (i in 0 until n) {
            val v = (intercalado[i].coerceIn(-1f, 1f) * 32767f).roundToInt()
            pcm[2 * i] = v.toByte(); pcm[2 * i + 1] = (v shr 8).toByte()
        }
        val tramaBytes = 2 * canales
        var off = 0
        val total = n * 2
        while (off < total) {
            val idx = codec.dequeueInputBuffer(10_000)
            if (idx < 0) { drenar(false); continue }
            val buf = codec.getInputBuffer(idx)!!
            buf.clear()
            var len = minOf(buf.remaining(), total - off)
            len -= len % tramaBytes
            buf.put(pcm, off, len)
            codec.queueInputBuffer(idx, 0, len, tramasEnviadas * 1_000_000L / frecuencia, 0)
            tramasEnviadas += len / tramaBytes
            off += len
        }
        drenar(false)
    }

    private fun drenar(fin: Boolean) {
        var esperas = 0
        while (true) {
            val idx = codec.dequeueOutputBuffer(info, if (fin) 10_000 else 0)
            when {
                idx == MediaCodec.INFO_TRY_AGAIN_LATER -> { if (!fin || ++esperas > 300) return }
                idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    val f = codec.outputFormat
                    if (muxer != null && pista < 0) { pista = muxer.addTrack(f); muxer.start() }
                    if (flac != null && !cabeceraFlac) f.getByteBuffer("csd-0")?.let { escribirFlac(it); cabeceraFlac = true }
                }
                idx >= 0 -> {
                    val buf = codec.getOutputBuffer(idx)!!
                    buf.position(info.offset); buf.limit(info.offset + info.size)
                    val config = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                    if (flac != null) {
                        if (info.size > 0 && (!config || !cabeceraFlac)) { escribirFlac(buf); if (config) cabeceraFlac = true }
                    } else if (!config && info.size > 0 && pista >= 0) {
                        muxer!!.writeSampleData(pista, buf, info); muestrasEscritas++
                    }
                    codec.releaseOutputBuffer(idx, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                }
            }
        }
    }

    private fun escribirFlac(buf: ByteBuffer) {
        val b = ByteArray(buf.remaining()); buf.get(b); flac!!.write(b)
    }

    override fun cerrar() {
        try {
            val idx = codec.dequeueInputBuffer(100_000)
            if (idx >= 0) codec.queueInputBuffer(idx, 0, 0, tramasEnviadas * 1_000_000L / frecuencia, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            drenar(true)
        } finally {
            runCatching { codec.stop() }; codec.release()
            muxer?.let { m ->
                if (pista >= 0 && muestrasEscritas > 0) runCatching { m.stop() }
                runCatching { m.release() }
            }
            flac?.let { it.flush(); it.close(); parchearFlac(destino, tramasEnviadas) }
        }
    }

    companion object {
        /** Escribe el total de muestras (36 bits) en el bloque STREAMINFO de un FLAC si empieza por él. */
        fun parchearFlac(archivo: File, totalMuestras: Long) {
            if (archivo.length() < 42) return
            RandomAccessFile(archivo, "rw").use { f ->
                val cab = ByteArray(8); f.readFully(cab)
                if (String(cab, 0, 4) != "fLaC" || (cab[4].toInt() and 0x7F) != 0) return
                f.seek(21); val b21 = f.read()
                f.seek(21)
                f.write((b21 and 0xF0) or ((totalMuestras ushr 32).toInt() and 0x0F))
                f.write(byteArrayOf((totalMuestras ushr 24).toByte(), (totalMuestras ushr 16).toByte(), (totalMuestras ushr 8).toByte(), totalMuestras.toByte()))
            }
        }
    }
}
