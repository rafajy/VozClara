package com.vozclara.app.motores.audio

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaCodec
import java.io.File
import java.nio.ByteBuffer

/** Datos técnicos de un audio ya copiado al almacenamiento de la app. */
data class InfoAudio(val duracionMs: Long, val formato: String, val frecuencia: Int, val canales: Int)

/** Recorte al importar: milisegundos que se quitan del inicio y del final. */
data class Recorte(val inicioMs: Long, val finalMs: Long) {
    val vacio: Boolean get() = inicioMs <= 0 && finalMs <= 0
}

/**
 * Analiza audios importados: duración exacta (contando muestras decodificadas), formato, frecuencia, canales
 * y picos de onda; extrae el audio de vídeos y recorta al importar.
 */
object AnalizadorAudio {

    /** Decodifica [archivo] entero, guarda la onda en [destinoOnda] y devuelve sus datos. */
    fun analizar(contexto: Context, archivo: File, destinoOnda: File): InfoAudio {
        val pistas = DecodificadorAudio.abrir(contexto, FuenteMedia.Archivo(archivo))
        val formato = DecodificadorAudio.nombreFormato(pistas.mime)
        var onda: GeneradorOnda? = null
        var fr = pistas.formatoAudio.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        var ch = pistas.formatoAudio.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        DecodificadorAudio.decodificar(pistas) { m, n, f, c ->
            if (onda == null) { onda = GeneradorOnda(f); fr = f; ch = c }
            onda!!.anadir(m, n, c); true
        }
        val g = onda ?: throw FormatoNoCompatible("Audio vacío")
        if (g.muestrasTotales == 0L) throw FormatoNoCompatible("Audio vacío")
        g.escribir(destinoOnda)
        return InfoAudio(g.muestrasTotales * 1000 / fr, formato, fr, ch)
    }

    /**
     * Decodifica el audio de [origen] a WAV de 16 bits en [destino], quitando [recorte] si se indica.
     * Se usa para recortar al importar y para vídeos cuyo audio no se puede copiar sin recodificar.
     */
    fun aWav(contexto: Context, origen: File, destino: File, recorte: Recorte?) {
        val r = recorte ?: Recorte(0, 0)
        var finalUs: Long? = null
        if (r.finalMs > 0) {
            val dur = DecodificadorAudio.abrir(contexto, FuenteMedia.Archivo(origen)).let { p -> p.duracionUs.also { p.extractor.release() } }
                ?: contarDuracionUs(contexto, origen)
            finalUs = dur - r.finalMs * 1000
        }
        val inicioUs = r.inicioMs * 1000
        if (finalUs != null && finalUs <= inicioUs) throw IllegalArgumentException("Recorte mayor que el audio")
        var escritor: EscritorWav? = null
        var tramas = -1L
        val pistas = DecodificadorAudio.abrir(contexto, FuenteMedia.Archivo(origen))
        try {
            DecodificadorAudio.decodificar(pistas, inicioUs, finalUs ?: Long.MAX_VALUE) { m, n, f, c ->
                if (escritor == null) escritor = EscritorWav(destino, f, c, 16)
                if (tramas < 0) tramas = Math.round(inicioUs * f / 1e6)
                val tramasBloque = n / c
                // Rango [desde, hasta) del bloque, en tramas, que cae dentro del recorte.
                val t0 = tramas
                val desde = maxOf(0L, inicioUs * f / 1_000_000 - t0).coerceAtMost(tramasBloque.toLong()).toInt()
                val hasta = (finalUs?.let { it * f / 1_000_000 - t0 } ?: tramasBloque.toLong()).coerceIn(0, tramasBloque.toLong()).toInt()
                if (hasta > desde) {
                    if (desde == 0) escritor!!.escribir(m, hasta * c)
                    else escritor!!.escribir(m.copyOfRange(desde * c, hasta * c), (hasta - desde) * c)
                }
                tramas += tramasBloque
                finalUs == null || tramas * 1_000_000 / f < finalUs
            }
        } finally {
            escritor?.cerrar()
        }
        if (escritor == null) throw FormatoNoCompatible("Audio vacío")
    }

    private fun contarDuracionUs(contexto: Context, origen: File): Long {
        var tramas = 0L; var fr = 1
        DecodificadorAudio.decodificar(DecodificadorAudio.abrir(contexto, FuenteMedia.Archivo(origen))) { _, n, f, c -> tramas += n / c; fr = f; true }
        return tramas * 1_000_000 / fr
    }

    /**
     * Extrae el audio de un vídeo a [carpeta]: AAC → `original.m4a` y Opus → `original.ogg` sin recodificar;
     * cualquier otro códec → `original.wav`. Devuelve el archivo creado.
     */
    fun extraerDeVideo(contexto: Context, video: File, carpeta: File): File {
        val pistas = DecodificadorAudio.abrir(contexto, FuenteMedia.Archivo(video))
        val (salida, formatoMux) = when (pistas.mime) {
            MediaFormat.MIMETYPE_AUDIO_AAC -> File(carpeta, "original.m4a") to MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4
            MediaFormat.MIMETYPE_AUDIO_OPUS -> File(carpeta, "original.ogg") to MediaMuxer.OutputFormat.MUXER_OUTPUT_OGG
            else -> null to -1
        }
        if (salida == null) {
            pistas.extractor.release()
            return File(carpeta, "original.wav").also { aWav(contexto, video, it, null) }
        }
        remuxar(pistas.extractor, pistas.formatoAudio, salida, formatoMux)
        return salida
    }

    private fun remuxar(ex: MediaExtractor, formato: MediaFormat, salida: File, formatoMux: Int) {
        val mux = MediaMuxer(salida.path, formatoMux)
        var escritas = 0
        try {
            val pista = mux.addTrack(formato)
            mux.start()
            val tam = if (formato.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) formato.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) else 1 shl 20
            val buf = ByteBuffer.allocate(maxOf(tam, 64 * 1024))
            val info = MediaCodec.BufferInfo()
            while (true) {
                val n = ex.readSampleData(buf, 0)
                if (n < 0) break
                val flags = if (ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                info.set(0, n, ex.sampleTime, flags)
                mux.writeSampleData(pista, buf, info); escritas++
                ex.advance()
            }
        } finally {
            if (escritas > 0) runCatching { mux.stop() }
            runCatching { mux.release() }
            ex.release()
        }
        if (escritas == 0) throw FormatoNoCompatible("Vídeo sin audio")
    }
}
