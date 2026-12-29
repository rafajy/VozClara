package com.vozclara.app.motores.audio

import android.content.Context
import com.vozclara.escritorio.audio.Ffmpeg
import com.vozclara.escritorio.audio.InfoMedia
import java.io.File

/** Versión de escritorio (misma API que en Android, con ffmpeg en vez de MediaCodec). */
class FormatoNoCompatible(mensaje: String) : Exception(mensaje)

/** Origen de un audio a decodificar (en el PC, siempre un archivo). */
sealed interface FuenteMedia {
    data class Archivo(val archivo: File) : FuenteMedia
}

/** Lo que se sabe del archivo (ffprobe). */
class PistasMedia(val archivo: File?, val info: InfoMedia) {
    val tieneVideo: Boolean get() = info.tieneVideo
    val duracionUs: Long? get() = info.duracionMs.takeIf { it > 0 }?.let { it * 1000 }
    val mime: String get() = info.formato

    /** En Android, el MediaExtractor abierto (hay que liberarlo); en el PC no hay nada que liberar. */
    val extractor: Extractor = Extractor
    object Extractor { fun release() {} }

    /** Formato de la pista de audio, como el MediaFormat de Android (duración, frecuencia, canales, tipo). */
    val formatoAudio: android.media.MediaFormat by lazy {
        android.media.MediaFormat().apply {
            setString(android.media.MediaFormat.KEY_MIME, "audio/" + info.formato.lowercase())
            if (info.duracionMs > 0) setLong(android.media.MediaFormat.KEY_DURATION, info.duracionMs * 1000)
            if (info.frecuencia > 0) setInteger(android.media.MediaFormat.KEY_SAMPLE_RATE, info.frecuencia)
            if (info.canales > 0) setInteger(android.media.MediaFormat.KEY_CHANNEL_COUNT, info.canales)
        }
    }
}

/** Decodificación a PCM float intercalado: WAV PCM directo (LectorWav, compartido) y el resto con ffmpeg. */
object DecodificadorAudio {
    fun abrir(@Suppress("UNUSED_PARAMETER") contexto: Context?, origen: FuenteMedia): PistasMedia {
        val f = (origen as FuenteMedia.Archivo).archivo
        val info = try { Ffmpeg.probar(f) } catch (e: Exception) { throw FormatoNoCompatible(e.message ?: f.name) }
        return PistasMedia(f, info)
    }

    /**
     * Llama a [bloque] (muestras, n, frecuencia, canales) por trozos desde [desdeUs] hasta [hastaUs]; si devuelve false,
     * se para. Como en Android, la primera muestra entregada es la de índice `desdeUs × frecuencia / 10⁶`.
     */
    fun decodificar(pistas: PistasMedia, desdeUs: Long = 0L, hastaUs: Long = Long.MAX_VALUE, bloque: (FloatArray, Int, Int, Int) -> Boolean) {
        val archivo = pistas.archivo ?: throw FormatoNoCompatible("Sin archivo")
        if (archivo.extension.equals("wav", true)) {
            val wav = LectorWav.abrir(archivo)
            if (wav != null) {
                val fin = if (hastaUs == Long.MAX_VALUE) Long.MAX_VALUE else Math.round(hastaUs * wav.frecuencia / 1e6)
                var pos = Math.round(desdeUs * wav.frecuencia / 1e6)
                wav.leer(pos) { m, n, f, c ->
                    val tramas = n / c
                    val utiles = if (fin == Long.MAX_VALUE) tramas else (fin - pos).coerceIn(0, tramas.toLong()).toInt()
                    pos += tramas
                    if (utiles <= 0) false else bloque(m, utiles * c, f, c) && pos < fin
                }
                return
            }
        }
        Ffmpeg.decodificar(archivo, desdeMs = desdeUs / 1000, hastaMs = hastaUs.takeIf { it != Long.MAX_VALUE }?.let { it / 1000 },
            info = pistas.info, bloque = bloque)
    }

    fun nombreFormato(mime: String): String = mime
}
