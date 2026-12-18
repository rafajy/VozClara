package com.vozclara.app.motores.mejora

import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Bloque 7: banda completa con los modelos de mejora de 16 kHz (DPDFNet 2 y GTCRN) sobre audio de más frecuencia.
 *
 * Antes, el audio de 48 kHz se pasaba a 16 kHz, se mejoraba y se volvía a subir: todo lo que había por encima de
 * ≈7,8 kHz (sibilantes, «aire» de la voz) se perdía y el resultado sonaba apagado. Ahora la banda alta del original
 * (original − lo que el modelo ve, exactamente complementaria) se suma a la salida del modelo, atenuada trama a trama
 * con la menor de dos ganancias: la que el modelo aplicó entre 4 y 8 kHz y una de tipo Wiener con el piso de ruido de la
 * propia banda alta (mínimo de su energía en ±1,5 s). La segunda hace falta porque el siseo suele tener en los agudos
 * peor relación señal/ruido que entre 4 y 8 kHz. Medido en el PC (voz de espeak a 48 kHz con ruido blanco, DPDFNet 2):
 * la voz por encima de 8 kHz pasa de −20,8 dB a −5,4 dB y el ruido en esa banda no sube; con una voz sin agudos, la
 * banda añadida no mete siseo. Con ganancia 1, la reconstrucción de un modelo que no cambiara nada es el original exacto.
 */
object BandaCompleta {
    /** Muestras por trama a la frecuencia del modelo (10 ms a 16 kHz). */
    const val TRAMA = 160

    /** Fracción de la ganancia anterior que se conserva por trama cuando baja (sube al momento: no recorta ataques). */
    private const val CAIDA = 0.5f

    /** Tramas a cada lado para el mínimo de energía de la banda alta (1,5 s). */
    private const val VENTANA_PISO = 150

    /** Sobre-resta del piso de ruido en la ganancia de Wiener de la banda alta. */
    private const val SOBRE_RESTA = 2.0

    /**
     * Ganancia de la banda alta por trama de [TRAMA] muestras de la frecuencia del modelo: la menor entre la raíz del
     * cociente de energías entre 4 y 8 kHz de la salida del modelo [mejorada] y de su entrada [entrada] (las dos a la
     * frecuencia del modelo, alineadas) y la de Wiener de [alta] (banda alta del original a [fs]); al menos [suelo],
     * como mucho 1. Sube al momento y baja con suavidad (sin chasquidos al final de las sibilantes).
     */
    fun ganancias(entrada: FloatArray, mejorada: FloatArray, alta: FloatArray, fs: Int, fsModelo: Int, suelo: Float): FloatArray {
        val n = min(entrada.size, mejorada.size)
        val tramas = (n + TRAMA - 1) / TRAMA
        val ex = energiasAltas(entrada, n)
        val ee = energiasAltas(mejorada, n)
        val wiener = gananciaPiso(alta, TRAMA.toDouble() * fs / fsModelo, tramas)
        val g = FloatArray(tramas)
        val eps = 1e-9 * TRAMA
        val minimo = suelo.coerceIn(0f, 1f)
        var anterior = 1f
        for (k in 0 until tramas) {
            val modelo = sqrt((ee[k] + eps) / (ex[k] + eps)).toFloat()
            val bruta = min(modelo, wiener[k]).coerceIn(minimo, 1f)
            val s = if (bruta >= anterior) bruta else max(bruta, anterior * CAIDA + bruta * (1 - CAIDA))
            g[k] = s; anterior = s
        }
        return g
    }

    /**
     * Ganancia de Wiener por trama de [paso] muestras de [alta]: √(1 − β·N/E), con E la energía de la trama y N el piso
     * de ruido (mínimo de la energía suavizada en ±[VENTANA_PISO] tramas). [tramas] valores (1 si no hay banda alta).
     */
    internal fun gananciaPiso(alta: FloatArray, paso: Double, tramas: Int): FloatArray {
        val e = DoubleArray(tramas)
        // Paso fraccionario (p. ej. 220,5 muestras a 22.050 Hz): sin redondear, las tramas no se desplazan respecto al modelo.
        for (i in alta.indices) { val k = (i / paso).toInt(); if (k < tramas) e[k] += alta[i].toDouble() * alta[i] }
        val suave = DoubleArray(tramas) { k ->
            var s = 0.0; var c = 0
            for (j in k - 1..k + 1) if (j in 0 until tramas) { s += e[j]; c++ }
            s / c
        }
        // Mínimo en una ventana deslizante centrada (cola monótona: O(n)).
        val piso = DoubleArray(tramas)
        val cola = ArrayDeque<Int>()
        var siguiente = 0
        for (k in 0 until tramas) {
            while (siguiente < tramas && siguiente <= k + VENTANA_PISO) {
                while (cola.isNotEmpty() && suave[cola.last()] >= suave[siguiente]) cola.removeLast()
                cola.addLast(siguiente++)
            }
            while (cola.first() < k - VENTANA_PISO) cola.removeFirst()
            piso[k] = suave[cola.first()]
        }
        return FloatArray(tramas) { k ->
            if (e[k] <= 1e-20) 1f else sqrt((1 - SOBRE_RESTA * piso[k] / e[k]).coerceIn(0.0, 1.0)).toFloat()
        }
    }

    /** Energía por trama tras un paso alto de 4.º orden en 1/4 de la frecuencia de muestreo (4 kHz a 16 kHz). */
    private fun energiasAltas(x: FloatArray, n: Int): DoubleArray {
        val r = DoubleArray((n + TRAMA - 1) / TRAMA)
        // Butterworth de 2.º orden con w0 = π/2 (cos = 0, alfa = 1/√2), dos veces.
        val a0 = 1 + SQRT1_2
        val b0 = 0.5 / a0; val b1 = -1.0 / a0; val b2 = 0.5 / a0; val a2 = (1 - SQRT1_2) / a0
        var x1 = 0.0; var x2 = 0.0; var y1 = 0.0; var y2 = 0.0
        var z1 = 0.0; var z2 = 0.0; var w1 = 0.0; var w2 = 0.0
        for (i in 0 until n) {
            val xi = x[i].toDouble()
            val y = b0 * xi + b1 * x1 + b2 * x2 - a2 * y2
            x2 = x1; x1 = xi; y2 = y1; y1 = y
            val w = b0 * y + b1 * z1 + b2 * z2 - a2 * w2
            z2 = z1; z1 = y; w2 = w1; w1 = w
            r[i / TRAMA] += w * w
        }
        return r
    }

    /**
     * Salida a la frecuencia original [fs]: [mejorada] (salida del modelo subida a [fs]) + ([original] − [bajaOriginal])
     * × ganancia, con [bajaOriginal] = la entrada del modelo subida a [fs] por el mismo camino. La ganancia de cada trama
     * se interpola linealmente entre los centros de trama.
     */
    fun reconstruir(original: FloatArray, bajaOriginal: FloatArray, mejorada: FloatArray, g: FloatArray, fs: Int, fsModelo: Int): FloatArray {
        val paso = TRAMA.toDouble() * fs / fsModelo  // muestras de [fs] por trama
        return FloatArray(original.size) { i ->
            val alta = original[i] - bajaOriginal.getOrElse(i) { 0f }
            val ganancia = if (g.isEmpty()) 1f else {
                val pos = i / paso - 0.5
                val k = pos.toInt().coerceAtLeast(0)
                if (pos <= 0) g[0] else if (k >= g.size - 1) g[g.size - 1] else {
                    val u = (pos - k).toFloat()
                    g[k] + (g[k + 1] - g[k]) * u
                }
            }
            mejorada.getOrElse(i) { 0f } + alta * ganancia
        }
    }

    private const val SQRT1_2 = 0.7071067811865476
}
