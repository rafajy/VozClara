package com.vozclara.app

import com.vozclara.app.datos.ajustes.MedicionVoz
import com.vozclara.app.motores.asr.EstimacionTiempo
import com.vozclara.app.motores.llm.PeticionLlm
import com.vozclara.app.motores.modelos.CatalogoModelos
import com.vozclara.app.resumen.LineaTranscripcion
import com.vozclara.app.resumen.ParcialesGuardados
import com.vozclara.app.resumen.PeticionResumen
import com.vozclara.app.resumen.Prompts
import com.vozclara.app.resumen.Resumidor
import com.vozclara.app.trabajos.PuntoAsr
import com.vozclara.app.tratamiento.MotorTratamiento
import com.vozclara.app.tratamiento.PcmCrudo
import com.vozclara.app.tratamiento.PuntoTratamiento
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Bloque 2 del análisis de rendimiento: puntos de control (transcripción, tratamiento, resumen) y tiempo estimado. */
class ReanudacionTest {
    @get:Rule val tmp = TemporaryFolder()

    // ── Transcripción ──

    @Test fun puntoAsrSeGuardaYLee() {
        val f = PuntoAsr.archivo(tmp.root, 7)
        assertNull(PuntoAsr.leer(f))
        PuntoAsr.guardar(f, PuntoAsr(600_000, 42))
        assertEquals(PuntoAsr(600_000, 42), PuntoAsr.leer(f))
        assertFalse(File(tmp.root, f.name + ".tmp").exists())
        // Contenido roto o negativo: no vale (se empieza de cero).
        assertNull(PuntoAsr.leer("hola"))
        assertNull(PuntoAsr.leer("-1 3"))
        assertNull(PuntoAsr.leer("10"))
        // Con el archivo transcrito (la versión tratada): si cambia, el punto no coincide y se empieza de cero.
        PuntoAsr.guardar(f, PuntoAsr(600_000, 42, "pcm16k_tratado_abc.wav"))
        assertEquals("pcm16k_tratado_abc.wav", PuntoAsr.leer(f)?.origen)
        assertEquals("", PuntoAsr.leer("10 3")?.origen)
    }

    @Test fun progresoAlReanudarCuentaLoYaHecho() {
        // Fragmento de 0 a 1000 s reanudado en el 600: el motor empieza en 0 % de lo que falta.
        assertEquals(0.6f, PuntoAsr.progreso(0, 1_000_000, 600_000, 0f), 1e-4f)
        assertEquals(0.8f, PuntoAsr.progreso(0, 1_000_000, 600_000, 0.5f), 1e-4f)
        assertEquals(1f, PuntoAsr.progreso(0, 1_000_000, 600_000, 1f), 1e-4f)
    }

    // ── Tratamiento ──

    private fun f32(dir: File, nombre: String, muestras: Int): PcmCrudo {
        val f = File(dir, nombre); f.writeBytes(ByteArray(muestras * 4 * 2)); return PcmCrudo(f, 48_000, 2)
    }

    @Test fun puntoTratamientoSigueDesdeElPrefijoHecho() {
        val dir = tmp.newFolder("render_1")
        val firmas = listOf("aaa", "bbb", "ccc")
        assertNull(PuntoTratamiento.leer(dir, firmas))
        // Tras decodificar: 0 operaciones hechas.
        PuntoTratamiento.guardar(dir, PuntoTratamiento.ORIGINAL, f32(dir, "a.f32", 100))
        assertEquals(0, PuntoTratamiento.leer(dir, firmas)!!.hechas)
        // Tras la segunda operación: se sigue por la tercera.
        PuntoTratamiento.guardar(dir, "bbb", f32(dir, "b.f32", 100))
        val p = PuntoTratamiento.leer(dir, firmas)!!
        assertEquals(2, p.hechas)
        assertEquals("b.f32", p.pcm.archivo.name)
        assertEquals(48_000, p.pcm.frecuencia)
        // Otra cadena (se cambió la 2.ª operación): no sirve.
        assertNull(PuntoTratamiento.leer(dir, listOf("aaa", "xxx", "ccc")))
        // Archivo cortado a mitad (tamaño distinto): no sirve.
        File(dir, "b.f32").writeBytes(ByteArray(10))
        assertNull(PuntoTratamiento.leer(dir, firmas))
    }

    @Test fun escribirSobreElPuntoLoInvalida() {
        val dir = tmp.newFolder("render_2")
        PuntoTratamiento.guardar(dir, "aaa", f32(dir, "a.f32", 50))
        PuntoTratamiento.invalidarSiUsa(dir, File(dir, "b.f32"))
        assertNotNull(PuntoTratamiento.leer(dir, listOf("aaa")))
        PuntoTratamiento.invalidarSiUsa(dir, File(dir, "a.f32"))
        assertNull(PuntoTratamiento.leer(dir, listOf("aaa")))
    }

    @Test fun alTerminarSoloQuedaElPunto() {
        val dir = tmp.newFolder("render_3")
        f32(dir, "a.f32", 50)
        PuntoTratamiento.guardar(dir, "aaa", f32(dir, "b.f32", 50))
        PuntoTratamiento.soloPunto(dir)
        assertEquals(setOf("b.f32", "punto.txt"), dir.list()!!.toSet())
        // Sin punto válido, la carpeta desaparece.
        val otra = tmp.newFolder("render_4"); f32(otra, "a.f32", 10)
        PuntoTratamiento.soloPunto(otra)
        assertFalse(otra.exists())
    }

    @Test fun limpiezaAlArrancarConservaPuntosDeAudiosVivos() {
        val cache = tmp.newFolder("tratamiento")
        val vivo = File(cache, "render_5").apply { mkdirs() }
        f32(vivo, "a.f32", 10)
        PuntoTratamiento.guardar(vivo, "aaa", f32(vivo, "b.f32", 10))
        val borrado = File(cache, "render_6").apply { mkdirs() }
        PuntoTratamiento.guardar(borrado, "aaa", f32(borrado, "a.f32", 10))
        val analisis = File(cache, "analisis_123").apply { mkdirs() }
        f32(analisis, "a.f32", 10)
        MotorTratamiento.limpiarCache(cache, System.currentTimeMillis() + 60_000) { it == 5L }
        assertEquals(setOf("b.f32", "punto.txt"), vivo.list()!!.toSet())
        assertFalse(borrado.exists())
        assertFalse(analisis.exists())
    }

    @Test fun puntoDeTratamientoCaducaYSeBorraConElAudio() {
        val cache = tmp.newFolder("tratamiento")
        val viejo = File(cache, "render_5").apply { mkdirs() }
        PuntoTratamiento.guardar(viejo, "aaa", f32(viejo, "a.f32", 10))
        val hace2dias = System.currentTimeMillis() - 2 * MotorTratamiento.CADUCIDAD_PUNTO_MS
        viejo.listFiles()!!.forEach { it.setLastModified(hace2dias) }
        MotorTratamiento.limpiarCache(cache, System.currentTimeMillis() + 60_000) { true }
        assertFalse(viejo.exists())
        // Al borrar un audio para siempre se va su carpeta de render.
        val otro = File(cache, "render_7").apply { mkdirs() }
        PuntoTratamiento.guardar(otro, "aaa", f32(otro, "a.f32", 10))
        MotorTratamiento.borrarRender(cache, 7)
        assertFalse(otro.exists())
    }

    // ── Resumen ──

    private val textos = Prompts.desdeTexto(File("src/main/assets/plantillas_resumen.json").readText())

    @Test fun parcialesGuardadosNoSeVuelvenAGenerar() = runBlocking {
        val guardados = ParcialesGuardados.deTranscripcion(tmp.root, 9)
        val lineas = (0 until 300).map { LineaTranscripcion(it * 1000L, "${Prompts.marca(it * 1000L)} " + "texto ".repeat(15)) }
        // Primer intento: el «sistema» lo para en la tercera parte.
        var llamadas = 0
        val parado = runCatching {
            Resumidor(textos, 2_000, guardados, "gemma") { _, _ ->
                llamadas++
                if (llamadas == 3) throw kotlinx.coroutines.CancellationException("parada")
                "parcial $llamadas"
            }.resumir(PeticionResumen(), lineas)
        }
        assertTrue(parado.isFailure)
        // Al reanudar, las dos primeras partes se leen de lo guardado.
        val pedidas = ArrayList<PeticionLlm>()
        val final = Resumidor(textos, 2_000, guardados, "gemma") { p, _ -> pedidas += p; "nuevo ${pedidas.size}" }.resumir(PeticionResumen(), lineas)
        assertTrue(pedidas.none { it.usuario.contains("(parte 1 ") || it.usuario.contains("(parte 2 ") })
        assertTrue(pedidas.last().usuario.contains("parcial 1"))
        assertTrue(pedidas.last().usuario.contains("parcial 2"))
        assertEquals("nuevo ${pedidas.size}", final)
        // Otro modelo no reutiliza nada.
        val otro = ArrayList<PeticionLlm>()
        Resumidor(textos, 2_000, guardados, "otro") { p, _ -> otro += p; "x" }.resumir(PeticionResumen(), lineas)
        assertEquals(pedidas.size + 2, otro.size)
        guardados.borrar()
        assertFalse(File(tmp.root, ParcialesGuardados.CARPETA + "/t9").exists())
    }

    @Test fun parcialesViejosSeBorran() {
        val viejo = File(tmp.root, ParcialesGuardados.CARPETA + "/1").apply { mkdirs() }
        val nuevo = File(tmp.root, ParcialesGuardados.CARPETA + "/2").apply { mkdirs() }
        viejo.setLastModified(System.currentTimeMillis() - 8L * 24 * 3600_000)
        ParcialesGuardados.limpiarViejos(tmp.root)
        assertFalse(viejo.exists())
        assertTrue(nuevo.exists())
    }

    // ── Tiempo estimado ──

    @Test fun estimacionUsaLaMedicionOUnaVelocidadPrudente() {
        val c = CatalogoModelos.desdeTexto(File("src/main/assets/catalogo_modelos.json").readText())
        val q8 = c.whisper.first { it.id == "ggml-large-v3-turbo-q8_0" }
        // Sin medición: velocidad 4 del catálogo → 2× tiempo real: 2 h tardan 1 h.
        assertEquals(3_600L, EstimacionTiempo.segundos(2 * 3_600_000L, q8, emptyList()))
        // Con prueba se usa la última de ese modelo, a la mitad (corrección 8: la prueba es en primer plano y en frío).
        val med = listOf(MedicionVoz(q8.id, 1, 1f, 4), MedicionVoz(q8.id, 2, 4f, 4), MedicionVoz("otro", 3, 100f, 4))
        assertEquals(3_600L, EstimacionTiempo.segundos(2 * 3_600_000L, q8, med))
        // Con una transcripción real, la real (aunque la prueba sea más reciente).
        val conReal = med + MedicionVoz(q8.id, 0, 1f, 4, real = true)
        assertEquals(7_200L, EstimacionTiempo.segundos(2 * 3_600_000L, q8, conReal))
        assertNull(EstimacionTiempo.segundos(1_000, null, med))
    }
}
