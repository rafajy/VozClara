package com.vozclara.app

import com.vozclara.app.tratamiento.AnalisisAudio
import com.vozclara.app.tratamiento.AutoMejora
import com.vozclara.app.tratamiento.Herramienta
import com.vozclara.app.tratamiento.MapaCadena
import com.vozclara.app.tratamiento.MapaTiempos
import com.vozclara.app.tratamiento.TipoDsp
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TratamientoTest {

    private fun mapa(vararg q: Long) = MapaTiempos((q.indices step 2).map { longArrayOf(q[it], q[it + 1]) })

    @Test fun mapaDeTiemposPasaDeEntradaASalida() {
        val m = mapa(1000, 2000, 5000, 5500)
        assertEquals(500, m.aSalida(500))
        assertEquals(1000, m.aSalida(1500))   // dentro del hueco → su comienzo
        assertEquals(1000, m.aSalida(2000))
        assertEquals(3000, m.aSalida(4000))
        assertEquals(4000, m.aSalida(5200))
        assertEquals(8500, m.aSalida(10000))
        assertEquals(1500, m.totalQuitado)
    }

    @Test fun mapaDeTiemposVuelveALaEntrada() {
        val m = mapa(1000, 2000, 5000, 5500)
        for (t in listOf(0L, 999L, 1000L, 2500L, 3999L, 4000L, 9000L)) assertEquals(t, m.aSalida(m.aEntrada(t)))
        assertEquals(2000, m.aEntrada(1000))
        assertEquals(5500, m.aEntrada(4000))
    }

    @Test fun mapaDeTiemposDesdeElDspYJson() {
        val m = MapaTiempos.deMuestras(longArrayOf(0, 48000, 96000, 144000, 192000), 48000)
        assertEquals(2, m.quitados.size)
        assertArrayEquals(longArrayOf(1000, 2000), m.quitados[0])
        val j = MapaTiempos.deJson(m.aJson())
        assertArrayEquals(longArrayOf(3000, 4000), j.quitados[1])
        assertTrue(MapaTiempos.deJson("").quitados.isEmpty())
        assertTrue(MapaTiempos.deJson("basura").quitados.isEmpty())
    }

    @Test fun mapaDeLaCadenaCompone() {
        // Primero se quita [1 s, 2 s) del original; después [3 s, 4 s) de la línea resultante (= [4 s, 5 s) del original).
        val c = MapaCadena(listOf(mapa(1000, 2000), mapa(3000, 4000)))
        assertTrue(c.cambia)
        assertEquals(500, c.aTratado(500))
        assertEquals(1500, c.aTratado(2500))
        assertEquals(3000, c.aTratado(4500))
        assertEquals(4000, c.aTratado(6000))
        assertEquals(6000, c.aOriginal(4000))
        assertEquals(2500, c.aOriginal(1500))
        assertFalse(MapaCadena(listOf(MapaTiempos.VACIO)).cambia)
    }

    @Test fun reubicarTramoAlDeshacerUnCorte() {
        // Se cortó [2 s, 4 s); después se trató [1 s, 3 s) de la línea resultante. Al deshacer el corte, el tramo abarca el hueco.
        val corte = mapa(2000, 4000)
        assertEquals(1000L to 5000L, MapaCadena.reubicar(corte, 1000, 3000))
        assertEquals(4500L to 5500L, MapaCadena.reubicar(corte, 2500, 3500))
        assertEquals(500L to 1500L, MapaCadena.reubicar(corte, 500, 1500))
        assertNull(MapaCadena.reubicar(corte, 1000, 1000))
    }

    @Test fun herramientasTienenNivelesCoherentes() {
        for (h in Herramienta.entries) {
            assertTrue("${h.name} sin niveles", h.niveles.isNotEmpty())
            for (n in h.niveles) assertEquals("${h.name}: valores del nivel", h.parametros.size, n.valores.size)
            for ((i, p) in h.parametros.withIndex()) {
                val v = h.porDefecto[i]
                assertTrue("${h.name}[$i] = $v fuera de [${p.min}, ${p.max}]", v >= p.min - 1e-3f && v <= p.max + 1e-3f)
            }
            assertTrue(h.pasos(h.porDefecto).isNotEmpty())
        }
        assertTrue(Herramienta.SILENCIOS.cambiaDuracion && Herramienta.RECORTE.cambiaDuracion && Herramienta.RECORTE.necesitaSeleccion)
    }

    @Test fun pasosTraducenOpciones() {
        assertEquals(TipoDsp.CORTAR, Herramienta.RECORTE.pasos(floatArrayOf(0f)).single().tipo)
        assertEquals(TipoDsp.RECORTAR, Herramienta.RECORTE.pasos(floatArrayOf(1f)).single().tipo)
        assertEquals(60f, Herramienta.ZUMBIDO.pasos(floatArrayOf(2f, 4f, 30f)).single().parametros[0])
        assertEquals(4f, Herramienta.PASO_ALTO.pasos(floatArrayOf(100f, 1f)).single().parametros[1])
        val picos = Herramienta.PICOS.pasos(floatArrayOf(-3f, -1f))
        assertEquals(listOf(TipoDsp.DECLIP, TipoDsp.LIMITADOR), picos.map { it.tipo })
        // Silencios: el DSP espera [umbral, mínimo, dejar].
        assertArrayEquals(floatArrayOf(0f, 1000f, 500f), Herramienta.SILENCIOS.pasos(floatArrayOf(1000f, 500f, 0f)).single().parametros, 0f)
    }

    @Test fun valoresSeGuardanYCompletan() {
        val v = floatArrayOf(12f, 1.5f, 0.5f)
        assertArrayEquals(v, Herramienta.valoresDeJson(Herramienta.valoresAJson(v)), 0f)
        assertEquals(3, Herramienta.completar(Herramienta.RUIDO, floatArrayOf(10f)).size)
        assertEquals(0, Herramienta.valoresDeJson("x").size)
    }

    @Test fun mejorarAutomaticamenteSegunElAnalisis() {
        val limpio = AnalisisAudio(-18f, -3f, -70f, -20f, 50f, 0f, 0f, 0f, 0f)
        assertEquals(listOf(Herramienta.PASO_ALTO, Herramienta.REALCE, Herramienta.NORMALIZAR), AutoMejora.cadena(limpio).map { it.herramienta })
        val malo = AnalisisAudio(-30f, 0f, -35f, -25f, 10f, 60f, 20f, 1.2f, 30f)
        val c = AutoMejora.cadena(malo)
        assertEquals(
            listOf(Herramienta.ZUMBIDO, Herramienta.PASO_ALTO, Herramienta.PICOS, Herramienta.CLICS, Herramienta.VOZ_IA, Herramienta.REALCE, Herramienta.NORMALIZAR),
            c.map { it.herramienta },
        )
        assertEquals(2f, c.first().valores[0])   // 60 Hz
        assertArrayEquals(Herramienta.VOZ_IA.niveles[2].valores, c.first { it.herramienta == Herramienta.VOZ_IA }.valores, 0f)
        assertNull(AnalisisAudio.de(floatArrayOf(1f)))
    }
}
