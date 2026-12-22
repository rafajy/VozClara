package com.vozclara.app.motores.asr

import com.k2fsa.sherpa.onnx.OfflineCanaryModelConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineMoonshineModelConfig
import com.k2fsa.sherpa.onnx.OfflineNemoEncDecCtcModelConfig
import com.k2fsa.sherpa.onnx.OfflineOmnilingualAsrCtcModelConfig
import com.k2fsa.sherpa.onnx.OfflineQwen3AsrModelConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import com.vozclara.app.motores.modelos.ModeloWhisper
import java.io.File

/** Configuración de los modelos de archivos de sherpa-onnx (transcripción de grabaciones y repaso del vivo). */
object ConfigSherpa {
    /**
     * Configuración de sherpa-onnx según el motor del modelo. Corrección 10: el FastConformer CTC; corrección 11: Canary,
     * Moonshine, Qwen3-ASR, Omnilingual y los transductores con otros nombres de archivo (Nemotron Unified: sin «.int8»).
     */
    fun offline(dir: File, motor: String?, idioma: String, hilos: Int): OfflineModelConfig {
        fun f(vararg nombres: String): String = nombres.map { File(dir, it) }.firstOrNull { it.isFile }?.path ?: File(dir, nombres.first()).path
        val tokens = f("tokens.txt")
        return when (motor) {
            ModeloWhisper.MOTOR_NEMO_CTC -> OfflineModelConfig(
                nemo = OfflineNemoEncDecCtcModelConfig(model = f("model.int8.onnx", "model.onnx")), tokens = tokens, numThreads = hilos,
            )
            ModeloWhisper.MOTOR_CANARY -> OfflineModelConfig(
                canary = OfflineCanaryModelConfig(
                    encoder = f("encoder.int8.onnx"), decoder = f("decoder.int8.onnx"), srcLang = idioma, tgtLang = idioma, usePnc = true,
                ),
                tokens = tokens, numThreads = hilos,
            )
            ModeloWhisper.MOTOR_MOONSHINE -> OfflineModelConfig(
                moonshine = OfflineMoonshineModelConfig(encoder = f("encoder_model.ort"), mergedDecoder = f("decoder_model_merged.ort")),
                tokens = tokens, numThreads = hilos,
            )
            ModeloWhisper.MOTOR_QWEN3 -> OfflineModelConfig(
                qwen3Asr = OfflineQwen3AsrModelConfig(
                    convFrontend = f("conv_frontend.onnx"), encoder = f("encoder.int8.onnx"), decoder = f("decoder.int8.onnx"),
                    tokenizer = File(dir, "tokenizer").path,
                ),
                numThreads = hilos,
            )
            ModeloWhisper.MOTOR_OMNILINGUAL -> OfflineModelConfig(
                omnilingual = OfflineOmnilingualAsrCtcModelConfig(model = f("model.int8.onnx", "model.onnx")), tokens = tokens, numThreads = hilos,
            )
            else -> OfflineModelConfig(
                transducer = OfflineTransducerModelConfig(
                    encoder = f("encoder.int8.onnx", "encoder.onnx"),
                    decoder = f("decoder.int8.onnx", "decoder.onnx"),
                    joiner = f("joiner.int8.onnx", "joiner.onnx"),
                ),
                tokens = tokens, numThreads = hilos, modelType = "nemo_transducer",
            )
        }
    }
}
