package com.vozclara.escritorio.audio

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit

/** El audio o vídeo no se puede leer (formato desconocido, archivo dañado o sin pista de audio). */
class FormatoNoCompatible(mensaje: String) : Exception(mensaje)

/** ffmpeg/ffprobe no están instalados en el sistema. */
class FfmpegNoDisponible : Exception("ffmpeg no está instalado")

/** Datos de un archivo multimedia según ffprobe. */
data class InfoMedia(
    val duracionMs: Long, val formato: String, val frecuencia: Int, val canales: Int, val tieneVideo: Boolean,
)

/**
 * ffmpeg y ffprobe del sistema (en Android hacen este papel MediaExtractor/MediaCodec). Se buscan en el PATH o en
 * VOZCLARA_FFMPEG (carpeta con los dos). En MX Linux y Debian: paquete `ffmpeg`.
 */
object Ffmpeg {
    private fun buscar(nombre: String): File? {
        System.getenv("VOZCLARA_FFMPEG")?.let { File(it, nombre) }?.takeIf { it.canExecute() }?.let { return it }
        return System.getenv("PATH").orEmpty().split(File.pathSeparator).asSequence()
            .map { File(it, nombre) }.firstOrNull { it.isFile && it.canExecute() }
    }

    val ffmpeg: File? by lazy { buscar("ffmpeg") }
    val ffprobe: File? by lazy { buscar("ffprobe") }
    fun disponible(): Boolean = ffmpeg != null && ffprobe != null

    private val json = Json { ignoreUnknownKeys = true }

    /** Formato, frecuencia, canales, duración (de la cabecera) y si hay vídeo. */
    fun probar(archivo: File): InfoMedia {
        val exe = ffprobe ?: throw FfmpegNoDisponible()
        val p = ProcessBuilder(exe.path, "-v", "error", "-print_format", "json", "-show_streams", "-show_format", "file:" + archivo.absolutePath)
            .redirectError(ProcessBuilder.Redirect.DISCARD).start()
        val lectura = java.util.concurrent.CompletableFuture.supplyAsync { p.inputStream.bufferedReader().readText() }
        if (!p.waitFor(60, TimeUnit.SECONDS)) { p.destroyForcibly(); throw FormatoNoCompatible("ffprobe no responde con ${archivo.name}") }
        val salida = lectura.get(10, TimeUnit.SECONDS)
        if (p.exitValue() != 0) throw FormatoNoCompatible("ffprobe no puede leer ${archivo.name}")
        val raiz = json.parseToJsonElement(salida).jsonObject
        val pistas = raiz["streams"]?.jsonArray?.map { it.jsonObject }.orEmpty()
        val audio = pistas.firstOrNull { it.texto("codec_type") == "audio" } ?: throw FormatoNoCompatible("Sin pista de audio")
        val tieneVideo = pistas.any { it.texto("codec_type") == "video" && it["disposition"]?.jsonObject?.get("attached_pic")?.jsonPrimitive?.intOrNull != 1 }
        val dur = (audio.texto("duration") ?: raiz["format"]?.jsonObject?.texto("duration"))?.toDoubleOrNull() ?: 0.0
        return InfoMedia(
            duracionMs = (dur * 1000).toLong(),
            formato = nombreFormato(audio.texto("codec_name").orEmpty(), raiz["format"]?.jsonObject?.texto("format_name").orEmpty()),
            frecuencia = audio.texto("sample_rate")?.toIntOrNull() ?: 0,
            canales = audio["channels"]?.jsonPrimitive?.intOrNull ?: 0,
            tieneVideo = tieneVideo,
        )
    }

    private fun JsonObject.texto(clave: String): String? = this[clave]?.jsonPrimitive?.contentOrNull

    /** Mismos nombres que la app Android (DecodificadorAudio.nombreFormato). */
    fun nombreFormato(codec: String, contenedor: String): String = when {
        codec == "mp3" -> "MP3"
        codec == "aac" -> if ("mp4" in contenedor || "m4a" in contenedor || "mov" in contenedor) "M4A-AAC" else "AAC"
        codec.startsWith("pcm_") -> "WAV"
        codec == "flac" -> "FLAC"
        codec == "opus" -> "Opus"
        codec == "vorbis" -> "Vorbis"
        codec == "amr_nb" -> "AMR-NB"
        codec == "amr_wb" -> "AMR-WB"
        codec.startsWith("wma") -> "WMA"
        else -> codec.uppercase()
    }

    /**
     * Decodifica el audio de [archivo] a float32 intercalado y llama a [bloque] (muestras, n, frecuencia, canales) por
     * trozos; si devuelve false, se para. [frecuencia]/[canales] null = los del archivo. [desdeMs]/[hastaMs] recortan.
     */
    fun decodificar(
        archivo: File, frecuencia: Int? = null, canales: Int? = null, desdeMs: Long = 0, hastaMs: Long? = null,
        info: InfoMedia = probar(archivo), bloque: (FloatArray, Int, Int, Int) -> Boolean,
    ) {
        val fr = frecuencia ?: info.frecuencia.takeIf { it > 0 } ?: 48_000
        val ch = canales ?: info.canales.coerceIn(1, 8)
        val p = proceso(archivo, fr, ch, desdeMs, hastaMs, null)
        try {
            leerFloats(p.inputStream, ch) { m, n -> bloque(m, n, fr, ch) }
        } finally {
            p.destroy()
            p.waitFor(5, TimeUnit.SECONDS)
        }
    }

    /** Proceso de ffmpeg que escribe float32 LE intercalado en su salida (también lo usa el reproductor). */
    fun proceso(archivo: File, frecuencia: Int, canales: Int, desdeMs: Long, hastaMs: Long?, velocidad: Float?): Process {
        val exe = ffmpeg ?: throw FfmpegNoDisponible()
        val args = mutableListOf(exe.path, "-v", "error", "-nostdin")
        if (desdeMs > 0) args += listOf("-ss", segundos(desdeMs))
        args += listOf("-i", archivo.path, "-vn", "-sn", "-dn")
        if (hastaMs != null) args += listOf("-t", segundos((hastaMs - desdeMs).coerceAtLeast(1)))
        if (velocidad != null && velocidad != 1f) args += listOf("-af", filtroTempo(velocidad))
        args += listOf("-ac", canales.toString(), "-ar", frecuencia.toString(), "-f", "f32le", "-")
        return ProcessBuilder(args).redirectError(ProcessBuilder.Redirect.DISCARD).start()
    }

    /** atempo admite de 0,5 a 2 por etapa: se encadena para salirse de ese rango. */
    fun filtroTempo(v: Float): String {
        val etapas = mutableListOf<Float>(); var resto = v
        while (resto > 2f) { etapas += 2f; resto /= 2f }
        while (resto < 0.5f) { etapas += 0.5f; resto /= 0.5f }
        etapas += resto
        return etapas.joinToString(",") { "atempo=%.4f".format(java.util.Locale.ROOT, it) }
    }

    private fun segundos(ms: Long) = "%.3f".format(java.util.Locale.ROOT, ms / 1000.0)

    /** Convierte con ffmpeg ([argsSalida] van entre la entrada y el archivo de salida). Lanza si falla. */
    fun convertir(entrada: File, salida: File, argsEntrada: List<String> = emptyList(), argsSalida: List<String>) {
        val exe = ffmpeg ?: throw FfmpegNoDisponible()
        val args = listOf(exe.path, "-v", "error", "-nostdin", "-y") + argsEntrada + listOf("-i", entrada.path) + argsSalida + salida.path
        val registro = File.createTempFile("vozclara-ffmpeg", ".log")
        try {
            val p = ProcessBuilder(args).redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(registro).start()
            val bien = p.waitFor(6, TimeUnit.HOURS).also { if (!it) p.destroyForcibly() } && p.exitValue() == 0 && salida.isFile
            if (!bien) {
                salida.delete()
                val primera = runCatching { registro.useLines { it.firstOrNull().orEmpty() } }.getOrDefault("")
                throw FormatoNoCompatible("ffmpeg falló: ${primera.take(200)}")
            }
        } finally { registro.delete() }
    }

    private fun leerFloats(entrada: InputStream, canales: Int, bloque: (FloatArray, Int) -> Boolean) {
        val bytes = ByteArray(4 * canales * 4096)
        var pendiente = 0
        val muestras = FloatArray(bytes.size / 4)
        while (true) {
            val leidos = entrada.read(bytes, pendiente, bytes.size - pendiente)
            if (leidos < 0) break
            val total = pendiente + leidos
            val utiles = total - total % (4 * canales)
            if (utiles > 0) {
                ByteBuffer.wrap(bytes, 0, utiles).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(muestras, 0, utiles / 4)
                if (!bloque(muestras, utiles / 4)) return
            }
            pendiente = total - utiles
            if (pendiente > 0) System.arraycopy(bytes, utiles, bytes, 0, pendiente)
        }
    }
}
