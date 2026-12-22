package com.vozclara.app.motores.laboratorio

import java.text.Normalizer
import java.util.Locale
import kotlin.math.log10
import kotlin.random.Random

/**
 * Lógica pura del laboratorio de modelos (corrección 11, con tests): qué ventanas de una grabación tienen voz, elegir
 * una al azar sin silencios largos y comparar textos (error por palabra).
 */
object LogicaLaboratorio {
    /** Marcos de 100 ms. */
    const val MARCO_MS = 100

    /**
     * Voz por marco de [marco] muestras: energía por encima del ruido de fondo (percentil 20 + 10 dB) y de −50 dBFS.
     * Basta para evitar silencios y música baja; no distingue voz de ruido fuerte (no hace falta aquí).
     */
    fun vozPorMarco(pcm: FloatArray, marco: Int): BooleanArray = vozDesdeDb(energiaDb(pcm, marco))

    /** Energía (dBFS) de cada marco completo de [pcm]: permite analizar grabaciones largas por trozos. */
    fun energiaDb(pcm: FloatArray, marco: Int): DoubleArray = DoubleArray(pcm.size / marco) { k ->
        var s = 0.0
        for (i in k * marco until (k + 1) * marco) s += pcm[i] * pcm[i]
        10 * log10(s / marco + 1e-12)
    }

    /** Voz en los marcos cuya energía supera el ruido de fondo (percentil 20) en 10 dB, con suelo de −50 dBFS. */
    fun vozDesdeDb(db: DoubleArray): BooleanArray {
        val n = db.size
        if (n == 0) return BooleanArray(0)
        val ruido = db.sorted()[(n * 0.2).toInt().coerceIn(0, n - 1)]
        val umbral = maxOf(ruido + 10.0, -50.0)
        return BooleanArray(n) { db[it] >= umbral }
    }

    /**
     * Marco inicial de una ventana de [marcos] marcos elegida al azar entre las que tienen al menos [minVoz] de voz y
     * ningún silencio de más de [maxSilencio] marcos seguidos. Si ninguna cumple, la de más voz con el silencio más corto.
     * null si la grabación es más corta que la ventana.
     */
    fun elegirVentana(voz: BooleanArray, marcos: Int, maxSilencio: Int, minVoz: Float = 0.6f, rnd: Random = Random.Default): Int? {
        if (marcos <= 0 || voz.size < marcos) return null
        // Suma acumulada de voz para la fracción de cada ventana en O(1).
        val acum = IntArray(voz.size + 1)
        for (i in voz.indices) acum[i + 1] = acum[i] + if (voz[i]) 1 else 0
        // Silencio más largo de cada ventana: paso de 1 s (10 marcos) para no recorrer todo en grabaciones largas.
        val paso = 10
        val buenas = ArrayList<Int>()
        var mejor = 0; var mejorPuntos = Double.NEGATIVE_INFINITY
        var inicio = 0
        while (inicio + marcos <= voz.size) {
            val fraccion = (acum[inicio + marcos] - acum[inicio]).toFloat() / marcos
            var largo = 0; var actual = 0
            for (i in inicio until inicio + marcos) { if (voz[i]) actual = 0 else { actual++; if (actual > largo) largo = actual } }
            if (fraccion >= minVoz && largo <= maxSilencio) buenas += inicio
            val puntos = fraccion - largo.toDouble() / marcos
            if (puntos > mejorPuntos) { mejorPuntos = puntos; mejor = inicio }
            inicio += paso
        }
        return if (buenas.isNotEmpty()) buenas[rnd.nextInt(buenas.size)] else mejor
    }

    /** Palabras normalizadas para comparar: minúsculas, sin puntuación ni tildes (los modelos varían en eso). */
    fun palabras(t: String): List<String> {
        val sinTildes = Normalizer.normalize(t.lowercase(Locale.ROOT), Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")
        return sinTildes.replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim().split(' ').filter { it.isNotEmpty() }
    }

    /** Error por palabra de [hipotesis] frente a [referencia] (0–1+; distancia de edición entre palabras / palabras de la referencia). */
    fun wer(referencia: String, hipotesis: String): Float {
        val r = palabras(referencia); val h = palabras(hipotesis)
        if (r.isEmpty()) return if (h.isEmpty()) 0f else 1f
        var prev = IntArray(h.size + 1) { it }
        var cur = IntArray(h.size + 1)
        for (i in 1..r.size) {
            cur[0] = i
            for (j in 1..h.size) {
                val c = if (r[i - 1] == h[j - 1]) 0 else 1
                cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + c)
            }
            val t = prev; prev = cur; cur = t
        }
        return prev[h.size].toFloat() / r.size
    }

    /** Palabras de [t] que no aparecen en [referencia] (para ver de un vistazo las inventadas). */
    fun palabrasNuevas(referencia: String, t: String): List<String> {
        val ref = palabras(referencia).toSet()
        return palabras(t).filter { it !in ref }.distinct()
    }
}
