package com.vozclara.app

import com.vozclara.app.captura.AjustesGrabacion
import com.vozclara.app.comun.ModoUso
import com.vozclara.app.motores.asr.ContextoNube
import com.vozclara.app.motores.asr.MotorElegido
import com.vozclara.app.motores.asr.MotorWhisperLocal
import com.vozclara.app.motores.asr.vivo.AcumuladorVivo
import com.vozclara.app.motores.asr.vivo.EleccionVivo
import com.vozclara.app.motores.asr.vivo.EventoVivo
import com.vozclara.app.motores.asr.vivo.MotorVivoSherpa
import com.vozclara.app.motores.asr.vivo.SelectorVivo
import com.vozclara.app.motores.modelos.CalidadAsr
import com.vozclara.app.motores.modelos.CatalogoModelos
import com.vozclara.app.motores.modelos.ModeloWhisper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Corrección 10: whisper q8_0, FastConformer español y Kroko en streaming para el vivo. */
class Correccion10Test {
    private val c = CatalogoModelos.desdeTexto(File("src/main/assets/catalogo_modelos.json").readText())
    private val kroko = c.vivo.single { it.id == "kroko-es-streaming" }
    private val parakeet = c.whisper.first { it.motor == ModeloWhisper.MOTOR_PARAKEET }

    @Test fun catalogoTraeLosModelosNuevosVerificados() {
        // Base y Small en q8_0 (más rápidos que q5_1 en ARM y algo más precisos); los q5_1 quedan para Avanzado.
        for (id in listOf("ggml-base-q8_0", "ggml-small-q8_0")) {
            val m = c.whisper.single { it.id == id }
            assertTrue(m.esWhisper); assertFalse(m.soloAvanzado); assertEquals(64, m.sha256.length)
            assertTrue(m.url.startsWith("https://huggingface.co/ggerganov/whisper.cpp/resolve/main/"))
        }
        assertTrue(c.whisper.filter { it.id.endsWith("q5_1") }.all { it.soloAvanzado })
        // «Rápido» sin Parakeet: whisper Base q8_0.
        assertEquals("ggml-base-q8_0", c.whisper.first { it.calidad == CalidadAsr.RAPIDO && !it.soloAvanzado && it.esWhisper }.id)

        val fc = c.whisper.single { it.motor == ModeloWhisper.MOTOR_NEMO_CTC }
        assertTrue(fc.esSherpa); assertFalse(fc.esWhisper)
        assertEquals(listOf("model.int8.onnx", "tokens.txt"), fc.archivos.map { it.nombre })

        assertEquals(ModeloWhisper.MOTOR_STREAMING, kroko.motor)
        assertFalse(kroko.esWhisper); assertFalse(kroko.esSherpa)
        assertEquals(listOf("encoder.onnx", "decoder.onnx", "joiner.onnx", "tokens.txt"), kroko.archivos.map { it.nombre })
        assertTrue(kroko in c.todos)
        for (m in listOf(fc, kroko)) {
            assertEquals(m.bytes, m.archivos.sumOf { it.bytes })
            m.archivos.forEach { assertEquals(64, it.sha256.length); assertTrue(it.url.startsWith("https://huggingface.co/csukuangfj/")) }
        }
        // El vivo no está en la lista de transcribir archivos (no se elige para ellos).
        assertFalse(c.whisper.any { it.id == kroko.id })
    }

    private fun elegir(modo: ModoUso, g: AjustesGrabacion, vararg inst: String) =
        SelectorVivo.elegir(modo, g, c, { it in inst }, ContextoNube())

    @Test fun elVivoPrefiereKrokoYRepasaConParakeet() {
        // Con Kroko y whisper descargados, Kroko aunque whisper sea «Rápido».
        val e = elegir(ModoUso.SIMPLE, AjustesGrabacion(), kroko.id, "ggml-base-q8_0", parakeet.id)
        assertEquals(kroko.id, (e as EleccionVivo.Local).modelo.id)
        val cfg = SelectorVivo.config(e, AjustesGrabacion(), ModoUso.SIMPLE, "", 4, "", c) { it in setOf(kroko.id, parakeet.id) }!!
        assertEquals(MotorVivoSherpa.ID, cfg.motor)
        assertEquals(parakeet.id, cfg.repaso)
        // Sin Parakeet o con el repaso apagado, sin repaso (el FastConformer no sirve: acierta menos que Kroko).
        val fc = c.whisper.single { it.motor == ModeloWhisper.MOTOR_NEMO_CTC }.id
        assertNull(SelectorVivo.config(e, AjustesGrabacion(), ModoUso.SIMPLE, "", 4, "", c) { it in setOf(kroko.id, fc) }!!.repaso)
        // El interruptor solo se ve (y se respeta) en Avanzado; en Simple el repaso va siempre.
        assertNull(SelectorVivo.config(e, AjustesGrabacion(vivoRepaso = false), ModoUso.AVANZADO, "", 4, "", c) { true }!!.repaso)
        assertEquals("parakeet-ultra-int8", SelectorVivo.config(e, AjustesGrabacion(vivoRepaso = false), ModoUso.SIMPLE, "", 4, "", c) { true }!!.repaso)

        // Elegido whisper a mano en Avanzado: whisper, sin repaso.
        val g = AjustesGrabacion(vivoModelo = "ggml-base-q8_0", vivoMotor = MotorElegido.LOCAL)
        val w = elegir(ModoUso.AVANZADO, g, kroko.id, "ggml-base-q8_0")
        assertEquals("ggml-base-q8_0", (w as EleccionVivo.Local).modelo.id)
        val cw = SelectorVivo.config(w, g, ModoUso.AVANZADO, "", 4, "", c) { true }!!
        assertEquals(MotorWhisperLocal.ID, cw.motor); assertNull(cw.repaso)

        // Solo whisper: como antes.
        assertEquals("ggml-base-q8_0", (elegir(ModoUso.SIMPLE, AjustesGrabacion(), "ggml-base-q8_0") as EleccionVivo.Local).modelo.id)
        // Ni Parakeet ni el FastConformer sirven para el vivo.
        assertTrue(elegir(ModoUso.SIMPLE, AjustesGrabacion(), parakeet.id, fc) is EleccionVivo.NoDisponible)
    }

    @Test fun elRepasoSustituyeLaFraseSinBorrarElProvisional() {
        val a = AcumuladorVivo()
        a.aplicar(EventoVivo.Final("Hola que tal.", 0, 1_500, id = "k1"), 1_500)
        a.provisional("y ahora")
        // Llega el repaso de la primera frase mientras se habla la segunda.
        a.aplicar(EventoVivo.Final("Hola, ¿qué tal?", 0, 1_500, id = "k1"), 3_000)
        assertEquals("Hola, ¿qué tal?", a.texto().confirmado)
        assertEquals("y ahora", a.texto().provisional)
        // Una frase nueva sí cierra el provisional.
        a.aplicar(EventoVivo.Final("Y ahora otra.", 2_000, 3_500, id = "k2"), 3_500)
        assertEquals("", a.texto().provisional)
        assertEquals(2, a.segmentos().size)
    }
}
