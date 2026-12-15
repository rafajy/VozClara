package com.vozclara.app

import com.vozclara.app.datos.bd.Hablante
import com.vozclara.app.datos.bd.Segmento
import com.vozclara.app.texto.Documento
import com.vozclara.app.texto.Edicion
import com.vozclara.app.texto.Historial
import com.vozclara.app.texto.Parrafos
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TextoTest {
    private val palabras = """[{"t":"Hola","i":0,"f":400,"p":0.9},{"t":" buenos","i":400,"f":800,"p":0.3},{"t":" días.","i":800,"f":1200,"p":0.95}]"""
    private val h1 = Hablante(id = 1, transcripcionId = 9, etiqueta = "H1", nombre = "Hablante 1", colorArgb = 1, orden = 0)
    private val h2 = Hablante(id = 2, transcripcionId = 9, etiqueta = "H2", nombre = "Hablante 2", colorArgb = 2, orden = 1)
    private val doc = Documento(
        listOf(
            Segmento(10, 9, 0, 1200, "Hola buenos días.", 1, 0.7f, palabras),
            Segmento(11, 9, 1300, 2500, "¿Qué tal estás?", 1),
            Segmento(12, 9, 2600, 4000, "Bien, gracias. Hola otra vez.", 2),
            Segmento(13, 9, 4100, 5000, "Adiós.", 2),
        ),
        listOf(h1, h2),
    )

    @Test fun editarConservaTiemposYPalabras() {
        val d = Edicion.editar(doc, 10, "Hola  buenas días.")
        val s = d.segmentos[0]
        assertEquals("Hola buenas días.", s.texto)
        assertEquals(0L, s.inicioMs); assertEquals(1200L, s.finMs)
        val ps = Edicion.palabras(s)
        assertEquals(3, ps.size)
        assertEquals(" buenas", ps[1].texto); assertEquals(400L, ps[1].inicioMs); assertEquals(1f, ps[1].prob)
        assertEquals(0.9f, ps[0].prob)
    }

    @Test fun editarConOtroNumeroDePalabrasReparte() {
        val s = Edicion.editar(doc, 10, "Hola, muy buenos días a todos.").segmentos[0]
        val ps = Edicion.palabras(s)
        assertEquals(6, ps.size)
        assertEquals(0L, ps.first().inicioMs); assertEquals(1200L, ps.last().finMs)
        assertTrue(ps.zipWithNext().all { (a, b) -> a.finMs == b.inicioMs })
    }

    @Test fun buscarYReemplazar() {
        val c = Edicion.buscar(doc, "hola")
        assertEquals(2, c.size)
        assertEquals(12L, c[1].segmentoId); assertEquals(15, c[1].inicio)
        assertEquals(0, Edicion.buscar(doc, "hola", mayusculas = true).size)
        val (d, n) = Edicion.reemplazar(doc, "hola", "Buenas")
        assertEquals(2, n)
        assertEquals("Bien, gracias. Buenas otra vez.", d.segmentos[2].texto)
        val (d2, n2) = Edicion.reemplazar(doc, "hola", "Ey", solo = c[1])
        assertEquals(1, n2)
        assertEquals("Hola buenos días.", d2.segmentos[0].texto)
        assertEquals("Bien, gracias. Ey otra vez.", d2.segmentos[2].texto)
    }

    @Test fun unirReasignarYDividir() {
        val u = Edicion.unir(doc, 2, 1)
        assertEquals(listOf(1L), u.hablantes.map { it.id })
        assertTrue(u.segmentos.all { it.hablanteId == 1L })

        val r = Edicion.reasignar(doc, 11, 2, 9)
        assertEquals(2L, r.segmentos[1].hablanteId)

        // Dividir el turno de H2 en «Adiós.» con un hablante nuevo.
        val dv = Edicion.dividirTurno(doc, 13, null, 9) { "Hablante $it" }
        assertEquals(3, dv.hablantes.size)
        val nuevo = dv.hablantes.last()
        assertTrue(nuevo.id <= 0)
        assertEquals("Hablante 3", nuevo.nombre)
        assertEquals(nuevo.id, dv.segmentos[3].hablanteId)
        assertEquals(2L, dv.segmentos[2].hablanteId)
        // Dividir en el primer segmento de un turno pasa el turno entero.
        val dv2 = Edicion.dividirTurno(doc, 10, 2, 9)
        assertEquals(listOf(2L, 2L, 2L, 2L), dv2.segmentos.map { it.hablanteId })
        // Un hablante nuevo que se queda sin segmentos desaparece.
        val vuelta = Edicion.reasignar(dv, 13, 2, 9)
        assertEquals(2, vuelta.hablantes.size)
    }

    @Test fun renombrarYTurnos() {
        val d = Edicion.renombrar(doc, 2, "  Ana ")
        assertEquals("Ana", d.hablante(2)?.nombre)
        assertEquals(d, Edicion.renombrar(d, 2, "   "))
        val turnos = Parrafos.turnos(d.segmentos, d.hablantes)
        assertEquals(2, turnos.size)
        assertEquals("Hola buenos días. ¿Qué tal estás?", turnos[0].texto)
        assertEquals("Ana", turnos[1].hablante?.nombre)
        assertEquals(2600L, turnos[1].inicioMs)
    }

    @Test fun parrafosPorPausa() {
        val segs = listOf(
            Segmento(1, 1, 0, 1000, "Uno."), Segmento(2, 1, 1100, 2000, "Dos."), Segmento(3, 1, 4000, 5000, "Tres."),
        )
        val p = Parrafos.agrupar(segs)
        assertEquals(listOf("Uno. Dos.", "Tres."), p.map { it.texto })
    }

    @Test fun bajaConfianza() {
        val r = Edicion.bajaConfianza(doc.segmentos[0])
        assertEquals(listOf(5..10), r)
        assertTrue(Edicion.bajaConfianza(doc.segmentos[1]).isEmpty())
        assertEquals(1, Edicion.bajaConfianza(doc.segmentos[1].copy(confianza = 0.2f)).size)
    }

    @Test fun historial() {
        val h = Historial<Int>(maximo = 2)
        assertFalse(h.puedeDeshacer)
        h.apuntar(1); h.apuntar(2); h.apuntar(3)
        assertEquals(3, h.deshacer(4))
        assertEquals(2, h.deshacer(3))
        assertNull(h.deshacer(2))
        assertEquals(3, h.rehacer(2))
        h.apuntar(9)
        assertFalse(h.puedeRehacer)
    }

    @Test fun estadisticas() {
        val e = com.vozclara.app.texto.Estadisticas.de(doc, 5_000)
        assertEquals(12, e.palabras)
        assertEquals(5_000L, e.duracionMs)
        assertEquals(4_700L, e.habladoMs)
        assertEquals(153, e.palabrasMinuto)
        assertEquals(listOf(1L, 2L), e.reparto.map { it.first.id })
        assertEquals(1f, e.reparto.sumOf { it.second.toDouble() }.toFloat(), 0.001f)
    }

    @Test fun diferencias() {
        val t = com.vozclara.app.texto.TrozoDiferencia.Tipo.entries
        val r = com.vozclara.app.texto.Diferencias.palabras("Hola buenos días a todos", "hola, buenas días a todos y todas")
        assertEquals(listOf(t[0] to "hola,", t[1] to "buenos", t[2] to "buenas", t[0] to "días a todos", t[2] to "y todas"), r.map { it.tipo to it.texto })
        assertEquals(1, com.vozclara.app.texto.Diferencias.palabras("igual", "igual").size)
        assertEquals(listOf(t[2]), com.vozclara.app.texto.Diferencias.palabras("", "nuevo").map { it.tipo })
    }
}
