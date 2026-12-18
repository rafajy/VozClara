package com.vozclara.app

import com.vozclara.app.motores.mejora.BandaCompleta
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

/** Bloque 7: banda alta conservada con los modelos de mejora de 16 kHz. */
class BandaCompletaTest {

    private fun ruido(n: Int, nivel: Float, semilla: Int = 1): FloatArray {
        val r = Random(semilla)
        return FloatArray(n) { (r.nextFloat() * 2 - 1) * nivel }
    }

    @Test
    fun conGananciaUnoReconstruyeElOriginal() {
        val x = ruido(4_800, 0.5f)
        val baja = FloatArray(x.size) { x[it] * 0.3f }
        val y = BandaCompleta.reconstruir(x, baja, baja, FloatArray(10) { 1f }, 48_000, 16_000)
        assertArrayEquals(x, y, 1e-6f)
    }

    @Test
    fun gananciaCeroDejaSoloLaSalidaDelModelo() {
        val x = ruido(4_800, 0.5f)
        val mejorada = FloatArray(x.size) { 0.01f }
        val y = BandaCompleta.reconstruir(x, FloatArray(x.size), mejorada, FloatArray(10), 48_000, 16_000)
        assertTrue(y.all { it == 0.01f })
    }

    @Test
    fun gananciaDelModeloEntreCuatroYOchoKhz() {
        // Tono de 6 kHz a 16 kHz atenuado por 10 por el «modelo»; sin banda alta que limite.
        val n = 16_000
        val x = FloatArray(n) { (0.5 * sin(2 * PI * 6_000 * it / 16_000.0)).toFloat() }
        val e = FloatArray(n) { x[it] * 0.1f }
        val alta = FloatArray(n * 3)  // sin banda alta: la ganancia de Wiener no limita
        val g = BandaCompleta.ganancias(x, e, alta, 48_000, 16_000, 0f)
        assertEquals(100, g.size)
        // Tras el arranque del filtro, ≈0,1 (sube al momento y baja con suavidad: la primera trama queda alta).
        assertEquals(0.1f, g[50], 0.02f)
        // El suelo manda si la ganancia es menor.
        assertEquals(0.3f, BandaCompleta.ganancias(x, e, alta, 48_000, 16_000, 0.3f)[50], 1e-6f)
    }

    @Test
    fun pisoDeRuidoQuitaElSiseoYConservaLasSibilantes() {
        // Banda alta: siseo constante y una «sibilante» 20 dB más fuerte en las tramas 200–219 (480 muestras por trama).
        val paso = 480; val tramas = 400
        val alta = ruido(paso * tramas, 0.01f, 7)
        for (i in 200 * paso until 220 * paso) alta[i] *= 10f
        val g = BandaCompleta.gananciaPiso(alta, paso.toDouble(), tramas)
        assertTrue("siseo: ${g[100]}", g[100] < 0.2f)
        assertTrue("siseo: ${g[350]}", g[350] < 0.2f)
        assertTrue("sibilante: ${g[210]}", g[210] > 0.95f)
    }

    @Test
    fun sinBandaAltaNoSeAtenua() {
        val g = BandaCompleta.gananciaPiso(FloatArray(4_800), 480.0, 10)
        assertTrue(g.all { it == 1f })
    }
}
