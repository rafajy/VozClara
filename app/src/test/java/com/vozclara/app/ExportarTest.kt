package com.vozclara.app

import com.vozclara.app.datos.bd.Hablante
import com.vozclara.app.datos.bd.Segmento
import com.vozclara.app.exportar.ContenidoExport
import com.vozclara.app.exportar.EstiloPdf
import com.vozclara.app.exportar.Exportadores
import com.vozclara.app.exportar.MaquetadorPdf
import com.vozclara.app.exportar.OpcionesExport
import com.vozclara.app.texto.Documento
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory

class ExportarTest {
    private val ana = Hablante(id = 1, transcripcionId = 1, etiqueta = "H1", nombre = "Ana", colorArgb = 0)
    private val luis = Hablante(id = 2, transcripcionId = 1, etiqueta = "H2", nombre = "Luis <&>", colorArgb = 0)
    private val largo = "Esta es una frase bastante larga que no cabe en una sola línea de subtítulo y además dura más de siete segundos en total."
    private val doc = Documento(
        listOf(
            Segmento(1, 1, 0, 2_000, "Hola, buenos días.", 1),
            Segmento(2, 1, 2_100, 15_000, largo, 2),
            Segmento(3, 1, 15_200, 16_000, "Vale.", 1),
        ),
        listOf(ana, luis),
    )
    private val c = ContenidoExport("Reunión *lunes*", "15 dic 2026 · 0:16", doc, "Desconocido")

    @Test fun txtYMd() {
        val t = Exportadores.txt(c, OpcionesExport(conHablantes = true, conTiempos = true))
        assertTrue(t.startsWith("Reunión *lunes*\n15 dic 2026 · 0:16\n"))
        assertTrue(t.contains("[0:00] Ana: Hola, buenos días."))
        assertTrue(t.contains("[0:02] Luis <&>: Esta es"))
        val sin = Exportadores.txt(c, OpcionesExport(conHablantes = false))
        assertFalse(sin.contains("Ana:"))
        val md = Exportadores.md(c, OpcionesExport(conTiempos = true))
        assertTrue(md.startsWith("# Reunión \\*lunes\\*\n"))
        assertTrue(md.contains("**Ana** · `0:00`  \nHola, buenos días."))
    }

    @Test fun srtConTiemposYLongitudes() {
        val srt = Exportadores.srt(c, OpcionesExport())
        val bloques = srt.trim().split("\n\n")
        assertTrue(bloques.size >= 4)
        val re = Regex("""^(\d\d):(\d\d):(\d\d),(\d\d\d) --> (\d\d):(\d\d):(\d\d),(\d\d\d)$""")
        var finAnterior = -1L
        bloques.forEachIndexed { i, b ->
            val ls = b.split("\n")
            assertEquals((i + 1).toString(), ls[0])
            val m = re.find(ls[1]) ?: error("tiempo mal formado: ${ls[1]}")
            val g = m.groupValues.drop(1).map { it.toLong() }
            val ini = ((g[0] * 60 + g[1]) * 60 + g[2]) * 1000 + g[3]
            val fin = ((g[4] * 60 + g[5]) * 60 + g[6]) * 1000 + g[7]
            assertTrue("fin > inicio en $i", fin > ini)
            assertTrue("sin solape en $i", ini >= finAnterior)
            assertTrue("≤ 7 s en $i", fin - ini <= 7_000)
            finAnterior = fin
            val texto = ls.drop(2)
            assertTrue("≤ 2 líneas en $i", texto.size in 1..2)
        }
        assertTrue(srt.startsWith("1\n00:00:00,000 --> 00:00:02,000\nAna: Hola, buenos días.\n"))
        // Las líneas sin el nombre del hablante caben en 42 caracteres.
        val sinNombres = Exportadores.srt(c, OpcionesExport(conHablantes = false))
        sinNombres.trim().split("\n\n").forEach { b -> b.split("\n").drop(2).forEach { assertTrue(it, it.length <= 42) } }
        assertTrue(srt.contains("00:00:16,000"))
        // Con el nombre delante, la primera línea de cada turno tampoco pasa de 42 caracteres.
        bloques.forEach { b -> b.split("\n").drop(2).forEach { assertTrue(it, it.length <= 42) } }
    }

    @Test fun vtt() {
        val v = Exportadores.vtt(c, OpcionesExport())
        assertTrue(v.startsWith("WEBVTT\n\n00:00:00.000 --> 00:00:02.000\n<v Ana>Hola, buenos días.\n\n"))
        assertTrue(v.contains("<v Luis &lt;&amp;&gt;>"))
        assertFalse(Exportadores.vtt(c, OpcionesExport(conHablantes = false)).contains("<v "))
    }

    @Test fun envolver() {
        assertEquals(listOf("corto"), Exportadores.envolver("corto"))
        val dos = Exportadores.envolver("una frase que ocupa algo más de cuarenta y dos letras")!!
        assertEquals(2, dos.size)
        assertTrue(dos.all { it.length <= 42 })
        assertEquals(null, Exportadores.envolver("x ".repeat(60).trim()))
    }

    @Test fun docxEsZipValido() {
        val bytes = ByteArrayOutputStream().also { Exportadores.docx(c, OpcionesExport(conTiempos = true), it) }.toByteArray()
        val partes = HashMap<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { z ->
            while (true) { val e = z.nextEntry ?: break; partes[e.name] = z.readBytes() }
        }
        assertTrue(partes.keys.containsAll(listOf("[Content_Types].xml", "_rels/.rels", "word/document.xml")))
        val f = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        partes.values.forEach { f.newDocumentBuilder().parse(ByteArrayInputStream(it)) } // XML bien formado
        val documento = partes.getValue("word/document.xml").decodeToString()
        assertTrue(documento.contains("Luis &lt;&amp;&gt;"))
        assertTrue(documento.contains("Hola, buenos días."))
    }

    @Test fun pdfConVariasPaginas() {
        val muchos = (0 until 200).map { i -> Segmento(i.toLong() + 1, 1, i * 5_000L, i * 5_000L + 4_000, "Frase número $i de una transcripción bastante larga para varias páginas.", if (i % 7 < 3) 1 else 2) }
        val cc = c.copy(documento = Documento(muchos, listOf(ana, luis)))
        val m = MaquetadorPdf({ t, e -> t.length * e.puntos * 0.5f })
        val paginas = m.maquetar(cc, OpcionesExport(conTiempos = true))
        assertTrue(paginas.size > 3)
        paginas.forEachIndexed { i, p ->
            assertEquals("${i + 1} / ${paginas.size}", p.lineas.last().texto)
            p.lineas.dropLast(1).forEach { l ->
                assertTrue(l.y <= m.alto - 56f)
                assertTrue(l.x + l.texto.length * l.estilo.puntos * 0.5f <= m.ancho - 56f + 0.01f)
            }
            // Ningún nombre de hablante queda como última línea de una página.
            assertTrue(p.lineas.dropLast(1).last().estilo != EstiloPdf.HABLANTE)
        }
        assertEquals(EstiloPdf.TITULO, paginas[0].lineas[0].estilo)
        // Una palabra larguísima se corta.
        assertTrue(m.partir("a".repeat(500), EstiloPdf.TEXTO).size > 1)
    }
}
