package com.vozclara.app.resumen

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle

/** Bloque de Markdown: título (nivel 1–3), viñeta (con sangría), número, cita, separador o párrafo. */
data class BloqueMd(val tipo: Tipo, val texto: String, val nivel: Int = 0, val numero: String = "") {
    enum class Tipo { TITULO, VINETA, NUMERO, CITA, SEPARADOR, PARRAFO }

    /** Texto sin sintaxis (para TXT/DOCX/PDF y copiar). */
    fun textoPlano(): String = when (tipo) {
        Tipo.VINETA -> "  ".repeat(nivel) + "• " + MarkdownResumen.sinFormato(texto)
        Tipo.NUMERO -> "  ".repeat(nivel) + "$numero " + MarkdownResumen.sinFormato(texto)
        Tipo.SEPARADOR -> "———"
        else -> MarkdownResumen.sinFormato(texto)
    }
}

/** Marca de tiempo encontrada en el texto ([inicio, fin) incluye los corchetes). */
data class MarcaMd(val inicio: Int, val fin: Int, val ms: Long)

/** Markdown sencillo de los resúmenes (lógica pura, con tests): bloques, negrita/cursiva y marcas [mm:ss] tocables. */
object MarkdownResumen {
    private val TITULO = Regex("^(#{1,6})\\s+(.*)$")
    private val VINETA = Regex("^(\\s*)[-*•+]\\s+(.*)$")
    private val NUMERO = Regex("^(\\s*)(\\d{1,3}[.)])\\s+(.*)$")
    private val MARCA = Regex("\\[(\\d{1,2}:\\d{2}(?::\\d{2})?)(?:\\s*[-–]\\s*\\d{1,2}:\\d{2}(?::\\d{2})?)?]")
    private val ESTILO = Regex("\\*\\*(.+?)\\*\\*|__(.+?)__|(?<![*\\w])\\*(?!\\s)(.+?)(?<!\\s)\\*(?![*\\w])|(?<![_\\w])_(?!\\s)(.+?)(?<!\\s)_(?![_\\w])")

    fun bloques(md: String): List<BloqueMd> {
        val res = ArrayList<BloqueMd>()
        val parrafo = StringBuilder()
        fun cerrar() { if (parrafo.isNotBlank()) res += BloqueMd(BloqueMd.Tipo.PARRAFO, parrafo.toString().trim()); parrafo.clear() }
        for (cruda in md.replace("\r", "").lines()) {
            val l = cruda.trimEnd()
            when {
                l.isBlank() -> cerrar()
                l.trim().matches(Regex("^([-*_])\\1{2,}$")) -> { cerrar(); res += BloqueMd(BloqueMd.Tipo.SEPARADOR, "") }
                TITULO.matches(l.trim()) -> { cerrar(); val m = TITULO.find(l.trim())!!; res += BloqueMd(BloqueMd.Tipo.TITULO, m.groupValues[2].trim().trimEnd('#').trim(), m.groupValues[1].length.coerceAtMost(3)) }
                VINETA.matches(l) -> { cerrar(); val m = VINETA.find(l)!!; res += BloqueMd(BloqueMd.Tipo.VINETA, m.groupValues[2], sangria(m.groupValues[1])) }
                NUMERO.matches(l) -> { cerrar(); val m = NUMERO.find(l)!!; res += BloqueMd(BloqueMd.Tipo.NUMERO, m.groupValues[3], sangria(m.groupValues[1]), m.groupValues[2]) }
                l.trimStart().startsWith(">") -> { cerrar(); res += BloqueMd(BloqueMd.Tipo.CITA, l.trimStart().removePrefix(">").trim()) }
                else -> { if (parrafo.isNotEmpty()) parrafo.append(' '); parrafo.append(l.trim()) }
            }
        }
        cerrar()
        return res
    }

    private fun sangria(espacios: String): Int = (espacios.replace("\t", "    ").length / 2).coerceAtMost(4)

    /** Marcas de tiempo [mm:ss] o [h:mm:ss] válidas (también la primera de un rango [mm:ss–mm:ss]). */
    fun marcas(t: String): List<MarcaMd> = MARCA.findAll(t).mapNotNull { m ->
        Prompts.leerMarca(m.groupValues[1])?.let { MarcaMd(m.range.first, m.range.last + 1, it) }
    }.toList()

    fun sinFormato(t: String): String = ESTILO.replace(t) { m -> m.groupValues.drop(1).first { it.isNotEmpty() } }.replace("`", "")

    /** Texto con negrita, cursiva y las marcas como enlaces que llaman a [alMarca]. */
    fun anotado(t: String, colorEnlace: Color, alMarca: (Long) -> Unit): AnnotatedString = buildAnnotatedString {
        var i = 0
        val estilos = ESTILO.findAll(t).toList()
        for (m in estilos) {
            if (m.range.first < i) continue
            conMarcas(t.substring(i, m.range.first), colorEnlace, alMarca)
            val negrita = m.groupValues[1].isNotEmpty() || m.groupValues[2].isNotEmpty()
            val interior = m.groupValues.drop(1).first { it.isNotEmpty() }
            withStyle(if (negrita) SpanStyle(fontWeight = FontWeight.Bold) else SpanStyle(fontStyle = FontStyle.Italic)) {
                conMarcas(interior, colorEnlace, alMarca)
            }
            i = m.range.last + 1
        }
        conMarcas(t.substring(i), colorEnlace, alMarca)
    }

    private fun AnnotatedString.Builder.conMarcas(t: String, color: Color, alMarca: (Long) -> Unit) {
        var i = 0
        for (m in marcas(t)) {
            append(t.substring(i, m.inicio).replace("`", ""))
            val estilo = TextLinkStyles(SpanStyle(color = color, fontWeight = FontWeight.SemiBold, textDecoration = TextDecoration.Underline))
            withLink(LinkAnnotation.Clickable("t${m.ms}", estilo) { alMarca(m.ms) }) { append(t.substring(m.inicio, m.fin)) }
            i = m.fin
        }
        append(t.substring(i).replace("`", ""))
    }
}
