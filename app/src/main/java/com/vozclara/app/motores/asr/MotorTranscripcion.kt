package com.vozclara.app.motores.asr

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.io.File

/** Audio preparado para ASR: WAV PCM 16 bits mono a 16 kHz (caché `pcm16k.wav`) y, si hace falta, un fragmento. */
data class AudioPcm(val wav16k: File, val duracionMs: Long, val desdeMs: Long = 0, val hastaMs: Long = duracionMs)

/** Opciones resueltas (sin «automático») que recibe un motor. */
@Serializable
data class OpcionesAsr(
    val modelo: String,
    val vocabulario: String = "",
    val quitarMuletillas: Boolean = false,
    val numerosEnCifras: Boolean = true,
    val haz: Int = 1,
    val temperatura: Float = 0f,
    val umbralNoVoz: Float = 0.6f,
    val hilos: Int = 4,
    val maxLongitudSegmento: Int = 0,
    /** Nube: proveedores por orden de preferencia (vacío = local). Si uno agota su cupo se pasa al siguiente. */
    val nube: List<String> = emptyList(),
    /** Nube: modelo de cada proveedor de [nube]. */
    val modelosNube: Map<String, String> = emptyMap(),
    /** Nube: si todos agotan el cupo, se sigue con el modelo local [modelo] (si está descargado). */
    val respaldoLocal: Boolean = true,
    /** Pedir hablantes a la nube (si el proveedor los da); en local se hace después con sherpa-onnx. */
    val conHablantes: Boolean = false,
    val numHablantes: Int? = null,
    /** Transcribir la versión tratada vigente si existe (los tiempos se guardan siempre en la línea del original). */
    val usarTratado: Boolean = true,
    /** Saltar los silencios con el VAD de whisper.cpp (solo en local; el vivo tiene su propio VAD). */
    val vad: Boolean = true,
    /**
     * Corrección 16 (solo local, Avanzado): otros modelos con los que se vuelve a transcribir para fusionar los textos
     * por votación de palabras ([FusionTranscripciones]); [modelo] es el base (tiempos y desempates).
     */
    val fusion: List<String> = emptyList(),
    /** Corrección 16: el haz lo eligió el usuario (Avanzado); si no, cada modelo de la fusión usa su haz automático. */
    val hazManual: Boolean = false,
    /** Corrección 11 (laboratorio): núcleos KleidiAI en whisper sí/no; null = el ajuste de rendimiento. No se guarda. */
    @kotlinx.serialization.Transient val kleidiai: Boolean? = null,
    /** Corrección 11: etapa con la que se anota en el registro de rendimiento. No se guarda. */
    @kotlinx.serialization.Transient val etapa: String = "Transcribir",
)

@Serializable
data class PalabraAsr(
    @SerialName("t") val texto: String,
    @SerialName("i") val inicioMs: Long,
    @SerialName("f") val finMs: Long,
    @SerialName("p") val prob: Float,
)

/** [hablante]: etiqueta del proveedor de nube si diariza, con el número de trozo delante (p. ej. `1|speaker_0`). */
data class SegmentoAsr(
    val inicioMs: Long, val finMs: Long, val texto: String, val confianza: Float, val palabras: List<PalabraAsr>,
    val hablante: String? = null,
)

data class ResultadoAsr(val motor: String, val modelo: String, val segmentos: List<SegmentoAsr>, val cancelado: Boolean = false)

/** Error con mensaje para el usuario (ya en español). */
class ErrorTranscripcion(mensaje: String) : Exception(mensaje)

/**
 * Motor de transcripción (docs/02_ARQUITECTURA.md). Además de `progreso(fracción, texto nuevo)`,
 * [alSegmento] recibe cada segmento en cuanto sale, para guardarlo y mostrar la vista previa.
 */
interface MotorTranscripcion {
    val id: String
    val esLocal: Boolean
    val soportaHablantes: Boolean
    val soportaVivo: Boolean

    suspend fun transcribir(
        audio: AudioPcm, opciones: OpcionesAsr, progreso: (Float, String?) -> Unit,
        alSegmento: (SegmentoAsr) -> Unit = {},
    ): ResultadoAsr
}
