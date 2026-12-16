package com.vozclara.app.motores.mejora

import android.content.Context
import com.k2fsa.sherpa.onnx.OfflineSpeechDenoiser
import com.k2fsa.sherpa.onnx.OfflineSpeechDenoiserConfig
import com.k2fsa.sherpa.onnx.OfflineSpeechDenoiserDpdfNetModelConfig
import com.k2fsa.sherpa.onnx.OfflineSpeechDenoiserGtcrnModelConfig
import com.k2fsa.sherpa.onnx.OfflineSpeechDenoiserModelConfig
import com.vozclara.app.motores.modelos.GestorModelos
import com.vozclara.nativo.Remuestreador
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Modelo de mejora de voz por IA (sherpa-onnx, docs/05_MODELOS_IA.md §2). El valor es el del parámetro «Modelo» de la
 * herramienta (0 = automático: el mejor que haya en el móvil).
 */
enum class ModeloMejora(val idCatalogo: String?) {
    AUTOMATICO(null), LIGERO(null), CALIDAD("dpdfnet2"), ALTA_FIDELIDAD("dpdfnet2-48k-hr");

    companion object {
        fun de(v: Float): ModeloMejora = entries.getOrElse(v.toInt()) { AUTOMATICO }
    }
}

/** Una red de mejora de voz cargada; procesa trozos mono a la frecuencia del audio. Llamar a [close] al terminar. */
class RedMejora(private val red: OfflineSpeechDenoiser, val modelo: ModeloMejora) : AutoCloseable {
    /**
     * Devuelve [x] mejorado, con la misma longitud y frecuencia [fs] y sin desfase (comprobado en el PC con sherpa-onnx
     * 2.0.4: retardo 0). La red recorta el final al último marco completo, así que se rellena con 0,1 s de ceros.
     */
    fun procesar(x: FloatArray, fs: Int): FloatArray {
        val relleno = x.copyOf(x.size + fs / 10)
        val r = red.run(relleno, fs)
        var y = r.samples
        if (r.sampleRate != fs) {
            Remuestreador(r.sampleRate, fs).use { rs -> y = rs.procesar(y) + rs.terminar() }
        }
        return FloatArray(x.size) { y.getOrElse(it) { 0f } }
    }

    override fun close() = red.release()
}

/**
 * Mejora de voz por IA: GTCRN (ligero, 0,5 MB, incluido en la app) y DPDFNet 2 de 16 o 48 kHz (descargables desde
 * el catálogo). Si el modelo pedido no está descargado se usa el mejor disponible.
 */
@Singleton
class MotorMejoraVoz @Inject constructor(
    @ApplicationContext private val contexto: Context,
    private val modelos: GestorModelos,
) {
    /** GTCRN copiado de assets a `files/modelos/mejora` (sherpa-onnx lee el modelo de una ruta). */
    private fun archivoGtcrn(): File {
        val f = File(contexto.filesDir, "modelos/mejora/$GTCRN")
        if (!f.isFile || f.length() == 0L) {
            f.parentFile?.mkdirs()
            val tmp = File(f.parentFile, "$GTCRN.tmp")
            contexto.assets.open("modelos/$GTCRN").use { i -> tmp.outputStream().use { o -> i.copyTo(o) } }
            tmp.renameTo(f)
        }
        return f
    }

    fun instalado(m: ModeloMejora): Boolean = m.idCatalogo?.let { modelos.instalado(it) } ?: true

    /** Modelo que se usará de verdad para [pedido]. */
    fun resolver(pedido: ModeloMejora): ModeloMejora = when {
        pedido == ModeloMejora.AUTOMATICO -> listOf(ModeloMejora.CALIDAD, ModeloMejora.ALTA_FIDELIDAD).firstOrNull { instalado(it) } ?: ModeloMejora.LIGERO
        instalado(pedido) -> pedido
        else -> resolver(ModeloMejora.AUTOMATICO)
    }

    /** Carga la red. [limiteDb]: atenuación máxima del fondo (solo DPDFNet; 0 = sin límite). */
    fun cargar(pedido: ModeloMejora, limiteDb: Float, hilos: Int = 4): RedMejora {
        val m = resolver(pedido)
        val config = when (m) {
            ModeloMejora.CALIDAD, ModeloMejora.ALTA_FIDELIDAD -> OfflineSpeechDenoiserModelConfig(
                dpdfnet = OfflineSpeechDenoiserDpdfNetModelConfig(modelos.archivo(m.idCatalogo!!).path, limiteDb.coerceAtLeast(0f)),
                numThreads = hilos,
            )
            else -> OfflineSpeechDenoiserModelConfig(gtcrn = OfflineSpeechDenoiserGtcrnModelConfig(archivoGtcrn().path), numThreads = hilos)
        }
        return RedMejora(OfflineSpeechDenoiser(null, OfflineSpeechDenoiserConfig(config)), m)
    }

    companion object {
        const val GTCRN = "gtcrn_simple.onnx"
    }
}
