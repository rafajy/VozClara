package com.vozclara.app.motores.audio

import com.vozclara.app.captura.FormatoGrabacion
import com.vozclara.escritorio.audio.Ffmpeg
import com.vozclara.escritorio.audio.FfmpegNoDisponible
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/**
 * Versión de escritorio de los escritores de audio, con la API de la app Android: WAV directo y AAC (M4A), Opus (OGG)
 * y FLAC codificados por ffmpeg (en Android: MediaCodec + MediaMuxer).
 */
interface EscritorAudio {
    fun escribir(intercalado: FloatArray, n: Int)
    fun cerrar()
}

fun crearEscritor(formato: FormatoGrabacion, destino: File, frecuencia: Int, canales: Int, bits: Int, bitrate: Int): EscritorAudio =
    when (formato) {
        FormatoGrabacion.WAV -> EscritorWav(destino, frecuencia, canales, bits)
        else -> EscritorCodificado(destino, formato, frecuencia, canales, bitrate)
    }

/** WAV PCM de 16 o 24 bits con escritura incremental; la cabecera se completa al cerrar. */
class EscritorWav(private val destino: File, private val frecuencia: Int, private val canales: Int, bits: Int = 16) : EscritorAudio {
    private val bits = if (bits == 24) 24 else 16
    private val salida = BufferedOutputStream(FileOutputStream(destino), 1 shl 16)
    private var bytesDatos = 0L
    private var temporal = ByteArray(0)

    init { salida.write(cabeceraWav(frecuencia, canales, this.bits, 0)) }

    override fun escribir(intercalado: FloatArray, n: Int) {
        val porMuestra = bits / 8
        if (temporal.size < n * porMuestra) temporal = ByteArray(n * porMuestra)
        var j = 0
        for (i in 0 until n) {
            val x = intercalado[i].coerceIn(-1f, 1f)
            if (bits == 16) {
                val v = (x * 32767f).roundToInt()
                temporal[j++] = v.toByte(); temporal[j++] = (v shr 8).toByte()
            } else {
                val v = (x * 8_388_607f).roundToInt()
                temporal[j++] = v.toByte(); temporal[j++] = (v shr 8).toByte(); temporal[j++] = (v shr 16).toByte()
            }
        }
        salida.write(temporal, 0, j)
        bytesDatos += j
    }

    override fun cerrar() {
        salida.close()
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

        /** Nombre de la versión anterior de escritorio. */
        fun cabecera(frecuencia: Int, canales: Int, bits: Int, bytesDatos: Long) = cabeceraWav(frecuencia, canales, bits, bytesDatos)
    }
}

/** AAC (M4A), Opus (OGG) o FLAC: las muestras van a ffmpeg por su entrada estándar (float32 LE) y él codifica. */
class EscritorCodificado(
    private val destino: File,
    formato: FormatoGrabacion,
    frecuencia: Int,
    canales: Int,
    bitrate: Int,
) : EscritorAudio {
    private val log = File.createTempFile("vozclara-codificar", ".log")
    private val proceso: Process
    private val entrada: BufferedOutputStream
    private var temporal = ByteArray(0)

    init {
        val exe = Ffmpeg.ffmpeg ?: throw FfmpegNoDisponible()
        val codec = when (formato) {
            FormatoGrabacion.M4A_AAC -> listOf("-c:a", "aac", "-b:a", bitrate.coerceAtLeast(32_000).toString(), "-movflags", "+faststart", "-f", "mp4")
            FormatoGrabacion.OPUS -> listOf("-c:a", "libopus", "-b:a", bitrate.coerceAtLeast(16_000).toString(), "-application", "voip", "-f", "ogg")
            else -> listOf("-c:a", "flac", "-sample_fmt", "s16", "-compression_level", "5", "-f", "flac")
        }
        val args = listOf(exe.path, "-v", "error", "-y", "-f", "f32le", "-ar", frecuencia.toString(), "-ac", canales.toString(), "-i", "-") +
            codec + destino.path
        proceso = ProcessBuilder(args).redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(log).start()
        entrada = BufferedOutputStream(proceso.outputStream, 1 shl 16)
    }

    override fun escribir(intercalado: FloatArray, n: Int) {
        if (temporal.size < n * 4) temporal = ByteArray(n * 4)
        var j = 0
        for (i in 0 until n) {
            val b = java.lang.Float.floatToRawIntBits(intercalado[i])
            temporal[j++] = b.toByte(); temporal[j++] = (b shr 8).toByte(); temporal[j++] = (b shr 16).toByte(); temporal[j++] = (b shr 24).toByte()
        }
        try { entrada.write(temporal, 0, j) } catch (e: IOException) { throw IOException("ffmpeg: " + log.readText().take(300), e) }
    }

    override fun cerrar() {
        runCatching { entrada.close() }
        val acabo = proceso.waitFor(10, TimeUnit.MINUTES)
        val salida = if (acabo) proceso.exitValue() else { proceso.destroyForcibly(); -1 }
        val error = log.readText().take(300)
        log.delete()
        if (salida != 0) throw IOException("ffmpeg ($salida): $error")
    }
}
