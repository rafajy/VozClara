package com.vozclara.app.motores.audio

import android.content.Context
import com.vozclara.escritorio.audio.Ffmpeg
import java.io.File

/** Datos técnicos de un audio ya copiado al almacenamiento de la app. */
data class InfoAudio(val duracionMs: Long, val formato: String, val frecuencia: Int, val canales: Int)

/** Recorte al importar: milisegundos que se quitan del inicio y del final. */
data class Recorte(val inicioMs: Long, val finalMs: Long) {
    val vacio: Boolean get() = inicioMs <= 0 && finalMs <= 0
}

/**
 * Versión de escritorio de AnalizadorAudio (misma API, con ffmpeg): duración exacta, formato y onda de un audio;
 * recorte y extracción del audio de vídeos. El contexto no hace falta en el PC.
 */
object AnalizadorAudio {

    /** Decodifica todo el audio (duración exacta contando muestras) y escribe la onda en [destinoOnda]. */
    fun analizar(contexto: Context?, archivo: File, destinoOnda: File): InfoAudio {
        val info = Ffmpeg.probar(archivo)
        var onda: GeneradorOnda? = null
        var fr = info.frecuencia; var ch = info.canales
        Ffmpeg.decodificar(archivo, info = info) { m, n, f, c ->
            if (onda == null) { onda = GeneradorOnda(f); fr = f; ch = c }
            onda!!.anadir(m, n, c); true
        }
        val g = onda ?: throw FormatoNoCompatible("Audio vacío")
        if (g.muestrasTotales == 0L) throw FormatoNoCompatible("Audio vacío")
        g.escribir(destinoOnda)
        return InfoAudio(g.muestrasTotales * 1000 / fr, info.formato, fr, ch)
    }

    /** WAV de 16 bits con [recorte] quitado. */
    fun aWav(contexto: Context?, origen: File, destino: File, recorte: Recorte?) {
        val info = Ffmpeg.probar(origen)
        val r = recorte ?: Recorte(0, 0)
        val hasta = if (r.finalMs > 0) info.duracionMs - r.finalMs else null
        require(hasta == null || hasta > r.inicioMs) { "Recorte mayor que el audio" }
        var escritor: EscritorWav? = null
        Ffmpeg.decodificar(origen, desdeMs = r.inicioMs, hastaMs = hasta, info = info) { m, n, f, c ->
            if (escritor == null) escritor = EscritorWav(destino, f, c, 16)
            escritor!!.escribir(m, n); true
        }
        escritor?.cerrar() ?: throw FormatoNoCompatible("Audio vacío")
    }

    /** Audio de un vídeo: se copia sin recodificar si es AAC u Opus (como en Android); si no, a WAV. */
    fun extraerDeVideo(contexto: Context?, video: File, carpeta: File): File {
        val info = Ffmpeg.probar(video)
        val salida = when (info.formato) {
            "AAC", "M4A-AAC" -> File(carpeta, "original.m4a")
            "Opus" -> File(carpeta, "original.ogg")
            else -> null
        }
        if (salida != null) {
            runCatching { Ffmpeg.convertir(video, salida, argsSalida = listOf("-vn", "-sn", "-dn", "-map", "0:a:0", "-c:a", "copy")) }
                .onSuccess { return salida }
        }
        return File(carpeta, "original.wav").also { aWav(contexto, video, it, null) }
    }
}
