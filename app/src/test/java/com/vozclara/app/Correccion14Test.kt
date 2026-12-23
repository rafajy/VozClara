package com.vozclara.app

import com.vozclara.app.motores.laboratorio.EstadoLabHablantes
import com.vozclara.app.motores.laboratorio.EstadoLabResumenes
import com.vozclara.app.motores.laboratorio.LogicaLaboratorio
import com.vozclara.app.motores.laboratorio.ResultadoHablantesLab
import com.vozclara.app.motores.laboratorio.ResultadoResumenLab
import com.vozclara.app.motores.laboratorio.TramoHablante
import com.vozclara.app.motores.llm.ApisLlm
import com.vozclara.app.motores.modelos.CatalogoModelos
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.random.Random

/** Corrección 14: laboratorios de hablantes y de resúmenes, catálogo con varias huellas, segmentaciones y modelos de lenguaje. */
class Correccion14Test {
    private val c = CatalogoModelos.desdeTexto(File("src/main/assets/catalogo_modelos.json").readText())

    @Test fun catalogoSeparaHuellasYSegmentaciones() {
        val huellas = CatalogoModelos.huellas(c)
        val segs = CatalogoModelos.segmentaciones(c)
        assertTrue(huellas.isNotEmpty())
        assertTrue(huellas.none { it.esSegmentacion })
        assertTrue(segs.all { it.esSegmentacion && it.paquete != null && it.archivoPrincipal.isNotBlank() })
        // La predeterminada sigue siendo una huella (no una segmentación) y solo hay una.
        assertEquals(1, huellas.count { it.predeterminado })
        assertTrue(CatalogoModelos.huellaPredeterminada(c)?.esSegmentacion == false)
        // Cada modelo con URL y SHA-256 (o paquete) verificados.
        for (m in c.hablantes + c.llm) {
            assertTrue(m.id, (m.url.isNotBlank() && m.sha256.length == 64) || (m.paquete?.sha256?.length == 64))
            assertTrue(m.id, m.bytes > 0)
        }
        val ids = c.todos.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
    }

    @Test fun modelosDeLenguajeConContextoYMtp() {
        // Gemma 4 trae borrador MTP; los demás no (si se intentara con ellos, se desactivaba para Gemma toda la sesión).
        assertTrue(c.llm.filter { it.id.startsWith("gemma-4") }.all { it.mtp })
        assertTrue(c.llm.filter { !it.id.startsWith("gemma-4") }.none { it.mtp })
        assertTrue(c.llm.size > 2)
        assertTrue(c.llm.any { it.sistemaExtra.contains("/no_think") })
        assertEquals(1, c.llm.count { it.predeterminado })
        // Los exportados con 4k lo dicen en el catálogo.
        assertTrue(c.llm.all { it.contextoMax == 0 || it.contextoMax >= 4_096 })
    }

    @Test fun quitaCercaYRazonamiento() {
        assertEquals("## Ideas\n- a", ApisLlm.quitarRazonamiento("```markdown\n## Ideas\n- a\n```"))
        assertEquals("## Ideas\n- a", ApisLlm.quitarRazonamiento("<think>\n\n</think>\n\n```\n## Ideas\n- a\n```\n").trim())
        // A medio escribir (sin la cerca final) también.
        assertEquals("## Ideas", ApisLlm.quitarRazonamiento("```markdown\n## Ideas"))
        // Un bloque de código dentro del texto no se toca.
        assertEquals("Texto\n```\nx\n```", ApisLlm.quitarRazonamiento("Texto\n```\nx\n```"))
    }

    @Test fun discrepanciaIgualCeroConOtrosNombres() {
        val ref = listOf(TramoHablante(0, 5_000, 0), TramoHablante(5_000, 10_000, 1))
        // Mismas voces con los números cambiados: sin discrepancia.
        val hip = listOf(TramoHablante(0, 5_000, 7), TramoHablante(5_000, 10_000, 3))
        assertEquals(0f, LogicaLaboratorio.discrepancia(ref, hip, 0, 10_000)!!, 1e-6f)
    }

    @Test fun discrepanciaCuentaConfusionFalloYFalsa() {
        val ref = listOf(TramoHablante(0, 5_000, 0), TramoHablante(5_000, 10_000, 1))
        // Todo como un solo hablante: la mitad del tiempo, hablante equivocado.
        assertEquals(0.5f, LogicaLaboratorio.discrepancia(ref, listOf(TramoHablante(0, 10_000, 0)), 0, 10_000)!!, 1e-6f)
        // Sin detectar la segunda mitad: 50 % de voz sin hablante.
        assertEquals(0.5f, LogicaLaboratorio.discrepancia(ref, listOf(TramoHablante(0, 5_000, 0)), 0, 10_000)!!, 1e-6f)
        // Voz donde no la hay (después de 10 s no cuenta: fuera del trozo).
        val falsa = LogicaLaboratorio.discrepancia(listOf(TramoHablante(0, 5_000, 0)), listOf(TramoHablante(0, 7_500, 0)), 0, 10_000)!!
        assertEquals(0.5f, falsa, 1e-6f)
        // Sin voz en la referencia: no se puede calcular.
        assertNull(LogicaLaboratorio.discrepancia(emptyList(), listOf(TramoHablante(0, 1_000, 0)), 0, 10_000))
    }

    @Test fun frenteALaTranscripcionSoloCuentaLaConfusion() {
        // Los tramos de la transcripción incluyen las pausas; la diarización no.
        val ref = listOf(TramoHablante(0, 5_000, 0), TramoHablante(5_000, 10_000, 1))
        val hip = listOf(TramoHablante(0, 4_000, 5), TramoHablante(6_000, 10_000, 6))
        assertEquals(0f, LogicaLaboratorio.discrepancia(ref, hip, 0, 10_000, soloConfusion = true)!!, 1e-6f)
        assertTrue(LogicaLaboratorio.discrepancia(ref, hip, 0, 10_000)!! > 0.1f)
        // Una voz confundida en la mitad de lo hablado: 50 %.
        val mal = listOf(TramoHablante(0, 4_000, 5), TramoHablante(6_000, 10_000, 5))
        assertEquals(0.5f, LogicaLaboratorio.discrepancia(ref, mal, 0, 10_000, soloConfusion = true)!!, 1e-6f)
    }

    @Test fun emparejamientoOptimoFrenteAVoraz() {
        // El voraz cogería 9 (0↔0) y luego 1; el óptimo es 8 + 8.
        val m = arrayOf(intArrayOf(9, 8), intArrayOf(8, 1))
        assertEquals(16, LogicaLaboratorio.mejorEmparejamiento(m))
    }

    @Test fun ventanaDeLineas() {
        val inicios = (0 until 100).map { it * 30_000L } // 50 min, una línea cada 30 s
        assertEquals(0..99, LogicaLaboratorio.ventanaLineas(inicios, 0))
        val r = LogicaLaboratorio.ventanaLineas(inicios, 10 * 60_000L, Random(3))
        assertEquals(20, r.count())
        assertTrue(inicios[r.last] - inicios[r.first] < 10 * 60_000L)
        assertEquals(0..2, LogicaLaboratorio.ventanaLineas(listOf(0L, 1_000L, 2_000L), 60_000L))
        assertTrue(LogicaLaboratorio.ventanaLineas(emptyList(), 60_000L).isEmpty())
    }

    @Test fun medidasDelResumen() {
        val t = "Marta: el presupuesto de la feria es de mil seiscientos euros. Luis: el presupuesto lo da el ayuntamiento. " +
            "Javier: las carpas de la feria cuestan quinientos cincuenta euros. Carmen: el taller de la feria es para niños."
        val terminos = LogicaLaboratorio.terminosClave(t)
        assertTrue("feria" in terminos)
        assertTrue("presup" in terminos)
        // «la», «de», «es» no cuentan: palabras vacías o cortas.
        assertTrue(terminos.none { it.length < 4 })
        assertEquals(1f, LogicaLaboratorio.cobertura(terminos, "La feria tiene un presupuesto y unas carpas en euros.")!!, 1e-6f)
        val ajenas = LogicaLaboratorio.palabrasAjenas(t, "La feria contará con conciertos y presupuestos ajustados.")
        assertTrue("conciertos" in ajenas)
        assertTrue(ajenas.none { it.startsWith("presup") || it == "feria" })
        assertNotNull(LogicaLaboratorio.fraccionAjena(t, "Feria y conciertos"))
        assertNull(LogicaLaboratorio.cobertura(emptyList(), "algo"))
    }

    @Test fun notasDelJuez() {
        val n = LogicaLaboratorio.notasJuez("Fidelidad: 8\nCobertura = 7/10\nclaridad: 9.5\nGlobal: 10\ncomentario: bien")
        assertEquals(mapOf("fidelidad" to 8, "cobertura" to 7, "claridad" to 9, "global" to 10), n)
        assertTrue(LogicaLaboratorio.notasJuez("sin notas").isEmpty())
    }

    @Test fun estadosDeLosLaboratoriosSeGuardanEnJson() {
        val json = Json { ignoreUnknownKeys = true }
        val h = EstadoLabHablantes(ventana = "v", desdeMs = 1, hastaMs = 2, reales = 3, indiceReferencia = 0,
            resultados = listOf(ResultadoHablantesLab("a", "b", "a · b", 1f, 2f, 3, 4, 0.1f, listOf(TramoHablante(0, 1, 0)))))
        assertEquals(h, json.decodeFromString(EstadoLabHablantes.serializer(), json.encodeToString(EstadoLabHablantes.serializer(), h)))
        val r = EstadoLabResumenes(ventana = "v", terminos = listOf("x"), juez = "local:g",
            resultados = listOf(ResultadoResumenLab("local:g", "G", 1f, notasJuez = mapOf("global" to 7), estrellas = 4)))
        assertEquals(r, json.decodeFromString(EstadoLabResumenes.serializer(), json.encodeToString(EstadoLabResumenes.serializer(), r)))
    }
}
