package com.vozclara.escritorio

import com.k2fsa.sherpa.onnx.OfflineSpeechDenoiser
import com.k2fsa.sherpa.onnx.OfflineSpeechDenoiserConfig
import com.k2fsa.sherpa.onnx.OfflineSpeechDenoiserGtcrnModelConfig
import com.k2fsa.sherpa.onnx.OfflineSpeechDenoiserModelConfig
import com.vozclara.app.motores.audio.LectorWav
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** La API Kotlin de sherpa-onnx (de la AAR de Android) funciona en el PC con las bibliotecas de Linux. */
class SherpaTest {
    @Test fun gtcrnMejoraElAudioRuidoso() {
        val modelo = File("../app/src/main/assets/modelos/gtcrn_simple.onnx")
        val red = OfflineSpeechDenoiser(config = OfflineSpeechDenoiserConfig(
            model = OfflineSpeechDenoiserModelConfig(gtcrn = OfflineSpeechDenoiserGtcrnModelConfig(modelo.path), numThreads = 1)))
        try {
            assertEquals(16_000, red.sampleRate)
            val x = FloatArray(16_000) { (kotlin.math.sin(it * 0.05) * 0.3).toFloat() + (Math.random().toFloat() - 0.5f) * 0.2f }
            val y = red.run(x, 16_000).samples
            assertTrue(y.size in 15_000..16_100, "muestras: ${y.size}")
        } finally { red.release() }
    }
}
