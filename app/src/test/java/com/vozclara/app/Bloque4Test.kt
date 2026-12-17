package com.vozclara.app

import com.vozclara.app.comun.ModoUso
import com.vozclara.app.motores.asr.AjustesTranscripcion
import com.vozclara.app.motores.asr.Eleccion
import com.vozclara.app.motores.asr.EstimacionTiempo
import com.vozclara.app.motores.asr.SelectorMotores
import com.vozclara.app.motores.asr.TextoAsr
import com.vozclara.app.motores.asr.TextoParakeet
import com.vozclara.app.motores.asr.vivo.SelectorVivo
import com.vozclara.app.motores.modelos.CalidadAsr
import com.vozclara.app.motores.modelos.CatalogoModelos
import com.vozclara.app.motores.modelos.ModeloWhisper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Bloque 4 de rendimiento: Parakeet (catálogo, elección, tramos, palabras y frases). */
class Bloque4Test {
    private val c = CatalogoModelos.desdeTexto(File("src/main/assets/catalogo_modelos.json").readText())
    private val parakeet = c.whisper.first { it.motor == ModeloWhisper.MOTOR_PARAKEET }

    @Test fun catalogoTraeParakeetMultiarchivo() {
        assertTrue(parakeet.multiarchivo)
        assertFalse(parakeet.esWhisper)
        assertEquals(listOf("encoder.int8.onnx", "decoder.int8.onnx", "joiner.int8.onnx", "tokens.txt"), parakeet.archivos.map { it.nombre })
        assertEquals(parakeet.bytes, parakeet.archivos.sumOf { it.bytes })
        parakeet.archivos.forEach {
            assertTrue(it.url.startsWith("https://huggingface.co/csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8/resolve/main/"))
            assertEquals(64, it.sha256.length)
        }
        // El predeterminado global sigue siendo turbo q8_0; Parakeet es el recomendado de «Rápido».
        assertEquals("ggml-large-v3-turbo-q8_0", CatalogoModelos.predeterminado(c).id)
        assertEquals(parakeet.id, CatalogoModelos.paraCalidad(c, CalidadAsr.RAPIDO)?.id)
        assertEquals(8f, EstimacionTiempo.velocidad(parakeet, emptyList()))
    }

    @Test fun simpleUsaParakeetSiEstaDescargadoYNoHayVocabulario() {
        fun elegir(a: AjustesTranscripcion, vararg inst: String) =
            (SelectorMotores.elegir(ModoUso.SIMPLE, a, c, { it in inst }, 4) as Eleccion.Local).opciones.modelo
        assertEquals(parakeet.id, elegir(AjustesTranscripcion(), parakeet.id, "ggml-large-v3-turbo-q8_0"))
        // Con vocabulario propio (Parakeet no usa prompt) o con un modelo elegido en Ajustes, whisper.
        assertEquals("ggml-large-v3-turbo-q8_0", elegir(AjustesTranscripcion(vocabulario = "ONU"), parakeet.id, "ggml-large-v3-turbo-q8_0"))
        assertEquals("ggml-large-v3-turbo-q8_0", elegir(AjustesTranscripcion(modelo = "ggml-large-v3-turbo-q8_0"), parakeet.id, "ggml-large-v3-turbo-q8_0"))
        // Medio «Rápido»: Parakeet si está.
        val medio = SelectorMotores.elegir(ModoUso.MEDIO, AjustesTranscripcion(calidad = CalidadAsr.RAPIDO), c, { it == parakeet.id || it == "ggml-base-q5_1" }, 4)
        assertEquals(parakeet.id, (medio as Eleccion.Local).opciones.modelo)
        // Con vocabulario: Medio «Rápido» usa un Whisper rápido descargado; Simple sin turbo, el mejor Whisper.
        val conVocab = AjustesTranscripcion(calidad = CalidadAsr.RAPIDO, vocabulario = "ONU")
        val m2 = SelectorMotores.elegir(ModoUso.MEDIO, conVocab, c, { it == parakeet.id || it == "ggml-base-q5_1" }, 4)
        assertEquals("ggml-base-q5_1", (m2 as Eleccion.Local).opciones.modelo)
        assertEquals("ggml-small-q5_1", elegir(AjustesTranscripcion(vocabulario = "ONU"), parakeet.id, "ggml-small-q5_1"))
        // Solo Parakeet descargado: se usa aunque haya vocabulario (mejor que pedir una descarga).
        assertEquals(parakeet.id, elegir(AjustesTranscripcion(vocabulario = "ONU"), parakeet.id))
    }

    @Test fun elVivoNoUsaParakeet() {
        val e = SelectorVivo.elegir(ModoUso.AVANZADO, com.vozclara.app.captura.AjustesGrabacion(), c, { it == parakeet.id || it == "ggml-base-q5_1" },
            com.vozclara.app.motores.asr.ContextoNube())
        assertTrue(e.toString(), !e.toString().contains(parakeet.id))
    }

    @Test fun tramosDeVozUnenPausasCortasYPartenLosLargos() {
        val v = 512; val fs = 16_000
        fun ventanas(ms: Int) = ms * fs / 1000 / v
        // 3 s de voz, 0,3 s de pausa (se une), 2 s de voz, 1 s de silencio (corta), 40 s de voz (se parte en ≤ 25 s).
        val probs = ArrayList<Float>()
        repeat(ventanas(3000)) { probs += 0.9f }; repeat(ventanas(300)) { probs += 0.1f }; repeat(ventanas(2000)) { probs += 0.9f }
        repeat(ventanas(1000)) { probs += 0.05f }
        val inicioLargo = probs.size
        repeat(ventanas(40_000)) { k -> probs += if (k == ventanas(20_000)) 0.4f else 0.9f }
        val p = probs.toFloatArray()
        val total = p.size * v
        val t = TextoParakeet.tramos(p, FloatArray(p.size) { 0.1f }, total, v, fs)
        assertEquals(3, t.size)
        assertEquals(0, t[0].first)
        // El largo se corta en la ventana menos «vocal» (a los 20 s), sin margen en el corte.
        assertEquals((inicioLargo + ventanas(20_000)) * v, t[1].second)
        assertEquals(t[1].second, t[2].first)
        t.forEach { assertTrue("${it.second - it.first}", (it.second - it.first) <= 25_000 * fs / 1000 + 2 * 200 * fs / 1000) }
        // Sin voz → nada; sin VAD (todo 1) → todo el tramo en trozos.
        assertTrue(TextoParakeet.tramos(FloatArray(100) { 0f }, FloatArray(100), 100 * v, v, fs).isEmpty())
        val sinVad = TextoParakeet.tramos(FloatArray(ventanas(60_000)) { 1f }, FloatArray(ventanas(60_000)), ventanas(60_000) * v, v, fs)
        assertEquals(0, sinVad.first().first)
        assertEquals(ventanas(60_000) * v, sinVad.last().second)
    }

    @Test fun palabrasYFrasesDesdeLasFichas() {
        val fichas = arrayOf(" Bu", "en", "os", " dí", "as", ".", " ¿", "Qué", " tal", "?", " Bien", ".")
        val tiempos = floatArrayOf(0f, 0.24f, 0.4f, 0.56f, 0.64f, 0.8f, 3.0f, 3.1f, 3.3f, 3.5f, 3.6f, 3.9f)
        val ps = TextoParakeet.palabras(fichas, tiempos, FloatArray(0), 10_000, 14_500)
        assertEquals(listOf(" Buenos", " días.", " ¿Qué", " tal?", " Bien."), ps.map { it.texto })
        assertEquals(10_000L, ps[0].inicioMs)
        assertEquals(10_560L, ps[1].inicioMs)
        assertTrue(ps.zipWithNext().all { (a, b) -> a.finMs <= b.inicioMs })
        assertTrue(ps.last().finMs <= 14_500)
        assertEquals("Buenos días. ¿Qué tal? Bien.", TextoAsr.unir(ps))
        // Frases: «Buenos días.» dura < 1,5 s pero hay una pausa de > 1,2 s después; «¿Qué tal?» también < 1,5 s → sigue.
        val f = TextoParakeet.segmentos(ps)
        assertEquals(listOf("Buenos días.", "¿Qué tal? Bien."), f.map { TextoAsr.unir(it) })
    }
}
