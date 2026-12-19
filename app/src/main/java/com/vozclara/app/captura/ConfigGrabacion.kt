package com.vozclara.app.captura

import com.vozclara.app.comun.ModoUso
import kotlinx.serialization.Serializable

/** Calidad de grabación en modo Medio (docs/01_ESPECIFICACION.md §3). */
@Serializable
enum class CalidadGrabacion { VOZ, ALTA, MAXIMA }

/** Formato del archivo grabado. [extension] es la del archivo original. */
@Serializable
enum class FormatoGrabacion(val extension: String, val etiqueta: String) {
    M4A_AAC("m4a", "M4A-AAC"),
    WAV("wav", "WAV"),
    FLAC("flac", "FLAC"),
    OPUS("ogg", "Opus"),
}

/** Fuente de micrófono de Android (valores de MediaRecorder.AudioSource). */
@Serializable
enum class FuenteMicrofono(val valorAndroid: Int, @androidx.annotation.StringRes val etiqueta: Int) {
    VOICE_RECOGNITION(6, com.vozclara.app.R.string.fuente_voice_recognition),
    MIC(1, com.vozclara.app.R.string.fuente_mic),
    CAMCORDER(5, com.vozclara.app.R.string.fuente_camcorder),
    UNPROCESSED(9, com.vozclara.app.R.string.fuente_unprocessed),
}

/**
 * Opciones de grabación guardadas en DataStore. Se conservan todas al cambiar de modo
 * (Simple/Medio no borran los valores de Avanzado); [efectiva] decide cuáles se aplican.
 */
@Serializable
data class AjustesGrabacion(
    // Medio
    val calidad: CalidadGrabacion = CalidadGrabacion.VOZ,
    val microExterno: Boolean = false,
    val gananciaManual: Boolean = false,
    val gananciaDb: Float = 0f,
    val pararPorSilencio: Boolean = false,
    // Avanzado
    val formato: FormatoGrabacion = FormatoGrabacion.M4A_AAC,
    val frecuencia: Int = 48_000,
    val bits: Int = 16,
    val canales: Int = 1,
    val fuente: FuenteMicrofono = FuenteMicrofono.MIC,
    val agc: Boolean = false,
    val supresionRuido: Boolean = false,
    val umbralSilencioDb: Float = UMBRAL_SILENCIO_DEFECTO,
    val minutosSilencio: Int = MINUTOS_SILENCIO_DEFECTO,
    // Transcripción en vivo (fase 07): interruptor en todos los modos; motor en Medio; modelo, latencia y proveedor en Avanzado.
    val vivo: Boolean = false,
    val vivoMotor: com.vozclara.app.motores.asr.MotorElegido = com.vozclara.app.motores.asr.MotorElegido.AUTOMATICO,
    /** Modelo local para el vivo (también en Ajustes › Modelos de voz); null = el más rápido descargado. */
    val vivoModelo: String? = null,
    val vivoLatencia: com.vozclara.app.motores.asr.vivo.LatenciaVivo = com.vozclara.app.motores.asr.vivo.LatenciaVivo.NORMAL,
    /** Proveedor de streaming exacto (Avanzado); null = el primero disponible. */
    val vivoProveedor: String? = null,
    /** Con el modelo en streaming, repasar cada frase con Parakeet si está descargado (corrección 10). */
    val vivoRepaso: Boolean = true,
) {
    companion object {
        const val UMBRAL_SILENCIO_DEFECTO = -50f
        const val MINUTOS_SILENCIO_DEFECTO = 5
        val FRECUENCIAS = listOf(16_000, 44_100, 48_000)
    }
}

/** Configuración concreta que recibe el servicio de grabación. */
@Serializable
data class ConfigGrabacion(
    val formato: FormatoGrabacion,
    val frecuencia: Int,
    val canales: Int,
    val bits: Int = 16,
    val bitrate: Int = 0,
    val fuente: FuenteMicrofono = FuenteMicrofono.MIC,
    val microExterno: Boolean = false,
    val gananciaDb: Float = 0f,
    /** null = lo que decida el sistema; true/false = activar/desactivar el efecto si existe. */
    val agc: Boolean? = null,
    val supresionRuido: Boolean? = null,
    val pararPorSilencio: Boolean = false,
    val umbralSilencioDb: Float = AjustesGrabacion.UMBRAL_SILENCIO_DEFECTO,
    val minutosSilencio: Int = AjustesGrabacion.MINUTOS_SILENCIO_DEFECTO,
    /** Solo builds de depuración (Laboratorio): URI de un archivo que se «graba» en tiempo real en lugar del micrófono. */
    val archivoSimulado: String? = null,
    /** Transcripción en vivo ya resuelta (motor y modelo); null = sin transcripción en vivo. */
    val vivo: com.vozclara.app.motores.asr.vivo.ConfigVivo? = null,
)

private fun bitrateDe(formato: FormatoGrabacion, canales: Int, frecuencia: Int = 48_000): Int = when (formato) {
    // AAC-LC no admite más de ~6 bits por muestra y canal: a 16 kHz se limita (p. ej., 48 kbps en mono).
    FormatoGrabacion.M4A_AAC -> minOf(96_000 * canales, frecuencia * canales * 3)
    FormatoGrabacion.OPUS -> 48_000 * canales
    else -> 0
}

/** Opciones que se aplican según el modo de uso (tabla de §3 «Grabar»). */
fun AjustesGrabacion.efectiva(modo: ModoUso): ConfigGrabacion = when (modo) {
    ModoUso.SIMPLE -> ConfigGrabacion(
        formato = FormatoGrabacion.M4A_AAC, frecuencia = 48_000, canales = 1,
        bitrate = bitrateDe(FormatoGrabacion.M4A_AAC, 1),
    )
    ModoUso.MEDIO -> {
        val base = when (calidad) {
            CalidadGrabacion.VOZ -> ConfigGrabacion(FormatoGrabacion.M4A_AAC, 48_000, 1, bitrate = bitrateDe(FormatoGrabacion.M4A_AAC, 1))
            CalidadGrabacion.ALTA -> ConfigGrabacion(FormatoGrabacion.M4A_AAC, 48_000, 2, bitrate = bitrateDe(FormatoGrabacion.M4A_AAC, 2))
            CalidadGrabacion.MAXIMA -> ConfigGrabacion(FormatoGrabacion.WAV, 48_000, 2, bits = 24)
        }
        base.copy(
            microExterno = microExterno,
            gananciaDb = if (gananciaManual) gananciaDb else 0f,
            pararPorSilencio = pararPorSilencio,
        )
    }
    ModoUso.AVANZADO -> {
        // Opus solo admite 8/12/16/24/48 kHz: 44,1 kHz se graba a 48 kHz.
        val fr = if (formato == FormatoGrabacion.OPUS && frecuencia == 44_100) 48_000 else frecuencia
        ConfigGrabacion(
            formato = formato,
            frecuencia = fr,
            canales = canales.coerceIn(1, 2),
            bits = if (formato == FormatoGrabacion.WAV) bits else 16,
            bitrate = bitrateDe(formato, canales.coerceIn(1, 2), fr),
            fuente = fuente,
            gananciaDb = gananciaDb,
            agc = agc,
            supresionRuido = supresionRuido,
            pararPorSilencio = pararPorSilencio,
            umbralSilencioDb = umbralSilencioDb,
            minutosSilencio = minutosSilencio,
        )
    }
}
