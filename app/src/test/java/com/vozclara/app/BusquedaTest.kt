package com.vozclara.app

import com.vozclara.app.busqueda.LogicaBusqueda
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BusquedaTest {
    @Test fun consultaSinAcentosNiMayusculasConPrefijo() {
        assertEquals("cancion* verano*", LogicaBusqueda.consulta("  Canción  VERANO "))
    }

    @Test fun consultaIgnoraOperadoresYComillas() {
        // Solo letras y números: «"», «-», «OR» en minúscula o «*» no pueden romper la sintaxis de FTS.
        assertEquals("presupuesto* or* 2026*", LogicaBusqueda.consulta("\"presupuesto\" OR -2026*"))
        assertNull(LogicaBusqueda.consulta("  ¿?¡! -- "))
    }

    @Test fun consultaSinRepetirYConTope() {
        assertEquals("a* b*", LogicaBusqueda.consulta("a b A á"))
        assertEquals(LogicaBusqueda.MAX_TERMINOS, LogicaBusqueda.terminos("1 2 3 4 5 6 7 8 9 10").size)
    }

    @Test fun normalizarConservaLaLongitud() {
        val t = "Ñandú, ÁRBOL y pingüino"
        assertEquals(t.length, LogicaBusqueda.normalizar(t).length)
        assertEquals("nandu, arbol y pinguino", LogicaBusqueda.normalizar(t))
    }

    @Test fun rangosSoloAlPrincipioDePalabra() {
        val t = "La canción del verano y la cancioncilla; no «descancion»"
        val r = LogicaBusqueda.rangos(t, listOf("cancion"))
        assertEquals(listOf("canción", "cancion"), r.map { t.substring(it) })
    }

    @Test fun fragmentoCortoSinRecortes() {
        val f = LogicaBusqueda.fragmento("Hablamos del presupuesto", listOf("presupuesto"))
        assertEquals("Hablamos del presupuesto", f.texto)
        assertEquals("presupuesto", f.texto.substring(f.rangos.single()))
    }

    @Test fun fragmentoLargoCentradoYConPuntos() {
        val antes = (1..60).joinToString(" ") { "palabra$it" }
        val despues = (1..60).joinToString(" ") { "otra$it" }
        val f = LogicaBusqueda.fragmento("$antes Reunión importante $despues", listOf("reunion"), ancho = 80)
        assertTrue(f.texto.startsWith("…") && f.texto.endsWith("…"))
        assertTrue(f.texto.length <= 84)
        assertEquals("Reunión", f.texto.substring(f.rangos.single()))
    }

    @Test fun fragmentoSinCoincidenciaEmpiezaAlPrincipio() {
        val largo = "x ".repeat(200)
        val f = LogicaBusqueda.fragmento(largo, listOf("nada"), ancho = 50)
        assertTrue(!f.texto.startsWith("…") && f.texto.endsWith("…") && f.rangos.isEmpty())
    }
}
