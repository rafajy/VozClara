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
    // En el PC el modelo se abre por ruta (AssetsNativos); en Android, desde los assets.
    private val rutaArchivo = com.vozclara.app.comun.AssetsNativos.ruta(assets, MODELO)
    private val vad = Vad(
        if (rutaArchivo != null) null else assets,
        VadModelConfig(
            sileroVadModelConfig = SileroVadModelConfig(model = rutaArchivo ?: MODELO, windowSize = DetectorVoz.VENTANA),
            sampleRate = DetectorVoz.FRECUENCIA,
            numThreads = 1,
        ),
    )

    /**
     * Ventanas de 512 muestras tal cual: sherpa-onnx añade el contexto de Silero internamente (pasarle 576 hace que el
     * modelo rechace la entrada; comprobado en el móvil en la fase 09). Con sherpa-onnx 2.0.4 y este modelo, monologo.wav
     * da voz en el 99 % de las ventanas en el PC.
     */
    override fun probabilidad(ventana: FloatArray): Float =
        vad.compute(if (ventana.size == DetectorVoz.VENTANA) ventana else ventana.copyOf(DetectorVoz.VENTANA))

    override fun liberar() = vad.release()

    companion object {
        const val MODELO = "vad/silero_vad.onnx"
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
