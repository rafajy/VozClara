package com.vozclara.app

import com.vozclara.app.captura.AjustesGrabacion
import com.vozclara.app.motores.asr.ContextoNube
import com.vozclara.app.motores.asr.TextoParakeet
import com.vozclara.app.motores.asr.vivo.EleccionVivo
import com.vozclara.app.motores.asr.vivo.MotorVivoSherpa
import com.vozclara.app.motores.asr.vivo.MotorVivoVosk
import com.vozclara.app.motores.asr.vivo.SelectorVivo
import com.vozclara.app.comun.ModoUso
import com.vozclara.app.motores.laboratorio.LogicaLaboratorio
import com.vozclara.app.motores.modelos.CatalogoModelos
import com.vozclara.app.motores.modelos.ModeloWhisper
import com.vozclara.app.motores.modelos.PaqueteModelo
import com.vozclara.app.motores.modelos.Paquetes
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.random.Random

/** Corrección 11: modelos nuevos, paquetes, motores en vivo, laboratorio de modelos. */
class Correccion11Test {
    private val c = CatalogoModelos.desdeTexto(File("src/main/assets/catalogo_modelos.json").readText())

    @Test fun catalogoConLosModelosNuevosVerificados() {
        val ids = c.todos.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        for (id in listOf("parakeet-ultra-int8", "parakeet-redux-int8", "nemotron-unified-0.6b", "fastconformer-transducer-es-int8",
            "canary-180m-flash-int8", "moonshine-base-es", "qwen3-asr-0.6b-int8", "omnilingual-300m-ctc-int8", "ggml-tiny-q8_0")) {
            val m = c.whisper.single { it.id == id }
            assertFalse(id, m.esVivo)
            assertTrue(id, m.esWhisper || m.esSherpa)
        }
        for (id in listOf("kroko-es-streaming", "nemotron-3.5-streaming-560ms", "moonshine-tiny-streaming-es", "moonshine-small-streaming-es",
            "vosk-small-es-0.42", "vosk-es-0.42")) {
            val m = c.vivo.single { it.id == id }
            assertTrue(id, m.esVivo); assertFalse(id, m.esSherpa)
        }
        // Todo lo descargable con tamaño y SHA-256; los de varios archivos suman su tamaño; los paquetes, su URL https.
        for (m in c.todos) {
            when {
                m.paquete != null -> {
                    assertEquals(m.id, 64, m.paquete!!.sha256.length)
                    assertTrue(m.id, m.paquete!!.url.startsWith("https://"))
                    assertTrue(m.id, m.paquete!!.formato in setOf(PaqueteModelo.ZIP, PaqueteModelo.TAR_BZ2))
                    assertTrue(m.multiarchivo)
                }
                m.archivos.isNotEmpty() -> {
                    assertEquals(m.id, m.bytes, m.archivos.sumOf { it.bytes })
                    m.archivos.forEach { a -> assertEquals("${m.id}/${a.nombre}", 64, a.sha256.length); assertTrue(a.url.startsWith("https://")) }
                }
                else -> { assertEquals(m.id, 64, m.sha256.length); assertTrue(m.bytes > 0) }
            }
        }
        // El FastConformer CTC (inventa palabras en conversaciones reales) queda para Avanzado con aviso.
        val ctc = c.whisper.single { it.motor == ModeloWhisper.MOTOR_NEMO_CTC }
        assertTrue(ctc.soloAvanzado); assertTrue("aviso_inventa" in ctc.notas)
        // Qwen3 lleva su tokenizador en una subcarpeta.
        assertTrue(c.whisper.single { it.id == "qwen3-asr-0.6b-int8" }.archivos.any { it.nombre.startsWith("tokenizer/") })
    }

    private fun elegir(modo: ModoUso, g: AjustesGrabacion, vararg inst: String) =
        SelectorVivo.elegir(modo, g, c, { it in inst }, ContextoNube())

    @Test fun losModelosEnVivoNuevosVanPorElMotorPorFrasesConRepasoRapido() {
        for (id in listOf("vosk-small-es-0.42", "moonshine-tiny-streaming-es", "nemotron-3.5-streaming-560ms")) {
            val e = elegir(ModoUso.AVANZADO, AjustesGrabacion(vivoModelo = id), id, "parakeet-ultra-int8", "nemotron-unified-0.6b")
            assertEquals(id, (e as EleccionVivo.Local).modelo.id)
            val cfg = SelectorVivo.config(e, AjustesGrabacion(), ModoUso.AVANZADO, "", 4, "", c) { it in setOf(id, "parakeet-ultra-int8", "nemotron-unified-0.6b") }!!
            assertEquals(MotorVivoSherpa.ID, cfg.motor)
            // Repaso con el Parakeet rápido más preciso, nunca con Nemotron Unified (preciso pero lento por frase).
            assertEquals("parakeet-ultra-int8", cfg.repaso)
        }
        // Sin Kroko, el automático no coge el primero del catálogo (Moonshine Small, lento) sino el rápido más preciso.
        assertEquals("moonshine-tiny-streaming-es", (elegir(ModoUso.SIMPLE, AjustesGrabacion(), "moonshine-small-streaming-es",
            "nemotron-3.5-streaming-560ms", "vosk-small-es-0.42", "moonshine-tiny-streaming-es") as EleccionVivo.Local).modelo.id)
        // Automático: Kroko primero (el primero de la lista en vivo).
        assertEquals("kroko-es-streaming", (elegir(ModoUso.SIMPLE, AjustesGrabacion(), "vosk-small-es-0.42", "kroko-es-streaming") as EleccionVivo.Local).modelo.id)
    }

    @Test fun palabrasRepartidasCubrenElTrozo() {
        val p = TextoParakeet.palabrasRepartidas("Hola qué tal estás", 1000, 3000)
        assertEquals(4, p.size)
        assertEquals(1000, p.first().inicioMs); assertEquals(3000, p.last().finMs)
        assertTrue(p.zipWithNext().all { (a, b) -> a.finMs == b.inicioMs && a.inicioMs < a.finMs })
        assertTrue(TextoParakeet.palabrasRepartidas("  ", 0, 100).isEmpty())
    }

    @Test fun voskPalabrasYTexto() {
        val j = """{"result":[{"conf":0.9,"end":1.5,"start":1.0,"word":"hola"},{"conf":0.8,"end":2.0,"start":1.6,"word":"mundo"}],"text":"hola mundo"}"""
        val ps = MotorVivoVosk.palabras(Json.parseToJsonElement(j).jsonObject)
        assertEquals(listOf(" Hola", " mundo"), ps.map { it.texto })
        assertEquals(1000L, ps[0].inicioMs); assertEquals(2000L, ps[1].finMs)
        assertEquals("hola mundo", MotorVivoVosk.texto(j, "text"))
        assertEquals("", MotorVivoVosk.texto("""{"partial" : ""}""", "partial"))
        assertEquals("", MotorVivoVosk.texto("no es json", "text"))
    }

    @Test fun paquetesZipYTarBz2SinSalirDeLaCarpeta() {
        val tmp = File(System.getProperty("java.io.tmpdir"), "vozclara_c11_" + System.nanoTime()).apply { mkdirs() }
        try {
            val zip = File(tmp, "m.zip")
            ZipOutputStream(zip.outputStream()).use { z ->
                z.putNextEntry(ZipEntry("vosk-model/")); z.closeEntry()
                z.putNextEntry(ZipEntry("vosk-model/am/final.mdl")); z.write("abc".toByteArray()); z.closeEntry()
                z.putNextEntry(ZipEntry("vosk-model/README")); z.write("x".toByteArray()); z.closeEntry()
            }
            val d1 = File(tmp, "zip").apply { mkdirs() }
            Paquetes.descomprimir(zip, PaqueteModelo.ZIP, "vosk-model", d1) {}
            assertEquals("abc", File(d1, "am/final.mdl").readText())
            assertTrue(File(d1, "README").isFile)

            val tar = File(tmp, "m.tar.bz2")
            TarArchiveOutputStream(BZip2CompressorOutputStream(tar.outputStream())).use { t ->
                val b = "tokens".toByteArray()
                t.putArchiveEntry(TarArchiveEntry("sherpa-x/tokens.txt").apply { size = b.size.toLong() }); t.write(b); t.closeArchiveEntry()
            }
            val d2 = File(tmp, "tar").apply { mkdirs() }
            Paquetes.descomprimir(tar, PaqueteModelo.TAR_BZ2, "sherpa-x", d2) {}
            assertEquals("tokens", File(d2, "tokens.txt").readText())

            // Una ruta que sale de la carpeta del modelo se rechaza.
            val malo = File(tmp, "malo.zip")
            ZipOutputStream(malo.outputStream()).use { z -> z.putNextEntry(ZipEntry("r/../../fuera.txt")); z.write(1); z.closeEntry() }
            val d3 = File(tmp, "malo").apply { mkdirs() }
            var rechazado = false
            try { Paquetes.descomprimir(malo, PaqueteModelo.ZIP, "r", d3) {} } catch (e: IOException) { rechazado = true }
            assertTrue(rechazado)
            assertFalse(File(tmp, "fuera.txt").exists())
        } finally {
            tmp.deleteRecursively()
        }
        assertNull(Paquetes.quitarRaiz("raiz/", "raiz"))
        assertEquals("a/b", Paquetes.quitarRaiz("./raiz/a/b", "raiz"))
        assertNull(Paquetes.quitarRaiz("__MACOSX/x", ""))
    }

    @Test fun ventanaAlAzarConVozContinua() {
        // 60 s de voz, 30 s de silencio y 60 s de voz con pausas cortas (marcos de 100 ms).
        val voz = BooleanArray(1500) { k -> k < 600 || (k >= 900 && k % 25 != 0) }
        repeat(20) { semilla ->
            val i = LogicaLaboratorio.elegirVentana(voz, 300, 20, rnd = Random(semilla))!!
            // Ninguna ventana de 30 s con más de 2 s de silencio seguidos: nunca toca el silencio del medio.
            assertTrue("$i", i + 300 <= 600 + 20 || i >= 900 - 20)
        }
        assertNull(LogicaLaboratorio.elegirVentana(BooleanArray(10), 300, 20))
        // Sin ventana buena, la de más voz.
        assertNotNull(LogicaLaboratorio.elegirVentana(BooleanArray(400) { it % 50 == 0 }, 300, 20))
    }

    @Test fun vozPorMarcoSeparaVozDeSilencio() {
        val fs = 16_000
        val pcm = FloatArray(fs * 4) { i -> if (i in fs until 3 * fs) (0.3 * kotlin.math.sin(i * 0.05)).toFloat() else 0.0005f * ((i % 7) - 3) }
        val v = LogicaLaboratorio.vozPorMarco(pcm, fs / 10)
        assertEquals(40, v.size)
        assertFalse(v[5]); assertTrue(v[15]); assertTrue(v[25]); assertFalse(v[35])
    }

    @Test fun energiaPorTrozosIgualQueDeUnaVez() {
        val pcm = FloatArray(16_000 * 12) { i -> if ((i / 16_000) % 3 == 0) 0.0005f else (0.2 * kotlin.math.sin(i * 0.03)).toFloat() }
        val marco = 1600
        val trozos = (0 until 3).flatMap { t -> LogicaLaboratorio.energiaDb(pcm.copyOfRange(t * 64_000, (t + 1) * 64_000), marco).toList() }
        assertTrue(LogicaLaboratorio.vozPorMarco(pcm, marco).contentEquals(LogicaLaboratorio.vozDesdeDb(trozos.toDoubleArray())))
    }

    @Test fun reevaluarConLaReferenciaCorregidaIncluyeALaReferencia() {
        val ref = com.vozclara.app.motores.laboratorio.ResultadoLab("parakeet-ultra-int8", "Ultra", "grabación", 0, 1f, 6f, null, "hola que tal", "")
        val otro = ref.copy(modelo = "ggml-base-q8_0", texto = "hola qué tal estás", wer = 0.33f)
        val fallo = ref.copy(modelo = "x", texto = "", error = "el modelo no carga")
        val r = com.vozclara.app.motores.laboratorio.reevaluarResultados(listOf(ref, otro, fallo), "Hola, ¿qué tal estás?")
        assertEquals(0.25f, r[0].wer!!, 1e-6f)          // a la referencia le faltaba «estás»
        assertEquals(0f, r[1].wer!!, 1e-6f)
        assertNull(r[2].wer)                             // los fallos no se puntúan
        assertTrue(r[0].palabrasNuevas.isEmpty())
        // La última evaluación se guarda en JSON y se recupera igual.
        val e = com.vozclara.app.motores.laboratorio.EstadoLab(ventana = "a · 0:10–0:40", resultados = r, referenciaOriginal = "hola que tal",
            textoReferencia = "Hola, ¿qué tal estás?", referenciaId = "parakeet-ultra-int8")
        val js = Json.encodeToString(com.vozclara.app.motores.laboratorio.EstadoLab.serializer(), e)
        assertEquals(e, Json.decodeFromString(com.vozclara.app.motores.laboratorio.EstadoLab.serializer(), js))
    }

    @Test fun werNormalizaMayusculasTildesYPuntuacion() {
        assertEquals(0f, LogicaLaboratorio.wer("Hola, ¿qué tal?", "hola que tal"), 1e-6f)
        assertEquals(1f / 3, LogicaLaboratorio.wer("uno dos tres", "uno tres"), 1e-6f)
        assertEquals(2f / 3, LogicaLaboratorio.wer("uno dos tres", "uno cuatro cinco tres"), 1e-6f)
        assertEquals(listOf("inventada"), LogicaLaboratorio.palabrasNuevas("la casa", "la casa inventada"))
    }
}
