package com.vozclara.app.motores.asr.vivo

import com.vozclara.app.motores.asr.SegmentoAsr
import kotlinx.serialization.Serializable

/** Latencia de la transcripción en vivo (Avanzado). */
@Serializable
enum class LatenciaVivo {
    /** Texto provisional cada segundo y tramos cortos. */
    BAJA,
    /** Texto provisional cada 2 s. */
    NORMAL,
    /** Sin texto provisional, tramos largos y codificador completo: más preciso y menos CPU, pero tarda más. */
    ESTABLE,
}

/** Motor elegido para la transcripción en vivo (lo resuelve [SelectorVivo] antes de grabar). */
@Serializable
data class ConfigVivo(
    /** `whisper_local`, `sherpa_streaming` o el id del proveedor de nube. */
    val motor: String,
    /** Modelo local o de streaming del proveedor. */
    val modelo: String,
    val latencia: LatenciaVivo = LatenciaVivo.NORMAL,
    val vocabulario: String = "",
    val hilos: Int = 4,
    /** Nombre legible para la interfaz («Local · Rápido», «Deepgram»). */
    val etiqueta: String = "",
    /** Modelo de archivos (Parakeet) con el que se repasa cada frase del modelo en streaming; null = sin repaso. */
    val repaso: String? = null,
)

/** Lo que el motor en vivo cuenta a la sesión (se llama desde hilos del motor). */
interface OyenteVivo {
    fun texto(t: TextoVivo)
    /** Error que detiene la transcripción en vivo (la grabación sigue). [clave] se traduce con strings.xml. */
    fun error(clave: String, detalle: String = "")
}

/**
 * Transcripción en vivo (docs/02_ARQUITECTURA.md, `MotorTranscripcionVivo`). Recibe PCM mono a 16 kHz
 * mientras se graba y va contando el texto provisional y el confirmado.
 */
interface MotorTranscripcionVivo {
    /** Prepara el motor (carga el modelo o conecta). Bloqueante: llamar fuera del hilo de captura. */
    fun iniciar(oyente: OyenteVivo)
    /** PCM mono 16 kHz en [-1, 1]. No debe bloquear. */
    fun enviar(pcm: FloatArray, n: Int)
    /** Termina lo pendiente (con tope de espera) y devuelve los segmentos confirmados. */
    fun terminar(maxEsperaMs: Long): List<SegmentoAsr>
    /** Corta sin esperar (la grabación se descartó). */
    fun cancelar()
    /** Audio enviado hasta ahora (para el contador de uso de la nube). */
    val audioEnviadoMs: Long
}
