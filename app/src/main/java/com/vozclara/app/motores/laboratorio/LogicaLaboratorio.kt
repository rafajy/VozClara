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

    // ── Corrección 14: laboratorio de hablantes ──

    /**
     * Discrepancia de hablantes (como el DER, sin margen en los cambios) de [hipotesis] frente a [referencia], por marcos
     * de [marcoMs] dentro de [desde, hasta): (voz sin hablante + hablante sin voz + hablante equivocado) / voz de la
     * referencia. Los nombres no tienen por qué coincidir: se empareja cada grupo de la hipótesis con el de la referencia
     * que más tiempo comparte (emparejamiento óptimo si son pocos, voraz si son muchos). Sin voz en la referencia, null.
     */
    fun discrepancia(
        referencia: List<TramoHablante>, hipotesis: List<TramoHablante>, desde: Long, hasta: Long, marcoMs: Long = 100,
        /** true con la referencia de la transcripción: sus segmentos incluyen las pausas, así que solo cuenta la confusión. */
        soloConfusion: Boolean = false,
    ): Float? {
        val n = ((hasta - desde) / marcoMs).toInt().coerceAtLeast(0)
        if (n == 0) return null
        fun etiquetas(t: List<TramoHablante>): Array<MutableSet<Int>> {
            val m = Array(n) { mutableSetOf<Int>() }
            for (x in t) {
                val a = ((x.inicioMs - desde) / marcoMs).toInt().coerceIn(0, n)
                val b = ((x.finMs - desde) / marcoMs).toInt().coerceIn(0, n)
                for (i in a until b) m[i] += x.hablante
            }
            return m
        }
        val r = etiquetas(referencia)
        val h = etiquetas(hipotesis)
        val total = r.sumOf { it.size }
        if (total == 0) return null
        val er = referencia.map { it.hablante }.distinct()
        val eh = hipotesis.map { it.hablante }.distinct()
        // Marcos compartidos por cada pareja (referencia, hipótesis).
        val comun = Array(er.size) { IntArray(eh.size) }
        for (i in 0 until n) for (a in r[i]) for (b in h[i]) comun[er.indexOf(a)][eh.indexOf(b)]++
        val emparejados = mejorEmparejamiento(comun)
        var fallo = 0; var falsa = 0; var minimo = 0
        for (i in 0 until n) {
            fallo += (r[i].size - h[i].size).coerceAtLeast(0)
            falsa += (h[i].size - r[i].size).coerceAtLeast(0)
            minimo += minOf(r[i].size, h[i].size)
        }
        if (soloConfusion) return if (minimo == 0) null else (minimo - emparejados).toFloat() / minimo
        return (fallo + falsa + (minimo - emparejados)).toFloat() / total
    }

    /** Suma máxima de una asignación uno a uno filas↔columnas (exhaustiva hasta 7, voraz por encima). */
    internal fun mejorEmparejamiento(m: Array<IntArray>): Int {
        if (m.isEmpty() || m[0].isEmpty()) return 0
        val filas = m.size; val cols = m[0].size
        if (minOf(filas, cols) <= 7 && maxOf(filas, cols) <= 8) {
            var mejor = 0
            fun probar(f: Int, usadas: Int, suma: Int) {
                if (f == filas) { mejor = maxOf(mejor, suma); return }
                probar(f + 1, usadas, suma)
                for (c in 0 until cols) if (usadas and (1 shl c) == 0) probar(f + 1, usadas or (1 shl c), suma + m[f][c])
            }
            probar(0, 0, 0)
            return mejor
        }
        val libresF = BooleanArray(filas) { true }; val libresC = BooleanArray(cols) { true }
        val pares = (0 until filas).flatMap { f -> (0 until cols).map { c -> Triple(f, c, m[f][c]) } }.sortedByDescending { it.third }
        var suma = 0
        for ((f, c, v) in pares) if (libresF[f] && libresC[c] && v > 0) { suma += v; libresF[f] = false; libresC[c] = false }
        return suma
    }

    // ── Corrección 14: laboratorio de resúmenes (medidas sin resumen de referencia) ──

    /**
     * Líneas seguidas de la transcripción que cubren [durMs] desde un inicio al azar (por sus [inicios] en ms); con
     * [durMs] ≤ 0 o una transcripción más corta, todas.
     */
    fun ventanaLineas(inicios: List<Long>, durMs: Long, rnd: Random = Random.Default): IntRange {
        if (inicios.isEmpty()) return IntRange.EMPTY
        if (durMs <= 0 || inicios.last() - inicios.first() <= durMs) return inicios.indices
        val maxInicio = inicios.last() - durMs
        val candidatos = inicios.indices.filter { inicios[it] <= maxInicio }
        val a = candidatos[rnd.nextInt(candidatos.size)]
        val b = inicios.indexOfLast { it < inicios[a] + durMs }.coerceAtLeast(a)
        return a..b
    }


    private val VACIAS = setOf(
        "para", "pero", "como", "porque", "cuando", "donde", "este", "esta", "esto", "estos", "estas", "ese", "esa", "eso",
        "esos", "esas", "aquel", "aquella", "que", "qué", "con", "sin", "sobre", "entre", "hasta", "desde", "hacia", "según",
        "también", "tambien", "muy", "más", "mas", "menos", "todo", "toda", "todos", "todas", "otro", "otra", "otros", "otras",
        "algo", "nada", "mucho", "mucha", "muchos", "muchas", "poco", "pues", "bueno", "vale", "entonces", "ahora", "aquí",
        "allí", "ahí", "porque", "había", "habia", "hay", "han", "has", "haber", "hemos", "estar", "estaba", "estamos", "están",
        "estan", "está", "son", "ser", "era", "eran", "fue", "fueron", "sido", "tiene", "tienen", "tener", "tenemos", "hace",
        "hacer", "hacen", "puede", "pueden", "poder", "decir", "dice", "dijo", "cosa", "cosas", "vamos", "voy", "van", "sus",
        "nos", "les", "los", "las", "una", "unos", "unas", "del", "por", "sea", "cada", "solo", "sólo", "ya", "así", "asi",
        "sí", "si", "no", "le", "lo", "la", "el", "de", "en", "y", "a", "o", "u", "un", "es", "se", "su", "mi", "tu", "yo",
        "él", "ella", "ellos", "ellas", "nosotros", "usted", "ustedes", "quien", "quién", "cual", "cuál", "mismo", "misma",
        "luego", "antes", "después", "despues", "siempre", "nunca", "bien", "mal", "creo", "sabes", "mira", "oye", "claro",
        "verdad", "tema", "parte", "forma", "manera", "caso", "vez", "veces", "tipo", "gente", "persona", "personas",
    )

    /** Palabras con contenido (4+ letras, sin las más frecuentes del español), en minúsculas y sin tildes. */
    fun palabrasContenido(t: String): List<String> = palabras(t).filter { it.length >= 4 && it !in vaciasNormalizadas }

    /** [palabras] ya quita las tildes: las palabras vacías se comparan igual. */
    private val vaciasNormalizadas: Set<String> by lazy { VACIAS.map { quitarTildes(it) }.toSet() }

    private fun quitarTildes(s: String): String = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")

    /** Raíz aproximada para comparar formas de una palabra (plural, género): sus 6 primeras letras. */
    private fun raiz(p: String) = p.take(6)

    /** Los [k] términos más repetidos de la transcripción (con al menos 2 apariciones). */
    fun terminosClave(transcripcion: String, k: Int = 20): List<String> =
        palabrasContenido(transcripcion).groupingBy { raiz(it) }.eachCount().filter { it.value >= 2 }
            .entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key }).take(k).map { it.key }

    /** Fracción de [terminos] (raíces) que aparecen en el resumen. */
    fun cobertura(terminos: List<String>, resumen: String): Float? {
        if (terminos.isEmpty()) return null
        val r = palabrasContenido(resumen).map { raiz(it) }.toSet()
        return terminos.count { it in r }.toFloat() / terminos.size
    }

    /**
     * Palabras con contenido del resumen que no aparecen en la transcripción (ni con la misma raíz): posibles
     * invenciones o palabras de relleno del modelo («reunión», «participantes»…). Se ordenan por frecuencia.
     */
    fun palabrasAjenas(transcripcion: String, resumen: String): List<String> {
        val t = palabrasContenido(transcripcion).map { raiz(it) }.toSet()
        return palabrasContenido(resumen).filter { raiz(it) !in t }.groupingBy { it }.eachCount()
            .entries.sortedByDescending { it.value }.map { it.key }
    }

    /** Fracción de palabras con contenido del resumen que no están en la transcripción (0 = todas salen del audio). */
    fun fraccionAjena(transcripcion: String, resumen: String): Float? {
        val r = palabrasContenido(resumen)
        if (r.isEmpty()) return null
        val t = palabrasContenido(transcripcion).map { raiz(it) }.toSet()
        return r.count { raiz(it) !in t }.toFloat() / r.size
    }

    /** Lee las notas de 1 a 10 que devuelve el modelo juez («fidelidad: 8», «Cobertura = 7/10»…). */
    fun notasJuez(texto: String): Map<String, Int> {
        val claves = mapOf("fidelidad" to "fidelidad", "cobertura" to "cobertura", "claridad" to "claridad", "global" to "global")
        val sinTildes = quitarTildes(texto.lowercase())
        return claves.mapNotNull { (k, nombre) ->
            Regex("""\b$k\b\W{0,6}(10|[0-9])(?:[.,][0-9])?\b""").find(sinTildes)?.groupValues?.get(1)?.toIntOrNull()?.let { nombre to it.coerceIn(0, 10) }
        }.toMap()
    }
}

/** Tramo de un hablante (laboratorio de hablantes). */
@kotlinx.serialization.Serializable
data class TramoHablante(val inicioMs: Long, val finMs: Long, val hablante: Int)
