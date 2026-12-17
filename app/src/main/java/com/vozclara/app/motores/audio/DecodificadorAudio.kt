package com.vozclara.app.motores.audio

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.io.File
import java.nio.ByteOrder

/** El archivo no tiene pista de audio o el móvil no tiene decodificador para ella. */
class FormatoNoCompatible(mensaje: String) : Exception(mensaje)

/** Origen de un audio a decodificar: archivo propio o URI de otra app. */
sealed interface FuenteMedia {
    data class Archivo(val archivo: File) : FuenteMedia
    data class Contenido(val uri: Uri) : FuenteMedia
}

/** Pistas de un archivo multimedia. */
class PistasMedia(val extractor: MediaExtractor, val pistaAudio: Int, val formatoAudio: MediaFormat, val tieneVideo: Boolean) {
    val mime: String get() = formatoAudio.getString(MediaFormat.KEY_MIME).orEmpty()
    val duracionUs: Long? get() = if (formatoAudio.containsKey(MediaFormat.KEY_DURATION)) formatoAudio.getLong(MediaFormat.KEY_DURATION) else null
}

/** Decodificación con MediaExtractor + MediaCodec a PCM float intercalado (docs/02_ARQUITECTURA.md › Audio). */
object DecodificadorAudio {

    fun abrir(contexto: Context, origen: FuenteMedia): PistasMedia {
        val ex = MediaExtractor()
        try {
            when (origen) {
                is FuenteMedia.Archivo -> ex.setDataSource(origen.archivo.path)
                is FuenteMedia.Contenido -> ex.setDataSource(contexto, origen.uri, null)
            }
        } catch (e: Exception) {
            ex.release(); throw FormatoNoCompatible("No se puede leer: ${e.message}")
        }
        var audio = -1; var video = false
        for (i in 0 until ex.trackCount) {
            val m = ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME).orEmpty()
            if (m.startsWith("audio/") && audio < 0) audio = i
            if (m.startsWith("video/")) video = true
        }
        if (audio < 0) { ex.release(); throw FormatoNoCompatible("Sin pista de audio") }
        ex.selectTrack(audio)
        return PistasMedia(ex, audio, ex.getTrackFormat(audio), video)
    }

    /**
     * Decodifica la pista de audio entera y llama a [bloque] con (muestras intercaladas, nº de valores, frecuencia, canales).
     * Si [bloque] devuelve false se detiene. Libera el extractor al terminar.
     */
    fun decodificar(pistas: PistasMedia, bloque: (FloatArray, Int, Int, Int) -> Boolean) {
        val ex = pistas.extractor
        val formato = pistas.formatoAudio
        val codec = try {
            MediaCodec.createDecoderByType(pistas.mime).also { it.configure(formato, null, null, 0); it.start() }
        } catch (e: Exception) {
            ex.release(); throw FormatoNoCompatible("Sin decodificador para ${pistas.mime}")
        }
        var frecuencia = formato.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        var canales = formato.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        var flotante = false
        val info = MediaCodec.BufferInfo()
        var muestras = FloatArray(0)
        var finEntrada = false
        var vacias = 0
        try {
            // Bloque 5: se llenan todos los búferes de entrada libres y se vacían todas las salidas listas sin esperar;
            // solo se espera (poco) si en una vuelta no avanzó nada. Antes: una entrada y hasta 10 ms de espera por
            // salida, al paso del códec (un audio AAC de 55 min tardaba más de 90 s en prepararse).
            bucle@ while (true) {
                var avance = false
                while (!finEntrada) {
                    val i = codec.dequeueInputBuffer(0)
                    if (i < 0) break
                    val buf = codec.getInputBuffer(i)!!
                    val n = ex.readSampleData(buf, 0)
                    if (n < 0) {
                        codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); finEntrada = true
                    } else {
                        codec.queueInputBuffer(i, 0, n, ex.sampleTime, 0); ex.advance()
                    }
                    avance = true
                }
                while (true) {
                    val o = codec.dequeueOutputBuffer(info, if (avance) 0 else 2_000)
                    when {
                        o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            val f = codec.outputFormat
                            frecuencia = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            canales = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                            flotante = f.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                                f.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                            avance = true
                        }
                        o == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                            // ≈5 s sin salida tras el fin de la entrada: el códec no entregará más.
                            if (finEntrada && !avance && ++vacias > 2_500) break@bucle
                            break
                        }
                        o >= 0 -> {
                            vacias = 0
                            avance = true
                            val buf = codec.getOutputBuffer(o)!!.order(ByteOrder.LITTLE_ENDIAN)
                            buf.position(info.offset); buf.limit(info.offset + info.size)
                            val n = if (flotante) info.size / 4 else info.size / 2
                            if (muestras.size < n) muestras = FloatArray(n)
                            if (flotante) buf.asFloatBuffer().get(muestras, 0, n)
                            else { val sb = buf.asShortBuffer(); for (k in 0 until n) muestras[k] = sb.get(k) / 32768f }
                            codec.releaseOutputBuffer(o, false)
                            if (n > 0 && !bloque(muestras, n, frecuencia, canales)) break@bucle
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break@bucle
                        }
                        else -> break // INFO_OUTPUT_BUFFERS_CHANGED (obsoleto): otra vuelta.
                    }
                }
            }
        } finally {
            runCatching { codec.stop() }; codec.release(); ex.release()
        }
    }

    /** Nombre legible del códec a partir del tipo MIME. */
    fun nombreFormato(mime: String): String = when (mime) {
        MediaFormat.MIMETYPE_AUDIO_MPEG -> "MP3"
        MediaFormat.MIMETYPE_AUDIO_AAC -> "AAC"
        MediaFormat.MIMETYPE_AUDIO_RAW -> "WAV"
        MediaFormat.MIMETYPE_AUDIO_FLAC -> "FLAC"
        MediaFormat.MIMETYPE_AUDIO_OPUS -> "Opus"
        MediaFormat.MIMETYPE_AUDIO_VORBIS -> "Vorbis"
        MediaFormat.MIMETYPE_AUDIO_AMR_NB -> "AMR-NB"
        MediaFormat.MIMETYPE_AUDIO_AMR_WB -> "AMR-WB"
        "audio/x-ms-wma" -> "WMA"
        else -> mime.substringAfter('/').uppercase()
    }
}
