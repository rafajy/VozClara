package com.vozclara.app.motores.mejora

import android.content.Context
import com.k2fsa.sherpa.onnx.OfflineSpeechDenoiser
import com.k2fsa.sherpa.onnx.OfflineSpeechDenoiserConfig
import com.k2fsa.sherpa.onnx.OfflineSpeechDenoiserDpdfNetModelConfig
import com.k2fsa.sherpa.onnx.OfflineSpeechDenoiserGtcrnModelConfig
import com.k2fsa.sherpa.onnx.OfflineSpeechDenoiserModelConfig
import com.vozclara.app.motores.modelos.GestorModelos
import com.vozclara.nativo.MejoraIa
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

/**
 * Lo que ejecuta la red: recibe audio a [fs] y devuelve el mejorado a [frecuencia] (la del modelo). Corrección 9: o el
 * `OfflineSpeechDenoiser` de sherpa-onnx o DPDFNet en C++ con los pesos compartidos entre varias redes.
 */
interface NucleoMejora : AutoCloseable {
    val frecuencia: Int
    fun correr(x: FloatArray, fs: Int): FloatArray
}

private class NucleoSherpa(private val red: OfflineSpeechDenoiser) : NucleoMejora {
    override val frecuencia: Int get() = red.sampleRate
    override fun correr(x: FloatArray, fs: Int): FloatArray = red.run(x, fs).samples
    override fun close() = red.release()
}

/** Redes DPDFNet en C++ que comparten los pesos; se liberan al cerrar la última. */
private class RedesNativas(val mejora: Long, private var abiertas: Int) {
    val frecuencia = MejoraIa.frecuencia(mejora)
    @Synchronized fun soltar() { if (--abiertas == 0) MejoraIa.liberar(mejora) }
}

private class NucleoNativo(private val redes: RedesNativas, private val indice: Int, private val limiteDb: Float) : NucleoMejora {
    override val frecuencia: Int get() = redes.frecuencia
    private var cerrado = false
    override fun correr(x: FloatArray, fs: Int): FloatArray {
        val entrada = if (fs == frecuencia) x else Remuestreador(fs, frecuencia).use { rs -> rs.procesar(x) + rs.terminar() }
        return MejoraIa.procesar(redes.mejora, indice, entrada, limiteDb) ?: throw IllegalStateException("DPDFNet nativo")
    }
    override fun close() { if (!cerrado) { cerrado = true; redes.soltar() } }
}

/**
 * Una red de mejora de voz cargada; procesa trozos mono a la frecuencia del audio. Llamar a [close] al terminar.
 * [suelo]: ganancia mínima de la banda alta en [BandaCompleta] (la del límite de atenuación; 0 = sin límite).
 */
class RedMejora(private val red: NucleoMejora, val modelo: ModeloMejora, private val suelo: Float = 0f) : AutoCloseable {
    /** true si es DPDFNet en C++ con pesos compartidos (corrección 9). */
    val nativa: Boolean get() = red is NucleoNativo

    /**
     * Devuelve [x] mejorado, con la misma longitud y frecuencia [fs] y sin desfase (comprobado en el PC con sherpa-onnx
     * 2.0.4: retardo 0). La red recorta el final al último marco completo, así que se rellena con 0,1 s de ceros.
     * Bloque 7: si [fs] es mayor que la del modelo (48 kHz con un modelo de 16 kHz), la bajada se hace aquí, sin desfase,
     * y la banda alta del original se conserva con [BandaCompleta] (antes se perdía todo lo que había sobre ≈7,8 kHz).
     */
    fun procesar(x: FloatArray, fs: Int): FloatArray {
        val fm = red.frecuencia
        if (fm <= 0 || fs <= fm) return procesarDirecto(x, fs)
        val x16 = remuestrear(x, fs, fm)
        val e16 = correr(x16, fm)
        val mejorada = remuestrear(e16, fm, fs)
        val baja = remuestrear(x16, fm, fs)
        val alta = FloatArray(x.size) { x[it] - baja.getOrElse(it) { 0f } }
        return BandaCompleta.reconstruir(x, baja, mejorada, BandaCompleta.ganancias(x16, e16, alta, fs, fm, suelo), fs, fm)
    }

    /** Como antes del bloque 7: la red remuestrea a la frecuencia del modelo y la salida se lleva a [fs]. */
    private fun procesarDirecto(x: FloatArray, fs: Int): FloatArray {
        val relleno = x.copyOf(x.size + fs / 10)
        var y = red.correr(relleno, fs)
        val fm = red.frecuencia
        if (fm > 0 && fm != fs) y = remuestrear(y, fm, fs)
        return FloatArray(x.size) { y.getOrElse(it) { 0f } }
    }

    /** [x] (ya a la frecuencia del modelo [fm]) mejorado, con la misma longitud. */
    private fun correr(x: FloatArray, fm: Int): FloatArray {
        val y = red.correr(x.copyOf(x.size + fm / 10), fm)
        return FloatArray(x.size) { y.getOrElse(it) { 0f } }
    }

    private fun remuestrear(x: FloatArray, de: Int, a: Int): FloatArray =
        Remuestreador(de, a).use { rs -> rs.procesar(x) + rs.terminar() }

    override fun close() = red.close()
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
        // El límite de atenuación de DPDFNet vale también para la banda alta que se añade (bloque 7).
        val suelo = if (m == ModeloMejora.LIGERO || limiteDb <= 0f) 0f else Math.pow(10.0, -limiteDb / 20.0).toFloat()
        return RedMejora(NucleoSherpa(OfflineSpeechDenoiser(null, OfflineSpeechDenoiserConfig(config))), m, suelo)
    }

    /**
     * Corrección 9: [n] redes para trabajar a la vez. Con DPDFNet, en C++ y con los pesos compartidos, como mucho
     * [REDES_COMPARTIDAS] (en el móvil, 4 redes así rinden lo que 8 de sherpa-onnx, con la mitad de núcleos y de calor);
     * si no carga, o con GTCRN, [n] redes de sherpa-onnx como antes.
     */
    fun cargarVarias(pedido: ModeloMejora, limiteDb: Float, n: Int, hilos: Int = 1): List<RedMejora> {
        val m = resolver(pedido)
        if (m == ModeloMejora.CALIDAD || m == ModeloMejora.ALTA_FIDELIDAD) {
            val cuantas = n.coerceIn(1, REDES_COMPARTIDAS)
            val h = runCatching {
                // ONNX Runtime viene con sherpa-onnx; cargarlo antes de que la parte nativa lo abra.
                System.loadLibrary("onnxruntime")
                MejoraIa.crear(modelos.archivo(m.idCatalogo!!).path, cuantas)
            }.getOrDefault(0L)
            if (h != 0L) {
                val redes = RedesNativas(h, cuantas)
                if (redes.frecuencia > 0) {
                    val suelo = if (limiteDb <= 0f) 0f else Math.pow(10.0, -limiteDb / 20.0).toFloat()
                    return List(cuantas) { i -> RedMejora(NucleoNativo(redes, i, limiteDb.coerceAtLeast(0f)), m, suelo) }
                }
                MejoraIa.liberar(h)
            }
            android.util.Log.w("VozClaraTratar", "DPDFNet nativo no disponible: se usa sherpa-onnx")
        }
        val lista = ArrayList<RedMejora>()
        try {
            repeat(n.coerceAtLeast(1)) { lista += cargar(pedido, limiteDb, hilos) }
        } catch (e: Throwable) {
            lista.forEach { runCatching { it.close() } }
            throw e
        }
        return lista
    }

    companion object {
        const val GTCRN = "gtcrn_simple.onnx"

        /** Redes DPDFNet en C++ con pesos compartidos (banco de pruebas en el móvil, ANALISIS §9: 4 → RTF 0,081). */
        const val REDES_COMPARTIDAS = 4
    }
}
