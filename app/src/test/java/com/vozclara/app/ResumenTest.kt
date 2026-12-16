package com.vozclara.app

import com.vozclara.app.comun.ModoUso
import com.vozclara.app.datos.bd.Hablante
import com.vozclara.app.datos.bd.Segmento
import com.vozclara.app.motores.asr.MotivoSinNube
import com.vozclara.app.motores.llm.ApisLlm
import com.vozclara.app.motores.llm.PeticionLlm
import com.vozclara.app.motores.nube.AjustesNube
import com.vozclara.app.motores.nube.CatalogoProveedores
import com.vozclara.app.motores.nube.ErrorNube
import com.vozclara.app.motores.nube.EstadoUso
import com.vozclara.app.datos.bd.SumaUso
import com.vozclara.app.resumen.AjustesResumen
import com.vozclara.app.resumen.EleccionResumen
import com.vozclara.app.resumen.ElementoResumen
import com.vozclara.app.resumen.ExtensionResumen
import com.vozclara.app.resumen.LineaTranscripcion
import com.vozclara.app.resumen.MarkdownResumen
import com.vozclara.app.resumen.MotorResumenElegido
import com.vozclara.app.resumen.PeticionResumen
import com.vozclara.app.resumen.Prompts
import com.vozclara.app.resumen.Resumidor
import com.vozclara.app.resumen.SelectorResumen
import com.vozclara.app.resumen.TipoResumen
import com.vozclara.app.texto.Documento
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

class ResumenTest {
    private val textos = Prompts.desdeTexto(File("src/main/assets/plantillas_resumen.json").readText())
    private val catalogo = CatalogoProveedores.desdeTexto(File("src/main/assets/proveedores.json").readText())

    // ── Prompts ──

    @Test fun plantillasCompletas() {
        TipoResumen.entries.forEach { assertTrue(it.name, textos.tipos.containsKey(it.name)) }
        ElementoResumen.entries.forEach { assertTrue(it.name, textos.elementos.containsKey(it.name)) }
        listOf("auto", "reunion", "clase", "entrevista", "llamada", "podcast", "nota", "ideas").forEach {
            assertTrue(it, textos.plantillas.any { p -> p.id == it })
        }
    }

    @Test fun marcas() {
        assertEquals("[00:05]", Prompts.marca(5_400))
        assertEquals("[12:03]", Prompts.marca(723_000))
        assertEquals("[1:02:03]", Prompts.marca(3_723_000))
        assertEquals(723_000L, Prompts.leerMarca("12:03"))
        assertEquals(3_723_000L, Prompts.leerMarca("1:02:03"))
        assertEquals(null, Prompts.leerMarca("12:75"))
        assertEquals(null, Prompts.leerMarca("hola"))
    }

    @Test fun lineasConHablantes() {
        val hs = listOf(Hablante(1, 1, "H1", "Ana", 0), Hablante(2, 1, "H2", "Luis", 0))
        val segs = listOf(
            Segmento(1, 1, 0, 2_000, "Hola.", 1), Segmento(2, 1, 2_000, 4_000, "¿Qué tal?", 1),
            Segmento(3, 1, 65_000, 67_000, "Bien.", 2),
        )
        val l = Prompts.lineas(Documento(segs, hs))
        assertEquals(listOf("[00:00] Ana: Hola. ¿Qué tal?", "[01:05] Luis: Bien."), l.map { it.texto })
    }

    @Test fun promptDirectoIncluyeTodo() {
        val p = PeticionResumen(
            plantilla = "reunion", tipo = TipoResumen.ACTA.name, extension = ExtensionResumen.BREVE.name,
            instrucciones = "céntrate en los plazos", elementos = listOf(ElementoResumen.PUNTOS_CLAVE.name),
        )
        val pet = Prompts.directo(textos, p, listOf(LineaTranscripcion(0, "[00:00] Ana: Hola")), 1000)
        assertEquals(textos.sistema, pet.sistema)
        assertTrue(pet.usuario.contains("reunión de trabajo"))
        assertTrue(pet.usuario.contains(textos.tipos.getValue("ACTA")))
        assertTrue(pet.usuario.contains("150 palabras"))
        assertTrue(pet.usuario.contains("céntrate en los plazos"))
        assertTrue(pet.usuario.contains(textos.elementos.getValue("PUNTOS_CLAVE")))
        assertTrue(pet.usuario.contains("[00:00] Ana: Hola"))
        // Prompt de sistema propio (Avanzado).
        assertEquals("Otro", Prompts.directo(textos, p.copy(promptSistema = "Otro"), emptyList(), 100).sistema)
    }

    // ── Troceado ──

    @Test fun troceadoRespetaElLimiteYNoPierdeTexto() {
        val lineas = (0 until 200).map { LineaTranscripcion(it * 1000L, "[${it}] " + "palabra ".repeat(20)) }
        val trozos = Prompts.trocear(lineas, 600)
        assertTrue(trozos.size > 1)
        trozos.forEach { t -> assertTrue(t.sumOf { Prompts.tokens(it.texto) + 1 } <= 600) }
        assertEquals(lineas, trozos.flatten())
    }

    @Test fun troceadoParteUnaLineaEnorme() {
        val larga = LineaTranscripcion(0, "Frase número uno. ".repeat(500))
        val trozos = Prompts.trocear(listOf(larga), 300)
        assertTrue(trozos.size > 5)
        trozos.flatten().forEach { assertTrue(Prompts.tokens(it.texto) <= 300) }
        assertEquals(larga.texto.replace(" ", ""), trozos.flatten().joinToString("") { it.texto }.replace(" ", ""))
    }

    // ── Resumen jerárquico ──

    @Test fun cortoEsDirecto() = runBlocking {
        val pedidas = ArrayList<PeticionLlm>()
        val r = Resumidor(textos, 8_000) { p, _ -> pedidas += p; "resumen" }
        assertEquals("resumen", r.resumir(PeticionResumen(), listOf(LineaTranscripcion(0, "[00:00] hola"))))
        assertEquals(1, pedidas.size)
        assertTrue(pedidas[0].usuario.contains("Transcripción:"))
    }

    @Test fun largoEsJerarquico() = runBlocking {
        val pedidas = ArrayList<PeticionLlm>()
        val r = Resumidor(textos, 2_000) { p, _ -> pedidas += p; "parcial ${pedidas.size}" }
        val lineas = (0 until 300).map { LineaTranscripcion(it * 1000L, "${Prompts.marca(it * 1000L)} " + "texto ".repeat(15)) }
        val fases = ArrayList<String>()
        val final = r.resumir(PeticionResumen(), lineas, progreso = { _, f -> fases += f.toString() })
        val parciales = pedidas.dropLast(1)
        assertTrue(parciales.size >= 3)
        parciales.forEach { assertTrue(it.usuario.contains("Transcripción (parte")) }
        assertTrue(pedidas.last().usuario.contains("Resúmenes parciales"))
        assertTrue(pedidas.last().usuario.contains("### Parte ${parciales.size}"))
        assertEquals("parcial ${pedidas.size}", final)
        assertTrue(fases.last().contains("Final"))
        // Ninguna petición pasa del límite del motor.
        pedidas.forEach { assertTrue(Prompts.tokens(it.usuario) < 2_000) }
    }

    @Test fun tamanoDeTrozoDelUsuarioSinPasarDelMotor() {
        val r = Resumidor(textos, 8_000) { _, _ -> "" }
        assertEquals(7_200, r.limite(PeticionResumen()))
        assertEquals(1_000, r.limite(PeticionResumen(tokensTrozo = 1_000)))
        assertEquals(7_200, r.limite(PeticionResumen(tokensTrozo = 50_000)))
    }

    // ── Selector ──

    private fun elegir(
        modo: ModoUso = ModoUso.MEDIO, a: AjustesResumen = AjustesResumen(), configurados: Set<String> = emptySet(),
        instalado: Boolean = false, nube: AjustesNube = AjustesNube(), usos: Map<String, EstadoUso> = emptyMap(),
    ) = SelectorResumen.elegir(modo, a, catalogo, nube, configurados, usos, true, "gemma-4-E2B-it") { instalado }

    @Test fun automaticoPrefiereLocal() {
        assertEquals(EleccionResumen.Local("gemma-4-E2B-it"), elegir(instalado = true, configurados = setOf("groq")))
        assertEquals(listOf("groq"), (elegir(configurados = setOf("groq")) as EleccionResumen.Nube).cadena)
        assertEquals(EleccionResumen.FaltaModelo("gemma-4-E2B-it"), elegir())
    }

    @Test fun nubeSinClaveDaMotivoClaro() {
        val a = AjustesResumen(motor = MotorResumenElegido.NUBE.name)
        assertEquals(EleccionResumen.NubeNoDisponible(MotivoSinNube.SIN_CLAVES), elegir(a = a, instalado = true))
        assertEquals(EleccionResumen.NubeNoDisponible(MotivoSinNube.SOLO_LOCAL), elegir(a = a, configurados = setOf("groq"), nube = AjustesNube(soloLocal = true)))
        // En Simple se ignora el motor elegido (siempre automático).
        assertEquals(EleccionResumen.Local("gemma-4-E2B-it"), elegir(modo = ModoUso.SIMPLE, a = a, instalado = true))
    }

    @Test fun nubeOrdenGratisYPagoSoloSiSePermite() {
        val a = AjustesResumen(motor = MotorResumenElegido.NUBE.name)
        val todos = setOf("anthropic", "openai", "groq", "gemini", "openrouter")
        val n = elegir(a = a, configurados = todos) as EleccionResumen.Nube
        assertFalse("anthropic" in n.cadena); assertFalse("openai" in n.cadena)
        assertEquals("gemini", n.cadena.first())
        val conPago = elegir(a = a, configurados = todos, nube = AjustesNube(soloGratis = false)) as EleccionResumen.Nube
        assertEquals(listOf("anthropic", "openai"), conPago.cadena.takeLast(2))
        assertEquals("openai/gpt-oss-120b", n.modelos["groq"])
        // Agotado por tokens del día → fuera de la cadena.
        val agotado = mapOf("llm:groq" to EstadoUso(dia = SumaUso(1, 0, 200_000)))
        assertFalse("groq" in (elegir(a = a, configurados = todos, usos = agotado) as EleccionResumen.Nube).cadena)
        // El uso de transcripción de Groq («groq») no cuenta para el cupo de resumen («llm:groq»).
        val soloVoz = mapOf("groq" to EstadoUso(dia = SumaUso(1, 0, 200_000)))
        assertTrue("groq" in (elegir(a = a, configurados = todos, usos = soloVoz) as EleccionResumen.Nube).cadena)
    }

    // ── Clientes de nube ──

    @Test fun cuerposPorApi() {
        val pet = PeticionLlm("sis", "usu", 500, 0.2f)
        val oa = ApisLlm.cuerpo("openai", "m", pet).toString()
        assertTrue(oa.contains("\"max_tokens\":500") && oa.contains("\"role\":\"system\"") && oa.contains("\"temperature\":0.2"))
        val an = ApisLlm.cuerpo("anthropic", "claude", pet).toString()
        assertTrue(an.contains("\"system\":\"sis\"") && an.contains("\"max_tokens\":500"))
        assertFalse("Claude (API 2026-10-21) no admite temperature", an.contains("temperature"))
        val ge = ApisLlm.cuerpo("gemini", "g", pet).toString()
        assertTrue(ge.contains("systemInstruction") && ge.contains("\"maxOutputTokens\":500"))
        val re = ApisLlm.cuerpo("openai_responses", "gpt", pet).toString()
        assertTrue(re.contains("\"instructions\":\"sis\"") && re.contains("\"max_output_tokens\":500"))
    }

    @Test fun respuestasPorApi() {
        assertEquals("Hola", ApisLlm.leer("openai", """{"choices":[{"message":{"role":"assistant","content":"<think>x</think>Hola"}}],"usage":{"prompt_tokens":10,"completion_tokens":2}}""").texto)
        assertEquals(12L, ApisLlm.leer("openai", """{"choices":[{"message":{"content":"a"}}],"usage":{"prompt_tokens":10,"completion_tokens":2}}""").tokens)
        assertEquals("Res", ApisLlm.leer("openai", """{"result":{"response":"Res"},"success":true}""").texto)
        assertEquals("AB", ApisLlm.leer("anthropic", """{"content":[{"type":"text","text":"A"},{"type":"text","text":"B"}],"usage":{"input_tokens":3,"output_tokens":4}}""").texto)
        assertEquals("Gem", ApisLlm.leer("gemini", """{"candidates":[{"content":{"parts":[{"text":"pienso","thought":true},{"text":"Gem"}]}}],"usageMetadata":{"promptTokenCount":5,"candidatesTokenCount":1}}""").texto)
        assertEquals("R", ApisLlm.leer("openai_responses", """{"output":[{"type":"reasoning"},{"type":"message","content":[{"type":"output_text","text":"R"}]}],"usage":{"input_tokens":1,"output_tokens":1}}""").texto)
        try { ApisLlm.leer("openai", """{"choices":[]}"""); fail() } catch (_: ErrorNube) {}
    }

    // ── Markdown ──

    @Test fun marcasEnlazadas() {
        val t = "- [01:05] Se acuerda el plazo\n- Visto en [1:02:03] y [99:99]"
        val m = MarkdownResumen.marcas(t)
        assertEquals(listOf(65_000L, 3_723_000L), m.map { it.ms })
    }
}
