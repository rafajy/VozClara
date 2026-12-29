package com.vozclara.escritorio.captura

import com.vozclara.app.comun.ModoUso
import kotlinx.serialization.Serializable

/** Calidad en modo Medio y formatos del archivo grabado (los mismos que en Android, docs/01_ESPECIFICACION.md §3). */
@Serializable enum class CalidadGrabacion { VOZ, ALTA, MAXIMA }

@Serializable
enum class FormatoGrabacion(val extension: String, val etiqueta: String) {
    M4A_AAC("m4a", "M4A-AAC"), WAV("wav", "WAV"), FLAC("flac", "FLAC"), OPUS("ogg", "Opus"),
}

/**
 * Opciones de grabación guardadas (se conservan todas al cambiar de modo; [efectiva] decide cuáles se aplican).
 * En el PC, en lugar de la «fuente de Android» se elige el dispositivo de captura; AGC y supresión del sistema no
 * existen (los hace PipeWire o el tratamiento).
 */
@Serializable
data class AjustesGrabacionEscritorio(
    val calidad: CalidadGrabacion = CalidadGrabacion.VOZ,
    /** Nombre del dispositivo de Java Sound; null = el predeterminado del sistema (PipeWire/PulseAudio). */
    val dispositivo: String? = null,
    val gananciaManual: Boolean = false,
    val gananciaDb: Float = 0f,
    val pararPorSilencio: Boolean = false,
    val formato: FormatoGrabacion = FormatoGrabacion.M4A_AAC,
    val frecuencia: Int = 48_000,
    val bits: Int = 16,
    val canales: Int = 1,
    val umbralSilencioDb: Float = UMBRAL_SILENCIO_DEFECTO,
    val minutosSilencio: Int = MINUTOS_SILENCIO_DEFECTO,
    val vivo: Boolean = false,
) {
    companion object {
        const val UMBRAL_SILENCIO_DEFECTO = -50f
        const val MINUTOS_SILENCIO_DEFECTO = 5
        val FRECUENCIAS = listOf(16_000, 44_100, 48_000)
    }
}

/** Configuración concreta de una grabación. */
data class ConfigGrabacion(
    val formato: FormatoGrabacion, val frecuencia: Int, val canales: Int, val bits: Int = 16, val bitrate: Int = 0,
    val dispositivo: String? = null, val gananciaDb: Float = 0f, val pararPorSilencio: Boolean = false,
    val umbralSilencioDb: Float = AjustesGrabacionEscritorio.UMBRAL_SILENCIO_DEFECTO,
    val minutosSilencio: Int = AjustesGrabacionEscritorio.MINUTOS_SILENCIO_DEFECTO,
    /** Texto en vivo (fase E4): motor y modelo elegidos al empezar; null = sin vivo. */
    val vivo: com.vozclara.app.motores.asr.vivo.ConfigVivo? = null,
)

fun bitrateDe(formato: FormatoGrabacion, canales: Int, frecuencia: Int = 48_000): Int = when (formato) {
    FormatoGrabacion.M4A_AAC -> minOf(96_000 * canales, frecuencia * canales * 3)
    FormatoGrabacion.OPUS -> 48_000 * canales
    else -> 0
}

/** Opciones que se aplican según el modo de uso (como en Android). */
fun AjustesGrabacionEscritorio.efectiva(modo: ModoUso): ConfigGrabacion = when (modo) {
    ModoUso.SIMPLE -> ConfigGrabacion(FormatoGrabacion.M4A_AAC, 48_000, 1, bitrate = bitrateDe(FormatoGrabacion.M4A_AAC, 1))
    ModoUso.MEDIO -> when (calidad) {
        CalidadGrabacion.VOZ -> ConfigGrabacion(FormatoGrabacion.M4A_AAC, 48_000, 1, bitrate = bitrateDe(FormatoGrabacion.M4A_AAC, 1))
        CalidadGrabacion.ALTA -> ConfigGrabacion(FormatoGrabacion.M4A_AAC, 48_000, 2, bitrate = bitrateDe(FormatoGrabacion.M4A_AAC, 2))
        CalidadGrabacion.MAXIMA -> ConfigGrabacion(FormatoGrabacion.WAV, 48_000, 2, bits = 24)
    }.copy(dispositivo = dispositivo, gananciaDb = if (gananciaManual) gananciaDb else 0f, pararPorSilencio = pararPorSilencio)
    ModoUso.AVANZADO -> {
        val fr = if (formato == FormatoGrabacion.OPUS && frecuencia == 44_100) 48_000 else frecuencia
        val ch = canales.coerceIn(1, 2)
        ConfigGrabacion(
            formato = formato, frecuencia = fr, canales = ch, bits = if (formato == FormatoGrabacion.WAV) bits else 16,
            bitrate = bitrateDe(formato, ch, fr), dispositivo = dispositivo, gananciaDb = gananciaDb,
            pararPorSilencio = pararPorSilencio, umbralSilencioDb = umbralSilencioDb, minutosSilencio = minutosSilencio,
        )
    }
}

/** Argumentos de ffmpeg para pasar el WAV grabado al formato final. */
fun argsCodificacion(c: ConfigGrabacion): List<String> = when (c.formato) {
    FormatoGrabacion.M4A_AAC -> listOf("-c:a", "aac", "-b:a", c.bitrate.toString(), "-movflags", "+faststart")
    FormatoGrabacion.OPUS -> listOf("-c:a", "libopus", "-b:a", c.bitrate.toString(), "-application", "voip")
    FormatoGrabacion.FLAC -> listOf("-c:a", "flac", "-sample_fmt", "s16")
    FormatoGrabacion.WAV -> emptyList()
}
