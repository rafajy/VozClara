package com.vozclara.app.motores.asr

import com.vozclara.app.motores.laboratorio.LogicaLaboratorio
import java.util.Locale

/**
 * Corrección 16: transcripción fusionada de varios modelos (votación por palabras, como ROVER).
 *
 * 1. Las palabras de cada modelo se alinean con una red de huecos: se parte del modelo base (el elegido o el más
 *    preciso) y cada modelo siguiente se alinea con la red por distancia de edición (una palabra encaja en un hueco
 *    si coincide, sin tildes ni mayúsculas, con alguna de las que ya tiene; si no, sustituye, o se abre un hueco nuevo).
 * 2. En cada hueco gana la palabra con más votos; «nada» también vota (un modelo que no la dijo). Empate: la del
 *    modelo de más peso (precisión).
 * 3. Si gana una palabra en otro idioma (casi siempre inglés: Whisper a veces traduce) y otro modelo dijo otra cosa en
 *    ese hueco, se queda la mejor de las otras; si otro modelo no dijo nada ahí, se quita.
 *
 * Las palabras se comparan sin tildes ni puntuación; se escribe la grafía (tildes) que más modelos dieron, con la
 * puntuación y las mayúsculas del modelo de más peso que la escribió así.
 */
object FusionTranscripciones {

    /** Palabra escrita y el índice de la palabra del modelo base tras la que va (−1: antes de la primera). */
    data class Ficha(val texto: String, val base: Int)

    /** Fusiona textos completos. [pesos] uno por texto; el primero es el modelo base. */
    fun fusionarTextos(textos: List<String>, pesos: List<Float>): String =
        capitalizar(fusionar(textos.map { fichas(it) }, pesos).map { it.texto }).joinToString(" ")

    /**
     * Fusiona por fichas. [hipotesis][0] es el modelo base: el resultado conserva, para cada palabra, a qué palabra del
     * base sigue (para devolverla a su segmento).
     */
    fun fusionar(hipotesis: List<List<String>>, pesos: List<Float>): List<Ficha> {
        require(hipotesis.size == pesos.size)
        if (hipotesis.isEmpty()) return emptyList()
        val n = hipotesis.size
        // Red: cada hueco guarda, por modelo, su palabra (o null) y el índice del base al que pertenece.
        val red = ArrayList<Hueco>()
        hipotesis[0].forEachIndexed { i, p -> red += Hueco(arrayOfNulls<String>(n).also { it[0] = p }, i) }
        for (s in 1 until n) alinear(red, hipotesis[s], s, n)
        val salida = ArrayList<Ficha>()
        for (h in red) votar(h, pesos)?.let { salida += Ficha(it, h.base) }
        return salida
    }

    /**
     * Fusiona segmentos con tiempos: el resultado tiene los segmentos del modelo [base] (mismos tiempos) con el texto
     * fusionado. Se trabaja por ventanas de ≈[ventanaMs] para que la alineación no crezca con la duración: las
     * palabras de los otros modelos entran en la ventana según su tiempo (el de la palabra si lo traen; si no, repartido
     * dentro de su segmento).
     */
    fun fusionarSegmentos(
        base: List<SegmentoAsr>, pesoBase: Float, otros: List<Pair<List<SegmentoAsr>, Float>>, ventanaMs: Long = 30_000L,
    ): List<SegmentoAsr> {
        if (base.isEmpty() || otros.isEmpty()) return base
        val pesos = listOf(pesoBase) + otros.map { it.second }
        val tiemposOtros = otros.map { (segs, _) -> fichasConTiempo(segs) }
        val salida = ArrayList<SegmentoAsr>(base.size)
        var i = 0
        while (i < base.size) {
            // Ventana: segmentos del base hasta sumar ≈ ventanaMs.
            var j = i
            while (j < base.size && (j == i || base[j].finMs - base[i].inicioMs <= ventanaMs)) j++
            val grupo = base.subList(i, j)
            val desde = if (i == 0) Long.MIN_VALUE else grupo.first().inicioMs
            val hasta = if (j == base.size) Long.MAX_VALUE else base[j].inicioMs
            // Fichas del base con su segmento.
            val fichasBase = ArrayList<String>(); val segDe = ArrayList<Int>()
            grupo.forEachIndexed { k, s -> fichas(s.texto).forEach { fichasBase += it; segDe += k } }
            val hip = listOf(fichasBase) + tiemposOtros.map { t -> t.filter { it.second in desde until hasta }.map { it.first } }
            val fusion = fusionar(hip, pesos)
            val porSegmento = Array(grupo.size) { ArrayList<String>() }
            for (f in fusion) {
                val k = if (segDe.isEmpty()) 0 else segDe[f.base.coerceIn(0, segDe.size - 1)]
                porSegmento[k] += f.texto
            }
            grupo.forEachIndexed { k, s ->
                val texto = porSegmento[k].joinToString(" ")
                if (texto.isBlank()) return@forEachIndexed
                // Las palabras con tiempo solo valen si el texto no cambió (los hablantes las usan para partir segmentos).
                val igual = texto == fichas(s.texto).joinToString(" ")
                salida += s.copy(texto = texto, palabras = if (igual) s.palabras else emptyList())
            }
            i = j
        }
        // Mayúscula tras punto también entre segmentos.
        val capit = capitalizar(salida.flatMap { s -> fichas(s.texto) })
        var k = 0
        return salida.map { s ->
            val nf = fichas(s.texto).size
            val t = capit.subList(k, k + nf).joinToString(" "); k += nf
            if (t == s.texto) s else s.copy(texto = t)
        }
    }

    // ── Detalles ──

    private class Hueco(val palabras: Array<String?>, val base: Int)

    /** Fichas escritas de un texto (las que solo son puntuación se pegan a la anterior). */
    fun fichas(t: String): List<String> {
        val r = ArrayList<String>()
        for (p in t.trim().split(Regex("\\s+"))) {
            if (p.isEmpty()) continue
            if (clave(p).isEmpty() && r.isNotEmpty()) r[r.size - 1] = r.last() + p else if (clave(p).isNotEmpty()) r += p
        }
        return r
    }

    /** Letras y cifras en minúscula, con tildes (para elegir cómo se escribe la palabra ganadora). */
    private fun grafia(p: String): String = p.lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }

    /** Forma de comparar: minúsculas, sin tildes ni puntuación. */
    fun clave(p: String): String = LogicaLaboratorio.palabras(p).joinToString("")

    private fun fichasConTiempo(segs: List<SegmentoAsr>): List<Pair<String, Long>> = segs.flatMap { s ->
        val conTiempo = s.palabras.filter { it.texto.isNotBlank() }
        val unidas = fichas(s.texto)
        if (conTiempo.isNotEmpty() && fichas(conTiempo.joinToString(" ") { it.texto.trim() }).size == unidas.size) {
            // Cada ficha con el centro de su palabra (whisper puede partir una palabra en varias piezas: se usa la ficha unida).
            val piezas = fichas(conTiempo.joinToString(" ") { it.texto.trim() })
            var idx = 0
            piezas.map { f ->
                val p = conTiempo.getOrElse(idx) { conTiempo.last() }; idx++
                f to (p.inicioMs + p.finMs) / 2
            }
        } else {
            val d = (s.finMs - s.inicioMs).coerceAtLeast(1)
            unidas.mapIndexed { k, f -> f to s.inicioMs + d * (2 * k + 1) / (2 * unidas.size.coerceAtLeast(1)) }
        }
    }

    /** Alinea [h] (modelo [s]) con la red por distancia de edición y la amplía. */
    private fun alinear(red: ArrayList<Hueco>, h: List<String>, s: Int, n: Int) {
        val m = red.size; val k = h.size
        if (k == 0) return
        val claves = red.map { hu -> hu.palabras.filterNotNull().map(::clave).toSet() }
        val ch = h.map(::clave)
        // Coste: encajar en un hueco con la misma palabra 0; sustituir 1; saltar hueco 1; hueco nuevo 1.
        val d = Array(m + 1) { IntArray(k + 1) }
        for (i in 0..m) d[i][0] = i
        for (j in 0..k) d[0][j] = j
        for (i in 1..m) for (j in 1..k) {
            val c = if (ch[j - 1] in claves[i - 1]) 0 else 1
            d[i][j] = minOf(d[i - 1][j - 1] + c, d[i - 1][j] + 1, d[i][j - 1] + 1)
        }
        // Camino de vuelta.
        val nueva = ArrayList<Hueco>(m + k)
        var i = m; var j = k
        while (i > 0 || j > 0) {
            when {
                i > 0 && j > 0 && d[i][j] == d[i - 1][j - 1] + (if (ch[j - 1] in claves[i - 1]) 0 else 1) -> {
                    red[i - 1].palabras[s] = h[j - 1]; nueva += red[i - 1]; i--; j--
                }
                i > 0 && d[i][j] == d[i - 1][j] + 1 -> { nueva += red[i - 1]; i-- }
                else -> {
                    // Hueco nuevo: pertenece a la palabra del base anterior.
                    val baseAnt = if (i > 0) red[i - 1].base else -1
                    nueva += Hueco(arrayOfNulls<String>(n).also { it[s] = h[j - 1] }, baseAnt); j--
                }
            }
        }
        nueva.reverse()
        red.clear(); red.addAll(nueva)
    }

    /**
     * Palabra ganadora del hueco (null si gana «nada»). Entre palabras, gana la que más modelos dicen y, con empate, la
     * de más peso. Entre una palabra y «nada» con los mismos votos, desempata el base (el modelo principal): así un
     * solo modelo extra no puede añadir palabras sueltas ni duplicarlas en las fronteras de ventana.
     */
    private fun votar(h: Hueco, pesos: List<Float>): String? {
        val n = h.palabras.size
        // Votos por clave: número de modelos + el peso como desempate (pesos de 0 a 1 por modelo, sumados / 1000).
        val votos = LinkedHashMap<String, Float>()
        val cuenta = HashMap<String, Int>()
        var nada = 0
        h.palabras.forEachIndexed { s, p ->
            if (p == null) nada++ else {
                val k = clave(p)
                votos.merge(k, 1f + pesos[s] / 1000f, Float::plus); cuenta.merge(k, 1, Int::plus)
            }
        }
        val orden = votos.entries.sortedByDescending { it.value }
        val primera = orden.firstOrNull() ?: return null
        val votosPrimera = cuenta.getValue(primera.key)
        if (nada > votosPrimera || (nada == votosPrimera && h.palabras[0] == null)) return null
        // Otro idioma: si no la dice la mayoría, gana otra palabra (en español) del hueco; si no la hay y algún modelo no
        // dijo nada, se quita. Los préstamos y nombres que dice la mayoría («web», «WhatsApp») se quedan.
        val elegida = if (esExtranjera(primera.key) && votosPrimera * 2 <= n) {
            orden.drop(1).firstOrNull { !esExtranjera(it.key) } ?: if (nada > 0) return null else primera
        } else primera
        // Forma escrita: la grafía (con tildes) que más modelos dieron; empate, la del de más peso. De ese, la puntuación.
        val votantes = h.palabras.withIndex().filter { (_, p) -> p != null && clave(p) == elegida.key }
        val grafia = votantes.groupBy { (_, p) -> grafia(p!!) }
            .maxByOrNull { (_, vs) -> vs.size + vs.maxOf { pesos[it.index] } / 1000f }!!.key
        return votantes.filter { (_, p) -> grafia(p!!) == grafia }.maxByOrNull { pesos[it.index] }!!.value
    }

    /**
     * ¿Palabra en otro idioma (inglés)? Lista de palabras inglesas frecuentes que no existen en español, más rasgos que
     * el español no tiene («th», «sh», «ck», «w», «-ing», «-tion»). Una palabra así solo se cambia o se quita si no
     * la dice la mayoría de los modelos: los préstamos («show», «web») que dicen casi todos se quedan.
     */
    fun esExtranjera(clave: String): Boolean {
        val c = clave.lowercase(Locale.ROOT)
        if (c in INGLES) return true
        if (c.length < 3 || c.any { it.isDigit() }) return false
        return RASGOS.containsMatchIn(c)
    }

    private val RASGOS = Regex("th|sh|ck|w|ing$|tion$|ght")

    // Sin las que también son españolas o casi («id», «so», «can», «he», «has», «me», «no», «a», «come», «son», «okay»).
    private val INGLES = setOf(
        "the", "and", "you", "your", "is", "are", "was", "were", "of", "to", "it", "its", "that", "what", "this", "these",
        "those", "for", "but", "be", "been", "have", "had", "do", "does", "did", "dont", "not", "we", "they", "she",
        "him", "her", "his", "our", "their", "them", "my", "i", "im", "ive", "in", "on", "at", "by", "from", "or", "if",
        "just", "like", "know", "think", "about", "out", "up", "could", "would", "should", "will", "yeah", "yes", "right",
        "well", "good", "very", "really", "much", "more", "some", "any", "all", "time", "people", "because", "how", "who",
        "where", "when", "why", "which", "there", "then", "than", "now", "also", "only", "even", "after", "before",
        "into", "over", "thank", "thanks", "please", "sorry", "hello", "bye", "music", "applause", "laughter",
        "subtitles", "make", "get", "going", "say", "said", "see", "look", "want", "need", "new", "one", "two", "three",
        "first", "last", "next", "other", "same",
    )

    /** Mayúscula al principio y tras «.», «?» o «!» (al fusionar, la ficha que abre frase puede venir de otro modelo). */
    private fun capitalizar(f: List<String>): List<String> {
        var abre = true
        return f.map { t ->
            val r = if (abre) t.replaceFirstChar { c -> if (c.isLowerCase()) c.titlecase(Locale.ROOT) else c.toString() }
                .let { x -> if (x.startsWith("¿") || x.startsWith("¡")) x.take(1) + x.drop(1).replaceFirstChar { it.titlecase(Locale.ROOT) } else x }
            else t
            abre = t.endsWith(".") || t.endsWith("?") || t.endsWith("!")
            r
        }
    }
}
