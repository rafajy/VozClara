package com.vozclara.escritorio

import com.vozclara.app.busqueda.BuscadorGlobal
import com.vozclara.app.busqueda.TipoCoincidencia
import com.vozclara.app.datos.bd.Hablante
import com.vozclara.app.datos.bd.OrigenAudio
import com.vozclara.app.datos.bd.Segmento
import com.vozclara.app.datos.bd.Transcripcion
import com.vozclara.app.datos.bd.TranscripcionDao
import com.vozclara.app.exportar.ContenidoExport
import com.vozclara.app.exportar.ExportadorTexto
import com.vozclara.app.exportar.FormatoExport
import com.vozclara.app.exportar.OpcionesExport
import com.vozclara.app.texto.Documento
import com.vozclara.escritorio.di.Inyector
import com.vozclara.escritorio.ui.EstadoApp
import kotlinx.coroutines.runBlocking
import org.apache.pdfbox.Loader
import org.apache.pdfbox.text.PDFTextStripper
import java.io.File
import java.util.zip.ZipFile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Fase E6: exportar en los 6 formatos (PDF con tildes y eñes) y la búsqueda global (índices FTS, sin acentos) en el PC. */
class TextoTest {
    private val frases = listOf(
        "Bienvenidos a la reunión del año: el presupuesto de diseño.",
        "Señora Núñez, ¿cuándo empezará la campaña?",
        "El lunes a las nueve; ¡qué ilusión!",
    )

    private fun documento(id: Long = 1): Documento {
        val h = listOf(Hablante(id = 1, transcripcionId = id, etiqueta = "S1", nombre = "Ana", colorArgb = 0),
            Hablante(id = 2, transcripcionId = id, etiqueta = "S2", nombre = "Íñigo", colorArgb = 0))
        val s = frases.mapIndexed { i, t -> Segmento(id = i + 1L, transcripcionId = id, inicioMs = i * 4_000L, finMs = i * 4_000L + 3_500, texto = t, hablanteId = if (i == 1) 2 else 1) }
        return Documento(s, h)
    }

    @Test fun exportarTodosLosFormatos() = runBlocking {
        val app = EstadoApp()
        try {
            val c = ContenidoExport("Reunión de diseño", "29 dic 2026 · 0:12", documento(), "Desconocido")
            val carpeta = kotlin.io.path.createTempDirectory("export").toFile()
            val archivos = Inyector.obtener(ExportadorTexto::class.java).todos(c, OpcionesExport(conHablantes = true, conTiempos = true), carpeta)
            assertEquals(FormatoExport.entries.map { it.extension }.toSet(), archivos.map { it.extension }.toSet())
            val txt = archivos.first { it.extension == "txt" }.readText()
            assertTrue("Íñigo: Señora Núñez" in txt, txt)
            val srt = archivos.first { it.extension == "srt" }.readText()
            assertTrue("00:00:04,000 --> 00:00:07,500" in srt, srt)
            assertTrue(archivos.first { it.extension == "vtt" }.readText().startsWith("WEBVTT"))
            ZipFile(archivos.first { it.extension == "docx" }).use { z ->
                val xml = z.getInputStream(z.getEntry("word/document.xml")).readBytes().decodeToString()
                assertTrue("Señora Núñez" in xml && "¡qué ilusión!" in xml, "docx")
            }
            val pdf = Loader.loadPDF(archivos.first { it.extension == "pdf" }).use { PDFTextStripper().getText(it) }
            for (f in listOf("Reunión de diseño", "Íñigo", "Señora Núñez", "¿cuándo empezará")) assertTrue(f in pdf, "PDF sin «$f»:\n$pdf")
            carpeta.walkBottomUp().forEach { it.delete() }
        } finally { app.cerrar() }
    }

    @Test fun busquedaGlobalSinAcentos() = runBlocking {
        val app = EstadoApp()
        try {
            val audio = app.importador.importarUno(File("../pruebas/audios/monologo.mp3"), null, OrigenAudio.IMPORTADO)
            val dao = Inyector.obtener(TranscripcionDao::class.java)
            val t = dao.insertar(Transcripcion(audioId = audio, motor = "prueba", modelo = "prueba"))
            dao.insertarSegmentos(documento(t).segmentos.map { it.copy(id = 0, hablanteId = null) })
            dao.activar(t, audio, 12_000)
            val buscador = Inyector.obtener(BuscadorGlobal::class.java)
            // Sin tildes encuentra con tildes (y al revés), y el resultado lleva el instante del audio.
            val r = buscador.buscar("nunez").firstOrNull { it.audio.id == audio }
            val c = r?.coincidencias?.firstOrNull { it.tipo == TipoCoincidencia.TEXTO }
            assertTrue(c != null && c.instanteMs == 4_000L, "búsqueda «nunez»: $r")
            assertTrue(buscador.buscar("ilusion").any { it.audio.id == audio }, "búsqueda «ilusion»")
            assertTrue(buscador.buscar("reunión").any { it.audio.id == audio }, "búsqueda «reunión»")
        } finally { app.cerrar() }
    }

    /** PDF con escrituras que la fuente principal no tiene: salen con fuentes de reserva del sistema (no «?»). */
    @Test fun pdfConOtrasEscrituras() = runBlocking {
        val app = EstadoApp()
        try {
            val seg = listOf("Reunión con 北京 y 東京: مرحبا", "Línea uno\nlínea dos\tcon tabulador")
            val d = Documento(seg.mapIndexed { i, t -> Segmento(id = i + 1L, transcripcionId = 1, inicioMs = i * 1000L, finMs = i * 1000L + 900, texto = t) }, emptyList())
            val f = File.createTempFile("otras", ".pdf")
            f.outputStream().use { Inyector.obtener(ExportadorTexto::class.java).escribir(ContenidoExport("Prueba 中文", "", d, "?"), FormatoExport.PDF, OpcionesExport(), it) }
            val texto = Loader.loadPDF(f).use { PDFTextStripper().getText(it) }
            println("PDF:\n$texto")
            for (x in listOf("北京", "東京", "中文", "Línea uno línea dos con tabulador")) assertTrue(x in texto, "PDF sin «$x»:\n$texto")
            assertTrue("مرحبا" in texto || "ابحرم" in texto, "PDF sin árabe:\n$texto")
            f.delete(); Unit
        } finally { app.cerrar() }
    }
}
