package com.vozclara.app.motores.asr

import com.vozclara.app.motores.modelos.CalidadAsr
import kotlinx.serialization.Serializable

/** Motor elegido en Transcribir (Medio/Avanzado). La nube llega en la fase 06. */
enum class MotorElegido { AUTOMATICO, LOCAL, NUBE }

/**
 * Opciones de transcripción que se recuerdan entre usos (DataStore, JSON).
 * En Simple solo se usan [vocabulario] y [quitarMuletillas] si ya se pusieron; el resto es automático.
 */
@Serializable
data class AjustesTranscripcion(
    // Medio
    val motor: MotorElegido = MotorElegido.AUTOMATICO,
    val calidad: CalidadAsr = CalidadAsr.EQUILIBRADO,
    val vocabulario: String = "",
    val quitarMuletillas: Boolean = false,
    /** true = números en cifras («25»), false = en letras («veinticinco»). */
    val numerosEnCifras: Boolean = true,
    /** Fuente: la versión tratada si existe (por defecto) o siempre el original. */
    val usarTratado: Boolean = true,
    // Avanzado
    /** Modelo exacto; null = el de la calidad. También es el «predeterminado» de Ajustes › Modelos de voz. */
    val modelo: String? = null,
    /** 0 = automático según la calidad (1 rápido, 3 equilibrado, 5 preciso). */
    val haz: Int = 0,
    val temperatura: Float = 0f,
    val umbralNoVoz: Float = 0.6f,
    /** 0 = automático (núcleos grandes del SoC). */
    val hilos: Int = 0,
    /** Longitud máxima de segmento en caracteres (0 = sin límite). */
    val maxLongitudSegmento: Int = 0,
    /** Corrección 16: modelos con los que fusionar la transcripción (Avanzado, en el móvil; como mucho 3). */
    val fusion: List<String> = emptyList(),
    /** Opciones de hablantes (fase 08). */
    val hablantes: com.vozclara.app.motores.hablantes.AjustesHablantes = com.vozclara.app.motores.hablantes.AjustesHablantes(),
)
