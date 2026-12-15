package com.vozclara.app.motores.asr.vivo

import android.content.res.AssetManager
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import kotlin.math.log10

/** Probabilidad de voz por ventanas de [VENTANA] muestras a 16 kHz (32 ms). */
interface DetectorVoz {
    fun probabilidad(ventana: FloatArray): Float
    fun liberar() {}

    companion object {
        const val VENTANA = 512
        const val FRECUENCIA = 16_000
    }
}

/** Silero VAD (sherpa-onnx, modelo en `assets/vad/silero_vad.onnx`). Con estado: una instancia por sesión. */
class VadSilero(assets: AssetManager) : DetectorVoz {
    private val vad = Vad(
        assets,
        VadModelConfig(
            sileroVadModelConfig = SileroVadModelConfig(model = MODELO, windowSize = DetectorVoz.VENTANA),
            sampleRate = DetectorVoz.FRECUENCIA,
            numThreads = 1,
        ),
    )

    /**
     * Silero v5 (el del APK) necesita cada ventana precedida de las últimas [CONTEXTO] muestras de la anterior
     * (576 en total a 16 kHz). `Vad.compute` no las añade: con solo 512 muestras la probabilidad sale casi siempre
     * baja y nunca se detecta voz (fallo de la fase 07 en el móvil).
     */
    private val contexto = FloatArray(CONTEXTO)
    private val entrada = FloatArray(CONTEXTO + DetectorVoz.VENTANA)

    override fun probabilidad(ventana: FloatArray): Float {
        val n = minOf(ventana.size, DetectorVoz.VENTANA)
        System.arraycopy(contexto, 0, entrada, 0, CONTEXTO)
        System.arraycopy(ventana, 0, entrada, CONTEXTO, n)
        val p = vad.compute(if (n == DetectorVoz.VENTANA) entrada else entrada.copyOf(CONTEXTO + n))
        if (n >= CONTEXTO) System.arraycopy(ventana, n - CONTEXTO, contexto, 0, CONTEXTO)
        return p
    }

    override fun liberar() = vad.release()

    companion object {
        const val MODELO = "vad/silero_vad.onnx"
        /** Muestras de contexto de Silero v5 a 16 kHz (`window_overlap_` en sherpa-onnx). */
        const val CONTEXTO = 64
    }
}

/**
 * Respaldo si Silero no se puede cargar: energía frente a un suelo de ruido adaptativo
 * (sube despacio y baja deprisa). Más de 9 dB sobre el suelo ≈ voz.
 */
class VadEnergia : DetectorVoz {
    private var suelo = -60f

    override fun probabilidad(ventana: FloatArray): Float {
        var s = 0.0
        for (x in ventana) s += x * x
        val db = 10f * log10((s / ventana.size).toFloat().coerceAtLeast(1e-10f))
        suelo = if (db < suelo) suelo + (db - suelo) * 0.3f else suelo + (db - suelo) * 0.005f
        suelo = suelo.coerceIn(-90f, -25f)
        return ((db - suelo - 6f) / 6f).coerceIn(0f, 1f)
    }
}
