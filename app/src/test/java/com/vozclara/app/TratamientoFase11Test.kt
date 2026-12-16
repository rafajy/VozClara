package com.vozclara.app

import com.vozclara.app.datos.bd.OperacionTratamiento
import com.vozclara.app.motores.mejora.ModeloMejora
import com.vozclara.app.tratamiento.AlmacenPerfiles
import com.vozclara.app.tratamiento.Herramienta
import com.vozclara.app.tratamiento.MapaTiempos
import com.vozclara.app.tratamiento.PerfilesPredefinidos
import com.vozclara.app.tratamiento.PreEscucha
import com.vozclara.app.tratamiento.Registro
import com.vozclara.app.tratamiento.TipoDsp
import com.vozclara.app.tratamiento.leerTiempo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TratamientoFase11Test {
    private fun op(id: Long, orden: Int, ini: Long? = null, fin: Long? = null, quitados: List<LongArray> = emptyList(), grupo: String? = null) =
        OperacionTratamiento(
            id = id, audioId = 1, orden = orden, tipo = if (quitados.isEmpty()) "GANANCIA" else "SILENCIOS", parametrosJson = "[3.0]",
            tramoInicioMs = ini, tramoFinMs = fin, cambiaDuracion = quitados.isNotEmpty(),
            quitadosJson = if (quitados.isEmpty()) "" else MapaTiempos(quitados).aJson(), grupoId = grupo,
        )

    @Test fun leerTiemposEscritos() {
        assertEquals(65_300L, leerTiempo("1:05,3"))
        assertEquals(14_345L, leerTiempo("0:14,345"))
        assertEquals(3_723_000L, leerTiempo("1:02:03"))
        assertEquals(75_500L, leerTiempo("75.5"))
        assertEquals(75_500L, leerTiempo(" 75,5 "))
        assertNull(leerTiempo("1:75"))
        assertNull(leerTiempo("abc"))
        assertNull(leerTiempo("1:,5"))
        assertNull(leerTiempo(""))
    }

    @Test fun ventanaDePreEscucha() {
        // Ámbito corto: entero.
        assertEquals(5_000L to 20_000L, PreEscucha.ventana(5_000, 20_000, 0))
        // Largo: 30 s desde el cabezal si está dentro…
        assertEquals(40_000L to 70_000L, PreEscucha.ventana(0, 100_000, 40_000))
        // …desde el inicio si está fuera…
        assertEquals(10_000L to 40_000L, PreEscucha.ventana(10_000, 100_000, 5_000))
        // …y desde el final menos 30 s si no caben.
        assertEquals(70_000L to 100_000L, PreEscucha.ventana(0, 100_000, 90_000))
        // Mover sin salir del ámbito.
        assertEquals(70_000L to 100_000L, PreEscucha.mover(0, 100_000, 30_000, 95_000))
        assertEquals(0L to 30_000L, PreEscucha.mover(0, 100_000, 30_000, -5_000))
    }

    @Test fun espectrogramaDeUnTono() {
        val fs = 16_000
        val x = FloatArray(fs) { kotlin.math.sin(2 * Math.PI * 1000 * it / fs).toFloat() * 0.5f }
        val e = PreEscucha.espectrograma(x, 1, fs, columnas = 10, filas = 32)
        assertEquals(10, e.columnas)
        // La fila más intensa de una columna central corresponde a ≈1 kHz (escala logarítmica de 60 Hz a 8 kHz).
        val col = 5
        val fila = (0 until e.filas).maxBy { e.valores[col * e.filas + it] }
        val esperada = (kotlin.math.ln(1000.0 / 60) / kotlin.math.ln(8000.0 / 60) * 32).toInt()
        assertTrue("fila $fila, esperada ≈$esperada", kotlin.math.abs(fila - esperada) <= 1)
    }

    @Test fun deshacerUnCorteReubicaLosTramosPosteriores() {
        // La 1 quitó 10–15 s (5 s); la 2 se aplicó a 20–30 s de la línea de tiempo resultante.
        val corte = op(1, 0, quitados = listOf(longArrayOf(10_000, 15_000)))
        val ganancia = op(2, 1, 20_000, 30_000)
        val antes = op(3, -1, 1_000, 2_000)
        val r = Registro.tramosAlQuitar(listOf(antes, corte, ganancia), setOf(1L))
        assertEquals(1, r.size)
        assertEquals(25_000L, r[0].tramoInicioMs)
        assertEquals(35_000L, r[0].tramoFinMs)
        // Volver a activarlo deshace el cambio.
        val vuelta = Registro.tramosAlActivar(listOf(corte, r[0]), corte)
        assertEquals(20_000L, vuelta[0].tramoInicioMs)
        assertEquals(30_000L, vuelta[0].tramoFinMs)
        // Quitar algo que no cambia la duración no mueve nada.
        assertTrue(Registro.tramosAlQuitar(listOf(antes, ganancia), setOf(3L)).isEmpty())
    }

    @Test fun tramoResaltadoEnLaVista() {
        val corte = op(1, 0, quitados = listOf(longArrayOf(10_000, 15_000)))
        val g = op(2, 1, 20_000, 30_000)
        assertEquals(20_000L to 30_000L, Registro.tramoEnVista(g, listOf(corte, g), tratada = true))
        assertEquals(25_000L to 35_000L, Registro.tramoEnVista(g, listOf(corte, g), tratada = false))
        assertNull(Registro.tramoEnVista(op(4, 2), listOf(corte, g), tratada = true))
    }

    @Test fun gruposDelRegistro() {
        val id = Registro.idPerfil("Reunión en sala", "abc12345")
        assertEquals(Registro.Grupo.DePerfil("Reunión en sala"), Registro.grupo(id))
        assertEquals(Registro.Grupo.Automatico, Registro.grupo("auto-1234"))
        assertEquals(Registro.Grupo.Cadena, Registro.grupo("cadena-1234"))
        assertNull(Registro.grupo(null))
    }

    @Test fun perfilesPredefinidosValidos() {
        assertEquals(8, PerfilesPredefinidos.todos.size)
        for (p in PerfilesPredefinidos.todos) {
            val ops = p.operaciones()
            assertEquals(p.id, p.pasos.size, ops.size)
            for ((h, v) in ops) {
                assertTrue(!h.cambiaDuracion && !h.necesitaSeleccion)
                h.parametros.forEachIndexed { i, par -> assertTrue("${p.id} ${h.name}[$i]=${v[i]}", v[i] in par.min..par.max) }
            }
        }
        // La reunión en sala quita ruido con IA y acaba normalizando.
        val reunion = PerfilesPredefinidos.de("reunion")!!.operaciones().map { it.first }
        assertTrue(Herramienta.VOZ_IA in reunion)
        assertEquals(Herramienta.NORMALIZAR, reunion.last())
    }

    @Test fun exportarEImportarPerfiles() {
        val p = PerfilesPredefinidos.de("podcast")!!.copy(nombre = "Podcast")
        val texto = AlmacenPerfiles.codificar(listOf(p))
        val leidos = AlmacenPerfiles.decodificar(texto)
        assertEquals(1, leidos.size)
        assertEquals("Podcast", leidos[0].nombre)
        assertEquals(p.pasos, leidos[0].pasos)
        assertTrue(runCatching { AlmacenPerfiles.decodificar("""{"formato":"otro","perfiles":[]}""") }.isFailure)
        assertTrue(runCatching { AlmacenPerfiles.decodificar("no") }.isFailure)
    }

    @Test fun herramientaIa() {
        val pasos = Herramienta.VOZ_IA.pasos(Herramienta.VOZ_IA.porDefecto)
        assertEquals(TipoDsp.IA, pasos.single().tipo)
        val aislar = Herramienta.AISLAR.pasos(Herramienta.AISLAR.porDefecto)
        assertEquals(listOf(TipoDsp.IA, TipoDsp.PUERTA), aislar.map { it.tipo })
        assertEquals(1f, aislar[0].parametros[1])
        assertTrue(Herramienta.AISLAR.laboratorio)
        assertEquals(ModeloMejora.CALIDAD, ModeloMejora.de(2f))
        assertEquals(ModeloMejora.AUTOMATICO, ModeloMejora.de(9f))
    }
}
