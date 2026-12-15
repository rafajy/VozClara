package com.vozclara.app

import com.vozclara.app.datos.bd.Audio
import com.vozclara.app.datos.bd.AudioConEstado
import com.vozclara.app.gestion.CampoOrden
import com.vozclara.app.gestion.CategoriaEstado
import com.vozclara.app.gestion.FiltroEstado
import com.vozclara.app.gestion.Filtros
import com.vozclara.app.gestion.LogicaGestion
import com.vozclara.app.gestion.Orden
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GestionTest {
    /** Los 16 audios posibles: uno por combinación de los 4 estados (bit 0 = tratado … bit 3 = resumido). */
    private val audios = (0 until 16).map { m ->
        AudioConEstado(
            Audio(id = m.toLong() + 1, nombre = "Audio $m", rutaOriginal = "", creadoEn = m.toLong(), duracionMs = (16 - m) * 1000L, tamanoBytes = (m % 5).toLong()),
            tratado = m and 1 != 0, transcrito = m and 2 != 0, conHablantes = m and 4 != 0, resumido = m and 8 != 0,
        )
    }

    private val cat = CategoriaEstado.entries

    /** Cada categoría puede tener: 0 = nada, 1 = solo «sí», 2 = solo «no», 3 = ambos. */
    private fun filtrosDe(codigo: Int): Filtros {
        val estados = mutableSetOf<FiltroEstado>()
        cat.forEachIndexed { i, c ->
            val sel = (codigo shr (2 * i)) and 3
            if (sel == 1 || sel == 3) estados += FiltroEstado(c, true)
            if (sel == 2 || sel == 3) estados += FiltroEstado(c, false)
        }
        return Filtros(estados)
    }

    /** Oráculo independiente: Y entre categorías; «ambos» o «nada» = sin restricción. */
    private fun esperado(audioBits: Int, codigo: Int): Boolean = cat.indices.all { i ->
        val bit = (audioBits shr i) and 1 == 1
        when ((codigo shr (2 * i)) and 3) {
            1 -> bit
            2 -> !bit
            else -> true
        }
    }

    @Test
    fun todasLasCombinacionesDeFiltrosDeEstado() {
        // 4^4 = 256 combinaciones de chips × 16 audios.
        for (codigo in 0 until 256) {
            val f = filtrosDe(codigo)
            audios.forEachIndexed { bits, a ->
                assertEquals("filtro $codigo, audio $bits", esperado(bits, codigo), LogicaGestion.cumpleChips(a, emptySet(), f))
            }
            val resultado = LogicaGestion.aplicar(audios, emptyMap(), emptyMap(), f, Orden()).map { it.audio.id.toInt() - 1 }.toSet()
            assertEquals((0 until 16).filter { esperado(it, codigo) }.toSet(), resultado)
        }
    }

    @Test
    fun ambosDeLaMismaCategoriaEsO() {
        val f = Filtros(setOf(FiltroEstado(CategoriaEstado.TRATADO, true), FiltroEstado(CategoriaEstado.TRATADO, false)))
        assertEquals(16, LogicaGestion.aplicar(audios, emptyMap(), emptyMap(), f, Orden()).size)
    }

    @Test
    fun categoriasDistintasEsY() {
        val f = Filtros(setOf(FiltroEstado(CategoriaEstado.TRATADO, true), FiltroEstado(CategoriaEstado.RESUMIDO, false)))
        val r = LogicaGestion.aplicar(audios, emptyMap(), emptyMap(), f, Orden())
        assertEquals(4, r.size)
        assertTrue(r.all { it.tratado && !it.resumido })
    }

    @Test
    fun favoritosYEtiquetas() {
        val lista = audios.mapIndexed { i, a -> if (i % 2 == 0) a.copy(audio = a.audio.copy(favorito = true)) else a }
        val etiquetas = mapOf(1L to setOf(10L), 2L to setOf(20L), 3L to setOf(10L, 20L))
        // Etiquetas: O entre ellas.
        val conEtiqueta = LogicaGestion.aplicar(lista, etiquetas, emptyMap(), Filtros(etiquetas = setOf(10L, 20L)), Orden())
        assertEquals(setOf(1L, 2L, 3L), conEtiqueta.map { it.audio.id }.toSet())
        // Favoritos Y etiqueta: los ids 1 y 3 son favoritos (índices 0 y 2).
        val fav = LogicaGestion.aplicar(lista, etiquetas, emptyMap(), Filtros(soloFavoritos = true, etiquetas = setOf(10L)), Orden())
        assertEquals(setOf(1L, 3L), fav.map { it.audio.id }.toSet())
        // Favoritos Y estado.
        val favTratado = LogicaGestion.aplicar(lista, etiquetas, emptyMap(), Filtros(setOf(FiltroEstado(CategoriaEstado.TRATADO, true)), soloFavoritos = true), Orden())
        assertTrue(favTratado.isEmpty()) // los favoritos son los de índice par = no tratados
        assertTrue(Filtros().todos)
        assertFalse(LogicaGestion.limpiarChips(Filtros(soloFavoritos = true, texto = "x")).soloFavoritos)
        assertEquals("x", LogicaGestion.limpiarChips(Filtros(soloFavoritos = true, texto = "x")).texto)
    }

    @Test
    fun busquedaSinAcentosNiMayusculas() {
        val a = audios[0].copy(audio = audios[0].audio.copy(nombre = "Reunión de Equipo", notas = "presupuesto"))
        assertTrue(LogicaGestion.coincideTexto(a, emptyList(), "reunion"))
        assertTrue(LogicaGestion.coincideTexto(a, emptyList(), "EQUIPO  reunión"))
        assertTrue(LogicaGestion.coincideTexto(a, emptyList(), "presu"))
        assertTrue(LogicaGestion.coincideTexto(a, listOf("Trabajo"), "trabajo"))
        assertFalse(LogicaGestion.coincideTexto(a, emptyList(), "reunion clase"))
        assertTrue(LogicaGestion.coincideTexto(a, emptyList(), "   "))
    }

    @Test
    fun orden() {
        fun ids(o: Orden) = LogicaGestion.aplicar(audios, emptyMap(), emptyMap(), Filtros(), o).map { it.audio.id }
        assertEquals((16L downTo 1L).toList(), ids(Orden(CampoOrden.FECHA, false)))
        assertEquals((1L..16L).toList(), ids(Orden(CampoOrden.FECHA, true)))
        assertEquals((16L downTo 1L).toList(), ids(Orden(CampoOrden.DURACION, true)))
        val porTamano = ids(Orden(CampoOrden.TAMANO, false))
        assertEquals(4L, audios.first { it.audio.id == porTamano.first() }.audio.tamanoBytes)
        val nombres = listOf("éxito", "Ábaco", "zeta", "barco").mapIndexed { i, n -> audios[i].copy(audio = audios[i].audio.copy(nombre = n)) }
        assertEquals(listOf("Ábaco", "barco", "éxito", "zeta"), LogicaGestion.aplicar(nombres, emptyMap(), emptyMap(), Filtros(), Orden(CampoOrden.NOMBRE, true)).map { it.audio.nombre })
        assertEquals(Orden(CampoOrden.TAMANO, true), Orden.leer(Orden(CampoOrden.TAMANO, true).guardar()))
        assertEquals(Orden(), Orden.leer("basura"))
    }
}

class PapeleraTest {
    private val dia = 86_400_000L

    @Test
    fun diasRestantes() {
        val ahora = 100 * dia
        assertEquals(30, com.vozclara.app.gestion.diasRestantes(ahora, 30, ahora))
        assertEquals(30, com.vozclara.app.gestion.diasRestantes(ahora - 1000, 30, ahora))
        assertEquals(29, com.vozclara.app.gestion.diasRestantes(ahora - dia, 30, ahora))
        assertEquals(0, com.vozclara.app.gestion.diasRestantes(ahora - 29 * dia - 1000, 30, ahora))
        assertEquals(0, com.vozclara.app.gestion.diasRestantes(ahora - 40 * dia, 30, ahora))
    }
}
