package com.vozclara.app.busqueda

import java.text.Normalizer
import java.util.Locale

/** Texto con los tramos que coinciden (para resaltarlos). */
data class Fragmento(val texto: String, val rangos: List<IntRange>)

/**
 * Lógica pura de la búsqueda global (con tests): consulta FTS4 a partir de lo escrito, y fragmento con las
 * coincidencias resaltadas. Sin acentos ni mayúsculas, como el tokenizador unicode61 de los índices.
 */
object LogicaBusqueda {
    private val SEPARADORES = Regex("[^\\p{L}\\p{N}]+")
    private val MARCAS = Regex("\\p{Mn}+")
    const val MAX_TERMINOS = 8

    /** Una letra sin acento y en minúscula (misma longitud que el original, para que los rangos cuadren). */
    private fun plano(c: Char): Char {
        if (c.code < 128) return c.lowercaseChar()
        val n = Normalizer.normalize(c.toString(), Normalizer.Form.NFD).replace(MARCAS, "")
        return (n.firstOrNull() ?: c).lowercaseChar()
    }

    /** El texto sin acentos y en minúsculas, carácter a carácter (misma longitud). */
    fun normalizar(s: String): String = buildString(s.length) { s.forEach { append(plano(it)) } }

    /** Palabras buscadas (sin acentos, sin repetir, como mucho [MAX_TERMINOS]). */
    fun terminos(texto: String): List<String> =
        normalizar(texto.trim()).lowercase(Locale.ROOT).split(SEPARADORES).filter { it.isNotEmpty() }.distinct().take(MAX_TERMINOS)

    /**
     * Consulta FTS4: cada palabra como prefijo (`presupuest*`) y todas a la vez (Y implícito). Las palabras solo tienen
     * letras y números, así que no pueden formar operadores ni romper la sintaxis. null si no hay nada que buscar.
     */
    fun consulta(texto: String): String? = terminos(texto).takeIf { it.isNotEmpty() }?.joinToString(" ") { "$it*" }

    /** Tramos de [texto] donde empieza una palabra que comienza por alguno de los [terminos]. */
    fun rangos(texto: String, terminos: List<String>): List<IntRange> {
        if (terminos.isEmpty()) return emptyList()
        val n = normalizar(texto)
        val res = ArrayList<IntRange>()
        var i = 0
        while (i < n.length) {
            val inicioPalabra = n[i].isLetterOrDigit() && (i == 0 || !n[i - 1].isLetterOrDigit())
            if (inicioPalabra) {
                val t = terminos.filter { n.startsWith(it, i) }.maxByOrNull { it.length }
                if (t != null) { res += i until i + t.length; i += t.length; continue }
            }
            i++
        }
        return res
    }

    /**
     * Trozo de unos [ancho] caracteres alrededor de la primera coincidencia (empezando en una palabra), con «…» si se
     * recorta, y los rangos resaltados ya desplazados.
     */
    fun fragmento(texto: String, terminos: List<String>, ancho: Int = 140): Fragmento {
        val limpio = texto.replace(Regex("\\s+"), " ").trim()
        val todos = rangos(limpio, terminos)
        if (limpio.length <= ancho) return Fragmento(limpio, todos)
        val primero = todos.firstOrNull()?.first ?: 0
        var desde = (primero - ancho / 3).coerceAtLeast(0)
        if (desde > 0) desde = limpio.indexOf(' ', desde).takeIf { it in 0 until primero }?.plus(1) ?: primero
        var hasta = (desde + ancho).coerceAtMost(limpio.length)
        if (hasta < limpio.length) hasta = limpio.lastIndexOf(' ', hasta).takeIf { it > primero } ?: hasta
        val prefijo = if (desde > 0) "…" else ""
        val sufijo = if (hasta < limpio.length) "…" else ""
        val desplazamiento = prefijo.length - desde
        val visibles = todos.filter { it.first >= desde && it.last < hasta }
            .map { (it.first + desplazamiento)..(it.last + desplazamiento) }
        return Fragmento(prefijo + limpio.substring(desde, hasta) + sufijo, visibles)
    }
}
