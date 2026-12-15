package com.vozclara.app

import com.vozclara.app.reproductor.LogicaReproductor
import com.vozclara.app.reproductor.numeroVelocidad
import org.junit.Assert.assertEquals
import org.junit.Test

class ReproductorTest {
    @Test fun saltarNoSaleDelAudio() {
        assertEquals(0L, LogicaReproductor.saltar(4_000, -10_000, 60_000))
        assertEquals(60_000L, LogicaReproductor.saltar(55_000, 10_000, 60_000))
        assertEquals(25_000L, LogicaReproductor.saltar(15_000, 10_000, 60_000))
        // Duración aún desconocida: solo se limita por abajo.
        assertEquals(20_000L, LogicaReproductor.saltar(10_000, 10_000, 0))
    }

    @Test fun fraccionYPosicion() {
        assertEquals(30_000L, LogicaReproductor.posicionDeFraccion(0.5f, 60_000))
        assertEquals(60_000L, LogicaReproductor.posicionDeFraccion(1.7f, 60_000))
        assertEquals(0L, LogicaReproductor.posicionDeFraccion(-0.2f, 60_000))
        assertEquals(0.25f, LogicaReproductor.fraccion(15_000, 60_000), 1e-6f)
        assertEquals(0f, LogicaReproductor.fraccion(15_000, 0), 0f)
        assertEquals(1f, LogicaReproductor.fraccion(90_000, 60_000), 0f)
    }

    @Test fun duracionUsaLaGuardadaSiElReproductorNoLaSabe() {
        assertEquals(42_000L, LogicaReproductor.duracion(androidx.media3.common.C.TIME_UNSET, 42_000))
        assertEquals(41_500L, LogicaReproductor.duracion(41_500, 42_000))
    }

    @Test fun velocidadesConComaDecimal() {
        assertEquals("1", numeroVelocidad(1f))
        assertEquals("0,5", numeroVelocidad(0.5f))
        assertEquals("0,75", numeroVelocidad(0.75f))
        assertEquals("2", numeroVelocidad(2f))
        assertEquals(listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f), LogicaReproductor.VELOCIDADES)
    }
}
