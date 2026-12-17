package com.vozclara.app.motores.audio

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.io.File
import java.nio.ByteOrder
import kotlin.math.roundToLong

/** El archivo no tiene pista de audio o el móvil no tiene decodificador para ella. */
class FormatoNoCompatible(mensaje: String) : Exception(mensaje)

/** Origen de un audio a decodificar: archivo propio o URI de otra app. */
sealed interface FuenteMedia {
    data class Archivo(val archivo: File) : FuenteMedia
    data class Contenido(val uri: Uri) : FuenteMedia
}

/** Pistas de un archivo multimedia. */
class PistasMedia(
    val extractor: MediaExtractor, val pistaAudio: Int, val formatoAudio: MediaFormat, val tieneVideo: Boolean,
    /** Archivo propio de origen (permite la lectura directa de WAV y la decodificación en paralelo); null con URIs. */
    val archivo: File? = null,
) {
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
        return PistasMedia(ex, audio, ex.getTrackFormat(audio), video, (origen as? FuenteMedia.Archivo)?.archivo)
    }

    private fun abrirArchivo(archivo: File): PistasMedia {
        val ex = MediaExtractor()
        try { ex.setDataSource(archivo.path) } catch (e: Exception) { ex.release(); throw FormatoNoCompatible("No se puede leer: ${e.message}") }
        val audio = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME).orEmpty().startsWith("audio/") }
            ?: run { ex.release(); throw FormatoNoCompatible("Sin pista de audio") }
        ex.selectTrack(audio)
        return PistasMedia(ex, audio, ex.getTrackFormat(audio), false, archivo)
    }

    /** Formatos con marcas de tiempo exactas tras saltar (MP4/ADTS, Ogg, FLAC). MP3 no: en VBR el salto es aproximado. */
    private val PARALELO = setOf(
        MediaFormat.MIMETYPE_AUDIO_AAC, MediaFormat.MIMETYPE_AUDIO_FLAC, MediaFormat.MIMETYPE_AUDIO_OPUS, MediaFormat.MIMETYPE_AUDIO_VORBIS,
    )
    private const val TRAMO_US = 20_000_000L
    private const val PREVIO_US = 300_000L
    private const val RADIO = 4096
    private const val TAG = "VozClaraDecodificar"

    private fun hilosParalelo(): Int = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(2, 4)

    /**
     * Decodifica la pista de audio y llama a [bloque] con (muestras intercaladas, nº de valores, frecuencia, canales).
     * Si [bloque] devuelve false se detiene. Libera el extractor al terminar.
     * [desdeUs] > 0: la primera muestra entregada es la de índice `desdeUs × frecuencia / 10⁶` (los formatos que se
     * pueden saltar con exactitud empiezan cerca de ahí; los demás decodifican desde el principio y descartan).
     *
     * Bloque 6: los WAV PCM se leen directamente (sin MediaCodec) y AAC, FLAC, Opus y Vorbis de más de 40 s se
     * decodifican por trozos de 20 s en paralelo ([DecodificacionParalela]).
     */
    fun decodificar(
        pistas: PistasMedia, desdeUs: Long = 0L, hastaUs: Long = Long.MAX_VALUE, bloque: (FloatArray, Int, Int, Int) -> Boolean,
    ) {
        val archivo = pistas.archivo
        if (archivo != null && pistas.mime == MediaFormat.MIMETYPE_AUDIO_RAW) {
            val wav = LectorWav.abrir(archivo)
            if (wav != null) {
                pistas.extractor.release()
                wav.leer((desdeUs * wav.frecuencia / 1e6).roundToLong(), bloque)
                return
            }
        }
        val dur = pistas.duracionUs ?: 0L
        val canales = runCatching { pistas.formatoAudio.getInteger(MediaFormat.KEY_CHANNEL_COUNT) }.getOrDefault(0)
        if (archivo != null && pistas.mime in PARALELO && canales in 1..2 && (desdeUs > 0 || dur >= 2 * TRAMO_US) && dur > desdeUs) {
            pistas.extractor.release()
            val t0 = System.nanoTime()
            val hilos = hilosParalelo()
            val p = DecodificacionParalela(
                TRAMO_US, hilos, RADIO,
                decodificarTramo = { desde, hasta, primero, cancelado -> tramo(archivo, desde, hasta, primero, cancelado) },
                secuencial = { desde, b -> enSeriePorMarcas(abrirArchivo(archivo), desde, desdeUs, b) },
            )
            p.ejecutar(desdeUs, hastaUs, bloque)
            runCatching {
                android.util.Log.i(
                    TAG,
                    "${nombreFormato(pistas.mime)} ${(dur - desdeUs) / 1_000_000} s en ${(System.nanoTime() - t0) / 1_000_000} ms · " +
                        "$hilos decodificadores · ${p.uniones} uniones (${p.desfasadas} con desfase)" + if (p.enSerie) " · siguió en serie" else "",
                )
            }
            return
        }
        enSerie(pistas, desdeUs, bloque)
    }

    /** Decodificación en serie: desde el principio, descarta las tramas anteriores a [desdeUs] (contadas). */
    private fun enSerie(pistas: PistasMedia, desdeUs: Long, bloque: (FloatArray, Int, Int, Int) -> Boolean) {
        var porSaltar = -1L
        decodificarCodec(pistas) { m, n, f, c ->
            if (porSaltar < 0) porSaltar = (desdeUs * f / 1e6).roundToLong()
            val tramas = n / c
            if (porSaltar >= tramas) { porSaltar -= tramas; return@decodificarCodec true }
            if (porSaltar > 0) {
                val k = porSaltar.toInt()
                porSaltar = 0
                return@decodificarCodec bloque(m.copyOfRange(k * c, n), n - k * c, f, c)
            }
            bloque(m, n, f, c)
        }
    }

    /**
     * Respaldo de la decodificación en paralelo: en serie desde el principio, con índices de trama por marca de tiempo
     * (como los trozos), entregando desde el índice [desde] (null: desde [desdeUs], o todo si es 0).
     */
    private fun enSeriePorMarcas(pistas: PistasMedia, desde: Long?, desdeUs: Long, bloque: (FloatArray, Int, Int, Int) -> Boolean) {
        var ancla = Long.MIN_VALUE
        var contadas = 0L
        decodificarConMarcas(pistas) { m, n, f, c, pts ->
            if (ancla == Long.MIN_VALUE) ancla = (pts * f / 1e6).roundToLong()
            val tramas = n / c
            val idx0 = ancla + contadas
            contadas += tramas
            val limite = desde ?: if (desdeUs == 0L) Long.MIN_VALUE else (desdeUs * f / 1e6).roundToLong()
            val k = (limite - idx0).coerceIn(0L, tramas.toLong()).toInt()
            when {
                k == tramas -> true
                k == 0 -> bloque(m, n, f, c)
                else -> bloque(m.copyOfRange(k * c, n), n - k * c, f, c)
            }
        }
    }

    /**
     * Un trozo para [DecodificacionParalela]: salta a poco antes de [desdeUs] (el códec necesita las tramas anteriores
     * para dar bien la primera) y guarda las tramas con índice en [desde − RADIO, hasta + ZONA) (todas desde el
     * principio si [primero]). Índice de trama = marca de tiempo de la primera salida × frecuencia + tramas contadas.
     */
    private fun tramo(archivo: File, desdeUs: Long, hastaUs: Long, primero: Boolean, cancelado: () -> Boolean): TramoPcm {
        val pistas = abrirArchivo(archivo)
        if (!primero) {
            try {
                pistas.extractor.seekTo((desdeUs - PREVIO_US).coerceAtLeast(0L), MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            } catch (e: Exception) {
                pistas.extractor.release(); throw e
            }
        }
        var datos = FloatArray(0)
        var guardadas = 0
        var inicio = Long.MIN_VALUE
        var ancla = Long.MIN_VALUE
        var contadas = 0L
        var frec = 0; var can = 0
        var completo = false
        val fin = decodificarConMarcas(pistas) { m, n, f, c, pts ->
            if (cancelado()) return@decodificarConMarcas false
            if (frec == 0) { frec = f; can = c }
            else if (f != frec || c != can) throw FormatoNoCompatible("Cambio de formato a mitad del trozo")
            if (ancla == Long.MIN_VALUE) ancla = (pts * f / 1e6).roundToLong()
            val tramas = n / c
            val idx0 = ancla + contadas
            contadas += tramas
            val desde = if (primero) Long.MIN_VALUE else (desdeUs * f / 1e6).roundToLong() - RADIO
            val hasta = (hastaUs * f / 1e6).roundToLong() + UnionTramos.ZONA
            val a = maxOf(idx0, desde); val b = minOf(idx0 + tramas, hasta)
            if (b > a) {
                if (inicio == Long.MIN_VALUE) {
                    inicio = a
                    val previstas = (hastaUs - desdeUs) * f / 1_000_000 + 2L * RADIO + UnionTramos.ZONA
                    datos = FloatArray(((previstas.coerceAtLeast(tramas.toLong()) + tramas) * c).toInt())
                }
                val valores = ((b - a) * c).toInt()
                if (guardadas * c + valores > datos.size) datos = datos.copyOf(maxOf(datos.size * 3 / 2, guardadas * c + valores))
                System.arraycopy(m, ((a - idx0) * c).toInt(), datos, guardadas * c, valores)
                guardadas += (b - a).toInt()
            }
            if (idx0 + tramas >= hasta) { completo = true; false } else true
        }
        if (cancelado()) throw InterruptedException("cancelado")
        return TramoPcm(datos, guardadas, if (inicio == Long.MIN_VALUE) 0L else inicio, frec, can, finArchivo = fin && !completo)
    }

    /** Decodificación con MediaCodec sin marcas de tiempo. */
    private fun decodificarCodec(pistas: PistasMedia, bloque: (FloatArray, Int, Int, Int) -> Boolean): Boolean =
        decodificarConMarcas(pistas) { m, n, f, c, _ -> bloque(m, n, f, c) }

    /**
     * Bucle de MediaCodec; [bloque] recibe también la marca de tiempo (µs) de la salida. Devuelve true si llegó al
     * final del audio (false si [bloque] pidió parar). Libera el extractor al terminar.
     */
    private fun decodificarConMarcas(pistas: PistasMedia, bloque: (FloatArray, Int, Int, Int, Long) -> Boolean): Boolean {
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
                            if (n > 0 && !bloque(muestras, n, frecuencia, canales, info.presentationTimeUs)) return false
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break@bucle
                        }
                        else -> break // INFO_OUTPUT_BUFFERS_CHANGED (obsoleto): otra vuelta.
                    }
                }
            }
        } finally {
            runCatching { codec.stop() }; codec.release(); ex.release()
        }
        return true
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
