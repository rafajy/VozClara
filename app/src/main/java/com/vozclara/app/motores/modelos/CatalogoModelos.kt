package com.vozclara.app.motores.modelos

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Calidad que se elige en modo Medio; cada una apunta a un modelo Whisper. */
enum class CalidadAsr { RAPIDO, EQUILIBRADO, PRECISO }

@Serializable
data class ModeloWhisper(
    val id: String,
    val nombre: String,
    val calidad: CalidadAsr,
    val url: String,
    val bytes: Long,
    val sha256: String,
    /** 1–5, para la lista de Ajustes. */
    val precision: Int,
    val velocidad: Int,
    val ramMb: Int,
    val predeterminado: Boolean = false,
    val soloAvanzado: Boolean = false,
    /**
     * Motor que lo usa: `whisper` (whisper.cpp), `parakeet` (transductor NeMo de sherpa-onnx, bloque 4), `nemo_ctc` (CTC
     * de NeMo en sherpa-onnx, corrección 10) o `streaming` (transductor en streaming de sherpa-onnx, solo en vivo).
     */
    val motor: String = MOTOR_WHISPER,
    /** Modelos de varios archivos (Parakeet): se descargan a la carpeta `<id>/`; [url] y [sha256] van vacíos. */
    val archivos: List<ArchivoModelo> = emptyList(),
    /** Si está descargado, el modo Simple lo usa salvo que se haya elegido otro predeterminado en Ajustes. */
    val preferido: Boolean = false,
    /** ×tiempo real prudente sin medición propia (0 = según [velocidad]); Parakeet va mucho más allá de la escala 1–5. */
    val xTiempoReal: Float = 0f,
) {
    val esWhisper: Boolean get() = motor == MOTOR_WHISPER
    /** Modelo de sherpa-onnx para transcribir archivos (lo usa [com.vozclara.app.motores.asr.MotorParakeetLocal]). */
    val esSherpa: Boolean get() = motor == MOTOR_PARAKEET || motor == MOTOR_NEMO_CTC
    val multiarchivo: Boolean get() = archivos.isNotEmpty()

    companion object {
        const val MOTOR_WHISPER = "whisper"
        const val MOTOR_PARAKEET = "parakeet"
        const val MOTOR_NEMO_CTC = "nemo_ctc"
        const val MOTOR_STREAMING = "streaming"
    }
}

/** Un archivo de un modelo de varios archivos. */
@Serializable
data class ArchivoModelo(val nombre: String, val url: String, val bytes: Long, val sha256: String)

@Serializable
data class Catalogo(
    val version: Int, val verificado: String = "", val whisper: List<ModeloWhisper>,
    /** Huellas de voz (embeddings) para reconocer hablantes (fase 08). Mismo formato; `calidad` no se usa. */
    val hablantes: List<ModeloWhisper> = emptyList(),
    /** Mejora de voz por IA descargable (DPDFNet, fase 11). GTCRN va incluido en la app (assets/modelos). */
    val mejora: List<ModeloWhisper> = emptyList(),
    /** Modelos de lenguaje (Gemma, `.litertlm`) para resumir y chatear en el móvil (fase 12). */
    val llm: List<ModeloWhisper> = emptyList(),
    /** Modelos solo para la transcripción en vivo, en streaming (Kroko, corrección 10). */
    val vivo: List<ModeloWhisper> = emptyList(),
) {
    val todos: List<ModeloWhisper> get() = whisper + hablantes + mejora + llm + vivo
}

/** Lee `assets/catalogo_modelos.json` (URL, tamaño y SHA-256 verificados de cada modelo). */
object CatalogoModelos {
    private val json = Json { ignoreUnknownKeys = true }

    fun leer(contexto: Context): Catalogo =
        contexto.assets.open("catalogo_modelos.json").use { json.decodeFromString(Catalogo.serializer(), it.readBytes().decodeToString()) }

    fun desdeTexto(texto: String): Catalogo = json.decodeFromString(Catalogo.serializer(), texto)

    /** Modelo que corresponde a una calidad: el predeterminado de esa calidad o el primero que no sea solo de Avanzado. */
    fun paraCalidad(catalogo: Catalogo, calidad: CalidadAsr): ModeloWhisper? {
        val deCalidad = catalogo.whisper.filter { it.calidad == calidad && !it.soloAvanzado }
        return deCalidad.firstOrNull { it.predeterminado } ?: deCalidad.lastOrNull()
    }

    /** Huella de voz que se usa para hablantes: la predeterminada o la primera. */
    fun huellaPredeterminada(catalogo: Catalogo): ModeloWhisper? =
        catalogo.hablantes.firstOrNull { it.predeterminado } ?: catalogo.hablantes.firstOrNull()

    /** Modelo de lenguaje predeterminado (Gemma 4 E2B). */
    fun llmPredeterminado(catalogo: Catalogo): ModeloWhisper? = catalogo.llm.firstOrNull { it.predeterminado } ?: catalogo.llm.firstOrNull()

    fun predeterminado(catalogo: Catalogo): ModeloWhisper =
        catalogo.whisper.firstOrNull { it.predeterminado } ?: catalogo.whisper.first()
}
