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
    /**
     * Corrección 11: modelo que solo se publica comprimido (`.tar.bz2` o `.zip`, p. ej. Vosk): se descarga, se verifica y
     * se descomprime en la carpeta `<id>/`. [bytes] es el tamaño del paquete.
     */
    val paquete: PaqueteModelo? = null,
    /** Corrección 11: error por palabra (%) medido en el PC con 80 frases de FLEURS en español (0 = sin medir). */
    val wer: Float = 0f,
    /** Corrección 11: avisos y puntos fuertes (claves de [NotasModelo]) que se muestran en las listas. */
    val notas: List<String> = emptyList(),
    /** Corrección 11: idioma que se fija en los modelos multilingües que lo admiten (Canary, Nemotron). */
    val idioma: String = "es",
    /**
     * Corrección 14, huellas de voz: se suma al umbral de agrupamiento (cada modelo tiene su escala de distancias; 0 =
     * la de CAM++, con la que se ajustaron los preajustes).
     */
    val ajusteUmbral: Float = 0f,
    /** Corrección 14, segmentación de hablantes y modelos de paquete: archivo del modelo dentro de su carpeta. */
    val archivoPrincipal: String = "",
    /** Corrección 14, modelos de lenguaje: contexto máximo con el que se exportó (0 = sin límite propio). */
    val contextoMax: Int = 0,
    /** Corrección 14, modelos de lenguaje: trae borrador para la decodificación especulativa (MTP, Gemma 4). */
    val mtp: Boolean = false,
    /** Corrección 14, modelos de lenguaje: texto que se añade a la instrucción de sistema (p. ej. «/no_think» en Qwen3). */
    val sistemaExtra: String = "",
    /**
     * Corrección 15, modelos de lenguaje: variables para la plantilla de chat del modelo (p. ej. `enable_thinking: false`
     * en Granite 4.2, que si no razona antes de responder y agota la salida del resumen).
     */
    val plantilla: Map<String, Boolean> = emptyMap(),
    /** Corrección 15, modelos de lenguaje: el archivo solo funciona bien en la CPU (Qwen3.5 en Android): no se prueba la GPU. */
    val soloCpu: Boolean = false,
) {
    val esWhisper: Boolean get() = motor == MOTOR_WHISPER
    /** Modelo de sherpa-onnx para transcribir archivos (lo usa [com.vozclara.app.motores.asr.MotorParakeetLocal]). */
    val esSherpa: Boolean get() = motor in MOTORES_SHERPA
    /** Se guarda en una carpeta `<id>/` (varios archivos o paquete descomprimido). */
    val multiarchivo: Boolean get() = archivos.isNotEmpty() || paquete != null
    /** Corrección 11: modelos que solo sirven para el texto en vivo (en streaming). */
    val esVivo: Boolean get() = motor in MOTORES_VIVO
    /** Corrección 14: modelo de segmentación de hablantes (en la lista `hablantes`; el resto son huellas de voz). */
    val esSegmentacion: Boolean get() = motor == MOTOR_SEGMENTACION

    companion object {
        const val MOTOR_WHISPER = "whisper"
        const val MOTOR_PARAKEET = "parakeet"
        const val MOTOR_NEMO_CTC = "nemo_ctc"
        /** Transductor en streaming de sherpa-onnx (Kroko, Nemotron 3.5). */
        const val MOTOR_STREAMING = "streaming"
        // Corrección 11: más motores de sherpa-onnx para archivos y dos motores propios para el vivo.
        const val MOTOR_CANARY = "canary"
        const val MOTOR_MOONSHINE = "moonshine"
        const val MOTOR_QWEN3 = "qwen3"
        const val MOTOR_OMNILINGUAL = "omnilingual"
        /** Vosk (Kaldi, librería vosk-android), en streaming. */
        const val MOTOR_VOSK = "vosk"
        /** Moonshine en streaming (librería de Moonshine AI). */
        const val MOTOR_MOONSHINE_VIVO = "moonshine_vivo"
        /** Corrección 14: segmentación de hablantes (pyannote 3.0 va dentro de la app; Reverb se descarga). */
        const val MOTOR_SEGMENTACION = "segmentacion"
        val MOTORES_SHERPA = setOf(MOTOR_PARAKEET, MOTOR_NEMO_CTC, MOTOR_CANARY, MOTOR_MOONSHINE, MOTOR_QWEN3, MOTOR_OMNILINGUAL)
        val MOTORES_VIVO = setOf(MOTOR_STREAMING, MOTOR_VOSK, MOTOR_MOONSHINE_VIVO)
    }
}

/** Paquete comprimido de un modelo: [carpeta] es la carpeta raíz dentro del paquete (se quita al descomprimir). */
@Serializable
data class PaqueteModelo(val url: String, val sha256: String, val formato: String, val carpeta: String = "") {
    companion object {
        const val TAR_BZ2 = "tar.bz2"
        const val ZIP = "zip"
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
        huellas(catalogo).let { h -> h.firstOrNull { it.predeterminado } ?: h.firstOrNull() }

    /** Corrección 14: huellas de voz y segmentaciones descargables de la lista `hablantes`. */
    fun huellas(catalogo: Catalogo): List<ModeloWhisper> = catalogo.hablantes.filter { !it.esSegmentacion }
    fun segmentaciones(catalogo: Catalogo): List<ModeloWhisper> = catalogo.hablantes.filter { it.esSegmentacion }

    /** Modelo de lenguaje predeterminado (Gemma 4 E2B). */
    fun llmPredeterminado(catalogo: Catalogo): ModeloWhisper? = catalogo.llm.firstOrNull { it.predeterminado } ?: catalogo.llm.firstOrNull()

    fun predeterminado(catalogo: Catalogo): ModeloWhisper =
        catalogo.whisper.firstOrNull { it.predeterminado } ?: catalogo.whisper.first()
}
