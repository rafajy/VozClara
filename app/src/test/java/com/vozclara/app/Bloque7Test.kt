package com.vozclara.app

import com.vozclara.app.motores.llm.MotorLlmLocal
import com.vozclara.app.motores.llm.PeticionLlm
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Bloque 7: contexto de Gemma a medida de cada petición. */
class Bloque7Test {

    @Test
    fun contextoElMenorQueCabe() {
        assertEquals(4_096, MotorLlmLocal.contextoPara(1_000, 16_384))
        assertEquals(6_144, MotorLlmLocal.contextoPara(4_715, 16_384))
        assertEquals(8_192, MotorLlmLocal.contextoPara(8_192, 16_384))
        assertEquals(12_288, MotorLlmLocal.contextoPara(8_193, 16_384))
        assertEquals(16_384, MotorLlmLocal.contextoPara(15_000, 16_384))
        // Más de lo que cabe: el máximo (como antes del bloque 7).
        assertEquals(16_384, MotorLlmLocal.contextoPara(20_000, 16_384))
        // Móvil con 8k como máximo: nunca más de 8k.
        assertEquals(8_192, MotorLlmLocal.contextoPara(10_000, 8_192))
        assertEquals(6_144, MotorLlmLocal.contextoPara(5_000, 8_192))
    }

    @Test
    fun fichasNecesariasCuentaEntradaSalidaYPlantilla() {
        val pet = PeticionLlm(sistema = "a".repeat(70), usuario = "b".repeat(7_000), maxTokensSalida = 1_650)
        // (7.070 × 2 + 6) / 7 = 2.020 de texto, + 10 % = 2.222, + 1.650 de salida + 256 de plantilla.
        assertEquals(2_222 + 1_650 + 256, MotorLlmLocal.fichasNecesarias(pet))
    }

    @Test
    fun recargaSoloSiNoCabeOSobraMucho() {
        // No cabe: siempre.
        assertTrue(MotorLlmLocal.recargar(cargado = 6_144, objetivo = 8_192, necesarias = 7_000, salida = 100))
        // Cabe y no se pide ajustar (el chat pasa salida 0): no.
        assertFalse(MotorLlmLocal.recargar(cargado = 16_384, objetivo = 4_096, necesarias = 3_000, salida = 0))
        // Cabe, salida larga y el cargado dobla el necesario: sí (escribe mucho más deprisa).
        assertTrue(MotorLlmLocal.recargar(cargado = 16_384, objetivo = 6_144, necesarias = 4_700, salida = 1_650))
        // Cabe, salida larga pero la diferencia es pequeña: no (la recarga cuesta ≈7 s).
        assertFalse(MotorLlmLocal.recargar(cargado = 8_192, objetivo = 6_144, necesarias = 4_700, salida = 1_650))
        // Petición mayor que el máximo y cargado con el máximo: no.
        assertFalse(MotorLlmLocal.recargar(cargado = 16_384, objetivo = 16_384, necesarias = 20_000, salida = 1_650))
    }

    @Test
    fun precargaConElContextoDelResumenPrevisto() {
        // 10 min de audio: ≈5.350 fichas → 6k (lo mismo que pide el resumen «Medio» de largo_10min).
        val diez = MotorLlmLocal.fichasPrevistasResumen(600_000)
        assertEquals(6_144, MotorLlmLocal.contextoPara(diez, 16_384))
        // 30 min: 12k; 1 h o más: el máximo.
        assertEquals(12_288, MotorLlmLocal.contextoPara(MotorLlmLocal.fichasPrevistasResumen(1_800_000), 16_384))
        assertEquals(16_384, MotorLlmLocal.contextoPara(MotorLlmLocal.fichasPrevistasResumen(3_600_000), 16_384))
        assertEquals(2_350, MotorLlmLocal.fichasPrevistasResumen(-5))
        // Con «Detallado» (3.000 de salida) 10 min ya piden 8k.
        assertEquals(8_192, MotorLlmLocal.contextoPara(MotorLlmLocal.fichasPrevistasResumen(600_000, 3_000), 16_384))
    }
}
