package com.vozclara.app

import com.vozclara.app.comun.ModoUso
import com.vozclara.app.motores.asr.AjustesTranscripcion
import com.vozclara.app.motores.asr.ContextoNube
import com.vozclara.app.motores.asr.Eleccion
import com.vozclara.app.motores.asr.SelectorMotores
import com.vozclara.app.motores.modelos.CatalogoModelos
import com.vozclara.app.resumen.LineaTranscripcion
import com.vozclara.app.resumen.Prompts
import com.vozclara.app.tratamiento.MotorTratamiento
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Bloque 1 del análisis de rendimiento: haz en audios largos, espacio del tratamiento, dual mono y tokens. */
class RendimientoTest {
    private val c = CatalogoModelos.desdeTexto(File("src/main/assets/catalogo_modelos.json").readText())
    private fun haz(modo: ModoUso, a: AjustesTranscripcion, minutos: Long) =
        (SelectorMotores.elegir(modo, a, c, { it == "ggml-large-v3-turbo-q5_0" }, 4, ContextoNube(duracionMs = minutos * 60_000)) as Eleccion.Local).opciones.haz

    @Test fun equilibradoUsaHaz1SoloEnAudiosLargos() {
        assertEquals(3, haz(ModoUso.SIMPLE, AjustesTranscripcion(), 30))
        assertEquals(1, haz(ModoUso.SIMPLE, AjustesTranscripcion(), 31))
        // En Avanzado manda el haz elegido.
        assertEquals(4, haz(ModoUso.AVANZADO, AjustesTranscripcion(haz = 4), 120))
    }

    @Test fun espacioDelTratamiento() {
        // 1 h estéreo a 48 kHz: float32 = 1,38 GB (+5 %) → 2 × f32 + WAV + 64 MB ≈ 3,5 GB.
        val n = MotorTratamiento.espacioNecesario(3_600_000, 48_000, 2)
        val f32 = 3_600_000L * 105 / 100 * 48 * 2 * 4
        assertEquals(f32 * 2 + f32 / 2 + (64L shl 20), n)
        // Sin datos se supone 48 kHz estéreo.
        assertEquals(n, MotorTratamiento.espacioNecesario(3_600_000, 0, 0))
        assertTrue(MotorTratamiento.espacioNecesario(3_600_000, 16_000, 1) < n / 5)
    }

    @Test fun dualMono() {
        val n = 1000
        val igual = FloatArray(n * 2) { i -> kotlin.math.sin((i / 2) * 0.05f) * 0.5f }
        assertTrue(MotorTratamiento.canalesCasiIguales(igual, 2))
        val casi = FloatArray(n * 2) { i -> igual[i] * if (i % 2 == 1) 1.01f else 1f }
        assertTrue(MotorTratamiento.canalesCasiIguales(casi, 2))
        val estereo = FloatArray(n * 2) { i -> if (i % 2 == 0) igual[i] else kotlin.math.cos((i / 2) * 0.031f) * 0.5f }
        assertFalse(MotorTratamiento.canalesCasiIguales(estereo, 2))
        assertTrue(MotorTratamiento.canalesCasiIguales(FloatArray(20), 2)) // silencio digital
    }

    @Test fun tokensYTroceoCoherentes() {
        assertEquals(1000, Prompts.tokens("a".repeat(3500)))
        assertEquals(3500, Prompts.caracteres(1000))
        // Una línea enorme se parte en trozos que caben.
        val l = LineaTranscripcion(0, ("palabra ".repeat(3000)).trim())
        Prompts.trocear(listOf(l), 500).flatten().forEach { assertTrue(Prompts.tokens(it.texto) <= 500) }
    }
}
