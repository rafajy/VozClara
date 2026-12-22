package com.vozclara.app.motores.asr.vivo

import com.k2fsa.sherpa.onnx.EndpointConfig
import com.k2fsa.sherpa.onnx.EndpointRule
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineStream
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import com.vozclara.app.motores.asr.MotorWhisperLocal
import com.vozclara.app.motores.asr.TextoParakeet
import java.io.File

/**
 * Transcripción en vivo con un transductor en streaming de sherpa-onnx: Kroko español (corrección 10) y Nemotron 3.5
 * Streaming (corrección 11, multilingüe: se fija el idioma). El texto sale palabra a palabra (provisional) y cada frase
 * se confirma cuando el modelo detecta una pausa (reglas de fin de frase de sherpa-onnx). El repaso con Parakeet lo hace
 * [MotorVivoFrases].
 *
 * Medido en el PC (80 frases de FLEURS en español, 17 min seguidos): Kroko 5,3 % de errores por palabra a 26× tiempo
 * real con 2 hilos; con el repaso de Parakeet, 4,4 %. Nemotron 3.5 (560 ms): 6,2 % a 3,8× con 4 hilos.
 */
class MotorVivoSherpa(
    private val carpeta: File,
    config: ConfigVivo,
    repaso: RepasoVivo?,
    /** Idioma para los modelos multilingües (Nemotron); null = no se fija. */
    private val idioma: String? = null,
    /** Kroko va de sobra con 2 hilos; Nemotron (0,6 B) necesita 4. */
    override val maxHilos: Int = 2,
) : MotorVivoFrases(config, repaso, "sherpa") {
    private var reconocedor: OnlineRecognizer? = null
    private var flujo: OnlineStream? = null
    /** Muestra en la que empezó la frase en curso. */
    private var inicioFrase = 0L

    override fun cargar(hilos: Int) {
        fun archivo(vararg nombres: String) = nombres.map { File(carpeta, it) }.firstOrNull { it.isFile }?.path
            ?: throw IllegalStateException(MotorWhisperLocal.MODELO_NO_CARGA)
        val r = OnlineRecognizer(
            null,
            OnlineRecognizerConfig(
                featConfig = FeatureConfig(sampleRate = DetectorVoz.FRECUENCIA, featureDim = 80, dither = 0f),
                modelConfig = OnlineModelConfig(
                    transducer = OnlineTransducerModelConfig(
                        encoder = archivo("encoder.int8.onnx", "encoder.onnx"),
                        decoder = archivo("decoder.int8.onnx", "decoder.onnx"),
                        joiner = archivo("joiner.int8.onnx", "joiner.onnx"),
                    ),
                    tokens = archivo("tokens.txt"),
                    numThreads = hilos,
                ),
                endpointConfig = EndpointConfig(
                    // Sin voz: se corta tras 2,4 s de silencio; con voz, tras [silencioFin] de pausa; como mucho, frases de 20 s.
                    rule1 = EndpointRule(false, 2.4f, 0f),
                    rule2 = EndpointRule(true, silencioFin(), 0f),
                    rule3 = EndpointRule(false, 0f, 20f),
                ),
                enableEndpoint = true,
                decodingMethod = "greedy_search",
            ),
        )
        reconocedor = r
        flujo = r.createStream().also { s -> idioma?.let { runCatching { s.setOption("language", it) } } }
    }

    override fun alimentar(b: FloatArray) {
        val s = flujo ?: return
        s.acceptWaveform(b, DetectorVoz.FRECUENCIA)
        decodificar()
        if (reconocedor?.isEndpoint(s) == true) cerrarFrase()
    }

    override fun acabar() {
        flujo?.inputFinished()
        decodificar()
        cerrarFrase()
    }

    override fun liberarModelo() {
        flujo?.release(); flujo = null
        reconocedor?.release(); reconocedor = null
    }

    private fun decodificar() {
        val r = reconocedor ?: return
        val s = flujo ?: return
        while (r.isReady(s)) r.decode(s)
        parcial(r.getResult(s).text)
    }

    /** Confirma la frase en curso (si tiene texto) y empieza otra. */
    private fun cerrarFrase() {
        val r = reconocedor ?: return
        val s = flujo ?: return
        val res = r.getResult(s)
        val inicioMs = inicioFrase * 1000 / DetectorVoz.FRECUENCIA
        val finMs = procesadas * 1000 / DetectorVoz.FRECUENCIA
        val palabras = TextoParakeet.palabras(res.tokens, res.timestamps, FloatArray(0), inicioMs, finMs)
        frase(res.text, palabras, inicioMs, finMs)
        r.reset(s)
        inicioFrase = procesadas
    }

    companion object {
        /** Motor de [ConfigVivo] para todos los modelos locales que dan el texto por frases (sherpa, Vosk, Moonshine). */
        const val ID = "sherpa_streaming"
    }
}
