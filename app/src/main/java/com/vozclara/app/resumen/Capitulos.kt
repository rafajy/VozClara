package com.vozclara.app.resumen

/** Un capítulo del índice automático: dónde empieza y su título. */
data class Capitulo(val inicioMs: Long, val titulo: String)

/**
 * Capítulos automáticos (bloque 3): se leen de un resumen de tipo [TipoResumen.CAPITULOS], que el modelo escribe como
 * lista «- [mm:ss] Título». Se aceptan variantes frecuentes (sin corchetes, numeradas, con guion o dos puntos tras
 * la marca, en negrita). Lógica pura, con tests.
 */
object Capitulos {
    private val linea = Regex("""^\s*(?:[-*•]|\d{1,2}[.)])?\s*\**\s*\[?(\d{1,3}:\d{2}(?::\d{2})?)]?\**\s*[-–—:·.]?\s*(.+?)\s*$""")
    /** Variante con la marca al final: «- Título [mm:ss]» o «- Título (mm:ss)». */
    private val alFinal = Regex("""^\s*(?:[-*•]|\d{1,2}[.)])?\s*\**(.+?)\**\s*[-–—:·]?\s*[\[(](\d{1,3}:\d{2}(?::\d{2})?)[\])]\**\s*$""")

    /** Capítulos de [md] en orden de tiempo, sin repetir marca; los posteriores a [duracionMs] (si se da) se descartan. */
    fun leer(md: String, duracionMs: Long? = null): List<Capitulo> =
        md.lineSequence().mapNotNull { l ->
            val (marca, texto) = linea.matchEntire(l)?.let { it.groupValues[1] to it.groupValues[2] }
                ?: alFinal.matchEntire(l)?.let { it.groupValues[2] to it.groupValues[1] }
                ?: return@mapNotNull null
            val ms = Prompts.leerMarca(marca) ?: return@mapNotNull null
            val titulo = texto.trim().trim('*', '_').trim()
            if (titulo.isEmpty()) null else Capitulo(ms, titulo)
        }
            .filter { duracionMs == null || duracionMs <= 0 || it.inicioMs <= duracionMs }
            .distinctBy { it.inicioMs }
            .sortedBy { it.inicioMs }
            .toList()

    /** Índice del capítulo en curso en [posicionMs] (−1 si es antes del primero). */
    fun actual(capitulos: List<Capitulo>, posicionMs: Long): Int = capitulos.indexOfLast { it.inicioMs <= posicionMs }
}
