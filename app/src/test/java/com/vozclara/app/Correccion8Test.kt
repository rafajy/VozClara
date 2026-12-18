package com.vozclara.app

import com.vozclara.app.datos.ajustes.MedicionVoz
import com.vozclara.app.motores.asr.Cpu
import com.vozclara.app.motores.asr.EstimacionTiempo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Corrección 8: hilos según los núcleos permitidos ahora y velocidad de los trabajos reales. */
class Correccion8Test {
    private val grandes = listOf(4, 5, 6, 7)

    @Test fun listaDeNucleos() {
        assertEquals((0..7).toList(), Cpu.parsearLista("0-7"))
        assertEquals(listOf(0, 1, 2, 5), Cpu.parsearLista("0-2,5"))
        assertEquals(listOf(3), Cpu.parsearLista("3"))
    }

    @Test fun hilosSegunNucleosPermitidos() {
        // En primer plano (8 permitidos): los 4 grandes.
        assertEquals(4, Cpu.hilosPara(4, (0..7).toList(), grandes))
        // Pantalla apagada con solo los 4 pequeños: uno libre para el resto de la app.
        assertEquals(3, Cpu.hilosPara(4, (0..3).toList(), grandes))
        // 3 permitidos (el «3 CPU» que avisó sherpa-onnx): 2 hilos.
        assertEquals(2, Cpu.hilosPara(4, listOf(0, 1, 2), grandes))
        // Uno solo: 1 hilo.
        assertEquals(1, Cpu.hilosPara(4, listOf(0), grandes))
        // Grandes y pequeños de sobra: no se pasa de lo pedido.
        assertEquals(2, Cpu.hilosPara(2, (0..7).toList(), grandes))
        // Sin datos: lo pedido.
        assertEquals(4, Cpu.hilosPara(4, emptyList(), grandes))
        // 2 grandes + 2 pequeños permitidos: los 2 grandes (los hilos esperan al más lento).
        assertEquals(2, Cpu.hilosPara(4, listOf(0, 1, 4, 5), grandes))
    }

    @Test fun velocidadMedidaPrefiereLasReales() {
        val m = "parakeet"
        assertNull(EstimacionTiempo.velocidadMedida(m, emptyList()))
        // Solo la prueba (23,6× en primer plano): la mitad.
        val prueba = MedicionVoz(m, 10, 23.6f, 4)
        assertEquals(11.8f, EstimacionTiempo.velocidadMedida(m, listOf(prueba))!!, 0.001f)
        // Con reales: la mediana de las 3 últimas (la más antigua de 4 no cuenta).
        val reales = listOf(
            MedicionVoz(m, 1, 50f, 4, real = true), MedicionVoz(m, 2, 1f, 4, real = true),
            MedicionVoz(m, 3, 9f, 4, real = true), MedicionVoz(m, 4, 6f, 4, real = true),
        )
        assertEquals(6f, EstimacionTiempo.velocidadMedida(m, reales + prueba)!!, 0.001f)
        // Otro modelo no cuenta.
        assertNull(EstimacionTiempo.velocidadMedida("otro", reales))
    }
}
