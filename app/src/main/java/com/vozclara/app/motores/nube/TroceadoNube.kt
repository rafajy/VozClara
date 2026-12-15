package com.vozclara.app.motores.nube

import com.vozclara.app.motores.asr.SegmentoAsr

/**
 * Trozo que se envía a un proveedor: [desdeMs, hastaMs) del audio. Del resultado solo se conservan los segmentos
 * cuyo centro cae en [conservarDesdeMs, conservarHastaMs): así el solape de 1 s no duplica texto.
 */
data class TrozoNube(val desdeMs: Long, val hastaMs: Long, val conservarDesdeMs: Long, val conservarHastaMs: Long) {
    val duracionMs get() = hastaMs - desdeMs
}

/** Troceado por silencios para los límites de tamaño/duración de cada proveedor (lógica pura, con tests). */
object TroceadoNube {
    const val VENTANA_MS = 100L
    const val SOLAPE_MS = 1_000L
    /** Se busca el silencio en los últimos 30 s antes del máximo. */
    const val BUSQUEDA_MS = 30_000L

    /**
     * Planifica los trozos de [desdeMs, hastaMs). [energia] tiene la energía media de cada ventana de 100 ms del audio
     * completo (índice = ms / 100). Si en la zona de búsqueda hay un silencio claro (≤ 10 % de la energía mediana),
     * se corta en él sin solape; si no, se corta en el máximo con 1 s de solape.
     */
    fun planificar(desdeMs: Long, hastaMs: Long, maxMs: Long, energia: FloatArray, conservarDesdeMs: Long = desdeMs): List<TrozoNube> {
        val maximo = maxMs.coerceAtLeast(10_000)
        // Trozos cortos (p. ej. tras un 413): la búsqueda del silencio se limita a la última cuarta parte.
        val busqueda = minOf(BUSQUEDA_MS, maximo / 4)
        val res = ArrayList<TrozoNube>()
        val mediana = energia.sorted().let { if (it.isEmpty()) 0f else it[it.size / 2] }
        val umbral = mediana * 0.1f
        var inicio = desdeMs
        var conservarDesde = conservarDesdeMs
        while (hastaMs - inicio > maximo) {
            val a = inicio + maximo - busqueda
            val b = inicio + maximo
            val (corte, energiaCorte) = masSilencioso(a, b, energia)
            if (energiaCorte <= umbral) {
                res += TrozoNube(inicio, corte, conservarDesde, corte)
                inicio = corte
                conservarDesde = corte
            } else {
                val frontera = b - SOLAPE_MS / 2
                res += TrozoNube(inicio, b, conservarDesde, frontera)
                inicio = b - SOLAPE_MS
                conservarDesde = frontera
            }
        }
        res += TrozoNube(inicio, hastaMs, conservarDesde, hastaMs)
        return res
    }

    /** Centro (ms) de las 3 ventanas seguidas con menos energía entre [a, b) y esa energía media. */
    private fun masSilencioso(a: Long, b: Long, energia: FloatArray): Pair<Long, Float> {
        var mejor = b; var minimo = Float.MAX_VALUE
        var i = (a / VENTANA_MS).toInt()
        val fin = (b / VENTANA_MS).toInt() - 2
        while (i <= fin) {
            if (i + 2 >= energia.size) break
            val e = (energia[i] + energia[i + 1] + energia[i + 2]) / 3f
            if (e < minimo) { minimo = e; mejor = (i + 1) * VENTANA_MS + VENTANA_MS / 2 }
            i++
        }
        return mejor to minimo
    }

    /**
     * Pasa los segmentos de un trozo a tiempo absoluto y quita lo que pertenece a los trozos vecinos (solape).
     * Con marcas por palabra se conservan solo las palabras cuyo centro cae en la zona propia (y se rehace el texto);
     * sin ellas, se decide por el centro del segmento.
     */
    fun ajustar(trozo: TrozoNube, segmentos: List<SegmentoAsr>): List<SegmentoAsr> = segmentos.mapNotNull { s ->
        fun abs(ms: Long) = (ms + trozo.desdeMs).coerceIn(trozo.desdeMs, trozo.hastaMs)
        fun propio(a: Long, b: Long) = (a + b) / 2 in trozo.conservarDesdeMs until trozo.conservarHastaMs
        if (s.palabras.isNotEmpty()) {
            val todas = s.palabras.map { p -> p.copy(inicioMs = abs(p.inicioMs), finMs = abs(p.finMs)) }
            val palabras = todas.filter { propio(it.inicioMs, it.finMs) }
            if (palabras.isEmpty()) return@mapNotNull null
            val texto = if (palabras.size == todas.size) s.texto else com.vozclara.app.motores.asr.TextoAsr.unir(palabras)
            return@mapNotNull s.copy(inicioMs = palabras.first().inicioMs, finMs = palabras.maxOf { it.finMs }, texto = texto, palabras = palabras)
        }
        val ini = abs(s.inicioMs)
        val fin = abs(s.finMs).coerceAtLeast(ini)
        if (!propio(ini, fin)) null else s.copy(inicioMs = ini, finMs = fin)
    }
}
