package com.vozclara.app.exportar

import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import java.io.OutputStream

/** Estilos del PDF: tamaño en puntos, negrita y gris. */
enum class EstiloPdf(val puntos: Float, val negrita: Boolean = false, val gris: Boolean = false) {
    TITULO(18f, negrita = true),
    SUBTITULO(10f, gris = true),
    HABLANTE(11f, negrita = true),
    TEXTO(11f),
    PIE(8f, gris = true),
}

data class LineaPdf(val x: Float, val y: Float, val texto: String, val estilo: EstiloPdf)

data class PaginaPdf(val lineas: List<LineaPdf>)

/**
 * Maquetación del PDF sin Android (probada en tests): parte el texto en líneas que caben en el ancho, en páginas A4
 * con márgenes, sin dejar el nombre de un hablante solo al final de una página, y con «n / total» al pie.
 * [medir] da el ancho en puntos de un texto en un estilo.
 */
class MaquetadorPdf(
    private val medir: (String, EstiloPdf) -> Float,
    val ancho: Float = 595f,
    val alto: Float = 842f,
    private val margen: Float = 56f,
) {
    private fun interlinea(e: EstiloPdf) = e.puntos * 1.45f

    /** Líneas de [texto] que caben en el ancho útil (las palabras más largas que el ancho se cortan). */
    fun partir(texto: String, e: EstiloPdf): List<String> {
        val util = ancho - 2 * margen
        val res = ArrayList<String>()
        var linea = ""
        for (palabra0 in texto.split(' ').filter { it.isNotEmpty() }) {
            var palabra = palabra0
            while (medir(palabra, e) > util && palabra.length > 1) {
                if (linea.isNotEmpty()) { res += linea; linea = "" }
                var n = palabra.length - 1
                while (n > 1 && medir(palabra.substring(0, n), e) > util) n--
                res += palabra.substring(0, n); palabra = palabra.substring(n)
            }
            val prueba = if (linea.isEmpty()) palabra else "$linea $palabra"
            if (medir(prueba, e) <= util) linea = prueba else { res += linea; linea = palabra }
        }
        if (linea.isNotEmpty()) res += linea
        return res
    }

    fun maquetar(c: ContenidoExport, o: OpcionesExport): List<PaginaPdf> {
        val paginas = ArrayList<MutableList<LineaPdf>>()
        var actual = ArrayList<LineaPdf>()
        var y = margen
        val tope = alto - margen - 20f
        fun nueva() { paginas += actual; actual = ArrayList(); y = margen }
        fun poner(texto: String, e: EstiloPdf) {
            y += interlinea(e)
            if (y > tope && actual.isNotEmpty()) { nueva(); y += interlinea(e) }
            actual += LineaPdf(margen, y, texto, e)
        }
        partir(c.titulo, EstiloPdf.TITULO).forEach { poner(it, EstiloPdf.TITULO) }
        if (c.subtitulo.isNotEmpty()) partir(c.subtitulo, EstiloPdf.SUBTITULO).forEach { poner(it, EstiloPdf.SUBTITULO) }
        y += 8f
        val turnos = o.conHablantes && c.documento.conHablantes
        for (b in c.bloques(o)) {
            y += 6f
            val tiempo = if (o.conTiempos) Exportadores.tiempoCorto(b.inicioMs) else null
            if (turnos) {
                // El nombre no se queda solo al pie: si no cabe con una línea de texto, pasa a la página siguiente.
                if (y + interlinea(EstiloPdf.HABLANTE) + interlinea(EstiloPdf.TEXTO) > tope && actual.isNotEmpty()) nueva()
                poner(listOfNotNull(c.nombre(b), tiempo).joinToString("  ·  "), EstiloPdf.HABLANTE)
                partir(b.texto, EstiloPdf.TEXTO).forEach { poner(it, EstiloPdf.TEXTO) }
            } else {
                partir(listOfNotNull(tiempo?.let { "[$it]" }, b.texto).joinToString(" "), EstiloPdf.TEXTO).forEach { poner(it, EstiloPdf.TEXTO) }
            }
        }
        paginas += actual
        val total = paginas.size
        return paginas.mapIndexed { i, ls ->
            val pie = "${i + 1} / $total"
            PaginaPdf(ls + LineaPdf(ancho - margen - medir(pie, EstiloPdf.PIE), alto - margen / 2, pie, EstiloPdf.PIE))
        }
    }
}

/** Escribe el PDF con `android.graphics.pdf.PdfDocument` (fuente del sistema: admite cualquier carácter). */
object EscritorPdf {
    fun escribir(c: ContenidoExport, o: OpcionesExport, salida: OutputStream) {
        val pinceles = EstiloPdf.entries.associateWith { e ->
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = e.puntos
                typeface = Typeface.create(Typeface.SANS_SERIF, if (e.negrita) Typeface.BOLD else Typeface.NORMAL)
                color = if (e.gris) Color.rgb(0x66, 0x66, 0x66) else Color.BLACK
            }
        }
        val maquetador = MaquetadorPdf({ t, e -> pinceles.getValue(e).measureText(t) })
        val paginas = maquetador.maquetar(c, o)
        val doc = PdfDocument()
        try {
            paginas.forEachIndexed { i, p ->
                val pagina = doc.startPage(PdfDocument.PageInfo.Builder(maquetador.ancho.toInt(), maquetador.alto.toInt(), i + 1).create())
                p.lineas.forEach { l -> pagina.canvas.drawText(l.texto, l.x, l.y, pinceles.getValue(l.estilo)) }
                doc.finishPage(pagina)
            }
            doc.writeTo(salida)
        } finally {
            doc.close()
        }
    }
}
