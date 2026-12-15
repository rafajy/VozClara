package com.vozclara.app.motores.asr.vivo

/** Tramo de voz detectado: PCM mono 16 kHz que empieza en [inicioMs] (tiempo de la grabación). [serie] lo identifica. */
class TramoVoz(val serie: Long, val inicioMs: Long, val pcm: FloatArray) {
    val duracionMs: Long get() = pcm.size * 1000L / DetectorVoz.FRECUENCIA
}

/**
 * Corta el audio en tramos de voz a partir de la probabilidad por ventana (lógica pura, con tests).
 * - Empieza un tramo cuando la probabilidad supera [umbral] (con [prerrolloMs] de audio anterior).
 * - Lo cierra tras [silencioFinMs] por debajo del umbral, si tiene al menos [minVozMs] de voz.
 * - Si dura más de [maxTramoMs] lo corta en la ventana menos probable de los últimos [busquedaCorteMs]
 *   y sigue con el resto (habla continua sin pausas).
 */
class SegmentadorVoz(
    private val umbral: Float = 0.5f,
    private val silencioFinMs: Long = 500,
    private val minVozMs: Long = 250,
    private val maxTramoMs: Long = 20_000,
    private val prerrolloMs: Long = 200,
    private val busquedaCorteMs: Long = 3_000,
) {
    private val v = DetectorVoz.VENTANA
    private val msVentana = v * 1000L / DetectorVoz.FRECUENCIA
    private val prerrollo = ArrayDeque<FloatArray>()
    private val actual = ArrayList<FloatArray>()
    private val probs = ArrayList<Float>()
    private var inicioActualMs = 0L
    private var vozMs = 0L
    private var silencioMs = 0L
    private var ventanas = 0L
    private var serie = 0L

    /** true si hay un tramo abierto (alguien está hablando). */
    val enVoz: Boolean get() = actual.isNotEmpty()

    /** Serie del tramo abierto (o del siguiente). */
    val serieActual: Long get() = serie

    /** Procesa una ventana de [DetectorVoz.VENTANA] muestras con su probabilidad. Devuelve el tramo cerrado, si lo hay. */
    fun procesar(ventana: FloatArray, prob: Float): TramoVoz? {
        val t = ventanas * msVentana
        ventanas++
        if (actual.isEmpty()) {
            if (prob >= umbral) {
                inicioActualMs = t - prerrollo.size * msVentana
                actual.addAll(prerrollo); repeat(prerrollo.size) { probs += 0f }
                prerrollo.clear()
                actual += ventana; probs += prob
                vozMs = msVentana; silencioMs = 0
            } else {
                prerrollo.addLast(ventana)
                while (prerrollo.size * msVentana > prerrolloMs) prerrollo.removeFirst()
            }
            return null
        }
        actual += ventana; probs += prob
        if (prob >= umbral) { vozMs += msVentana; silencioMs = 0 } else silencioMs += msVentana
        if (silencioMs >= silencioFinMs) {
            val tramo = if (vozMs >= minVozMs) cerrar(actual.size - (silencioMs / msVentana).toInt() + 2) else null
            if (tramo == null) descartar()
            return tramo
        }
        if (actual.size * msVentana >= maxTramoMs) {
            val buscar = (busquedaCorteMs / msVentana).toInt().coerceAtMost(actual.size - 1)
            var corte = actual.size
            var minimo = Float.MAX_VALUE
            for (i in actual.size - buscar until actual.size) if (probs[i] < minimo) { minimo = probs[i]; corte = i + 1 }
            return cerrar(corte, seguir = true)
        }
        return null
    }

    /** Copia del tramo abierto (para el texto provisional), o null si no hay voz. */
    fun instantanea(): TramoVoz? = if (actual.isEmpty()) null else TramoVoz(serie, inicioActualMs, unir(actual))

    /** Al terminar: devuelve el tramo abierto si tiene voz suficiente. */
    fun vaciar(): TramoVoz? {
        if (actual.isEmpty()) return null
        val tramo = if (vozMs >= minVozMs) cerrar(actual.size) else null
        if (tramo == null) descartar()
        return tramo
    }

    /** Cierra el tramo con las primeras [n] ventanas; si [seguir], el resto abre el tramo siguiente. */
    private fun cerrar(n: Int, seguir: Boolean = false): TramoVoz {
        val k = n.coerceIn(1, actual.size)
        val tramo = TramoVoz(serie++, inicioActualMs, unir(actual.subList(0, k)))
        if (seguir && k < actual.size) {
            val resto = ArrayList(actual.subList(k, actual.size)); val restoP = ArrayList(probs.subList(k, probs.size))
            inicioActualMs += k * msVentana
            actual.clear(); probs.clear(); actual.addAll(resto); probs.addAll(restoP)
            vozMs = restoP.count { it >= umbral } * msVentana; silencioMs = 0
        } else {
            descartar()
        }
        return tramo
    }

    private fun descartar() {
        actual.clear(); probs.clear(); vozMs = 0; silencioMs = 0; prerrollo.clear()
    }

    private fun unir(l: List<FloatArray>): FloatArray {
        val r = FloatArray(l.sumOf { it.size }); var p = 0
        for (a in l) { System.arraycopy(a, 0, r, p, a.size); p += a.size }
        return r
    }
}
