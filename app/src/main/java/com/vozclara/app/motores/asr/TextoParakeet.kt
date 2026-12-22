package com.vozclara.app.motores.asr

/**
 * Lógica pura del motor Parakeet (bloque 4, con tests): tramos de voz a partir del VAD, palabras a partir de las fichas
 * de sherpa-onnx y segmentos (frases) a partir de las palabras.
 */
object TextoParakeet {
    /**
     * Tramos [inicio, fin) en muestras con voz, a partir de la probabilidad de voz de cada ventana de [ventana] muestras.
     * Une las pausas de menos de [silencioMinMs], descarta voz de menos de [vozMinMs], añade [margenMs] a cada lado y
     * parte los tramos de más de [maxMs] por la ventana menos «vocal» (probabilidad y luego energía [rms]) a partir de
     * [corteDesdeMs] (Parakeet transcribe mejor y con memoria acotada trozos de como mucho ≈25 s).
     */
    fun tramos(
        probs: FloatArray, rms: FloatArray, total: Int, ventana: Int = 512, fs: Int = 16_000, umbral: Float = 0.5f,
        silencioMinMs: Int = 500, vozMinMs: Int = 250, margenMs: Int = 200, maxMs: Int = 25_000, corteDesdeMs: Int = 12_000,
    ): List<Pair<Int, Int>> {
        val porMs = fs / 1000.0
        val v = probs.size
        // 1. Ventanas con voz → intervalos en ventanas.
        val brutos = ArrayList<IntArray>()
        var i = 0
        while (i < v) {
            if (probs[i] >= umbral) {
                var j = i
                while (j < v && probs[j] >= umbral) j++
                brutos += intArrayOf(i, j)
                i = j
            } else i++
        }
        // 2. Unir pausas cortas.
        val silMin = (silencioMinMs * porMs / ventana).toInt()
        val unidos = ArrayList<IntArray>()
        for (b in brutos) {
            val u = unidos.lastOrNull()
            if (u != null && b[0] - u[1] < silMin) u[1] = b[1] else unidos += b.copyOf()
        }
        // 3. Quitar voz muy corta, pasar a muestras con margen y partir los largos.
        val vozMin = (vozMinMs * porMs / ventana).toInt().coerceAtLeast(1)
        val margen = (margenMs * porMs).toInt()
        val maxVentanas = (maxMs * porMs / ventana).toInt().coerceAtLeast(2)
        val corteDesde = (corteDesdeMs * porMs / ventana).toInt().coerceIn(1, maxVentanas - 1)
        val res = ArrayList<Pair<Int, Int>>()
        for (u in unidos) {
            if (u[1] - u[0] < vozMin) continue
            var a = u[0]
            while (u[1] - a > maxVentanas) {
                var mejor = a + corteDesde; var puntuacion = Float.MAX_VALUE
                for (k in a + corteDesde until a + maxVentanas) {
                    val p = probs[k] + rms.getOrElse(k) { 0f }
                    if (p < puntuacion) { puntuacion = p; mejor = k }
                }
                res += a to mejor
                a = mejor
            }
            res += a to u[1]
        }
        // Ventanas → muestras; margen solo en los bordes reales (no en los cortes de un tramo largo) y sin solaparse.
        val muestras = ArrayList<Pair<Int, Int>>()
        for ((k, t) in res.withIndex()) {
            val contiguoAntes = k > 0 && res[k - 1].second == t.first
            val contiguoDespues = k + 1 < res.size && res[k + 1].first == t.second
            var a = t.first * ventana - if (contiguoAntes) 0 else margen
            val b = (t.second * ventana + if (contiguoDespues) 0 else margen).coerceAtMost(total)
            a = a.coerceAtLeast(muestras.lastOrNull()?.second ?: 0)
            if (b > a) muestras += a to b
        }
        return muestras
    }

    /**
     * Palabras a partir de las fichas de sherpa-onnx (una ficha que empieza por espacio empieza palabra; la puntuación
     * va pegada a la anterior). [inicios] y [duraciones] en segundos desde el principio del trozo; [desplazamientoMs]
     * es dónde empieza el trozo en el audio y [finTrozoMs] dónde acaba (ninguna palabra pasa de ahí).
     */
    fun palabras(
        fichas: Array<String>, inicios: FloatArray, duraciones: FloatArray, desplazamientoMs: Long, finTrozoMs: Long,
    ): List<PalabraAsr> {
        data class Bruta(val texto: StringBuilder, val inicio: Long, var fin: Long)
        val brutas = ArrayList<Bruta>()
        for (k in fichas.indices) {
            val f = fichas[k]
            if (f.isEmpty()) continue
            val ini = desplazamientoMs + ((inicios.getOrElse(k) { 0f }) * 1000).toLong()
            val dur = duraciones.getOrNull(k)?.takeIf { it > 0f }?.let { (it * 1000).toLong() } ?: DURACION_FICHA_MS
            val nueva = f.startsWith(" ") || brutas.isEmpty()
            if (nueva) brutas += Bruta(StringBuilder(if (f.startsWith(" ")) f else " $f"), ini, ini + dur)
            else brutas.last().let { it.texto.append(f); it.fin = maxOf(it.fin, ini + dur) }
        }
        return brutas.mapIndexed { k, b ->
            val siguiente = brutas.getOrNull(k + 1)?.inicio ?: finTrozoMs
            PalabraAsr(b.texto.toString(), b.inicio, b.fin.coerceAtMost(maxOf(b.inicio, siguiente)).coerceAtMost(maxOf(b.inicio, finTrozoMs)), 1f)
        }.filter { it.texto.isNotBlank() }
    }

    /**
     * Corrección 11: palabras de un texto sin tiempos (Canary, Moonshine, Qwen3) repartidas en [desdeMs, hastaMs] en
     * proporción a su longitud (más una base por palabra, para que las cortas no queden en 0 ms).
     */
    fun palabrasRepartidas(texto: String, desdeMs: Long, hastaMs: Long): List<PalabraAsr> {
        val ps = texto.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (ps.isEmpty()) return emptyList()
        val pesos = ps.map { it.length + 2 }
        val total = pesos.sum().toDouble()
        val dur = (hastaMs - desdeMs).coerceAtLeast(ps.size.toLong())
        var acum = 0
        return ps.mapIndexed { k, p ->
            val ini = desdeMs + (dur * acum / total).toLong()
            acum += pesos[k]
            PalabraAsr(" $p", ini, desdeMs + (dur * acum / total).toLong(), 1f)
        }
    }

    /**
     * Agrupa palabras en segmentos (frases): se corta tras un signo de fin de frase si el segmento ya dura
     * [minMs], ante una pausa de más de [pausaMs], tras una coma si pasa de [comaMs] y, como mucho, cada [maxMs].
     */
    fun segmentos(palabras: List<PalabraAsr>, minMs: Long = 1_500, pausaMs: Long = 1_200, comaMs: Long = 15_000, maxMs: Long = 30_000): List<List<PalabraAsr>> {
        val res = ArrayList<List<PalabraAsr>>()
        var actual = ArrayList<PalabraAsr>()
        for ((k, p) in palabras.withIndex()) {
            actual += p
            val dura = p.finMs - actual.first().inicioMs
            val t = p.texto.trimEnd()
            val siguiente = palabras.getOrNull(k + 1)
            val pausa = siguiente != null && siguiente.inicioMs - p.finMs > pausaMs
            val cortar = siguiente == null || pausa || dura >= maxMs ||
                (dura >= minMs && (t.endsWith(".") || t.endsWith("?") || t.endsWith("!") || t.endsWith("…"))) ||
                (dura >= comaMs && (t.endsWith(",") || t.endsWith(";") || t.endsWith(":")))
            if (cortar) { res += actual; actual = ArrayList() }
        }
        if (actual.isNotEmpty()) res += actual
        return res
    }

    /** Duración de una ficha si sherpa-onnx no la da (80 ms, el paso del codificador de Parakeet). */
    const val DURACION_FICHA_MS = 80L
}
