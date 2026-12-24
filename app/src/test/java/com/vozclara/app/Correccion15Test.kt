package com.vozclara.app

import com.vozclara.app.motores.modelos.CatalogoModelos
import com.vozclara.app.motores.nube.HttpNube
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Corrección 15: modelos de resumen nuevos (Qwen3.5 2B y 4B, Granite 4.2 3B) y arreglos de la auditoría. */
class Correccion15Test {
    private val c = CatalogoModelos.desdeTexto(File("src/main/assets/catalogo_modelos.json").readText())

    @Test fun dosModelosDeResumenMas() {
        assertTrue(c.llm.size >= 7)
        // En Android, los archivos de Qwen3.5 para la CPU solo van bien en la CPU (la ficha del modelo lo dice).
        for (id in listOf("qwen3.5-2b", "qwen3.5-4b")) {
            val qwen = c.llm.first { it.id == id }
            assertTrue(id, qwen.soloCpu)
            assertTrue(id, "solo_cpu" in qwen.notas)
            // Sus fichas en litert-community: «4096-token budget» (sin esto, la app prepararía trozos de 8k o 16k).
            assertEquals(id, 4_096, qwen.contextoMax)
            assertTrue(id, "contexto_corto" in qwen.notas)
        }
        val granite = c.llm.first { it.id == "granite-4.2-3b" }
        // Granite razona antes de responder si no se apaga en la plantilla; exportado con 4k.
        assertEquals(false, granite.plantilla["enable_thinking"])
        assertEquals(4_096, granite.contextoMax)
        assertTrue("contexto_corto" in granite.notas)
        assertFalse(granite.soloCpu)
        // Los anteriores no cambian: Gemma 4 E2B sigue de predeterminado, sin variables de plantilla ni «solo CPU».
        assertEquals("gemma-4-E2B-it", c.llm.single { it.predeterminado }.id)
        assertTrue(c.llm.filter { it.id.startsWith("gemma") }.all { it.plantilla.isEmpty() && !it.soloCpu })
        for (m in c.llm) {
            assertTrue(m.id, m.url.startsWith("https://huggingface.co/litert-community/") && m.url.endsWith(".litertlm"))
            assertEquals(m.id, 64, m.sha256.length)
        }
    }

    @Test fun losErroresDeLaNubeNoMuestranClaves() {
        val m = HttpNube.mensajeProveedor("""{"error":{"message":"Incorrect API key provided: sk-proj-abc123DEF456ghi789JKL0mno. You can find your API key at https://x"}}""")
        assertFalse(m, m.contains("abc123DEF456"))
        assertTrue(m, m.startsWith("Incorrect API key provided: […]"))
        // Lo demás se conserva (palabras largas sin cifras, códigos cortos).
        assertEquals("Invalid API Key", HttpNube.mensajeProveedor("""{"message":"Invalid API Key"}"""))
        assertEquals("Rate limit 429 for internationalization", HttpNube.ocultarClaves("Rate limit 429 for internationalization"))
        assertEquals("clave […] rechazada", HttpNube.ocultarClaves("clave gsk_0123456789abcdefABCDEF rechazada"))
        // Claves solo de minúsculas y cifras (Deepgram) también; los nombres de modelo se ven (hacen falta para cambiarlo).
        assertEquals("token […] no vale", HttpNube.ocultarClaves("token 0123456789abcdef0123456789abcdef01234567 no vale"))
        assertEquals("AIza: […]", HttpNube.ocultarClaves("AIza: AIzaSyA1b2C3d4E5f6G7h8I9j0K"))
        for (modelo in listOf("whisper-large-v3-turbo", "gemini-2.5-flash-preview-05-20", "llama-3.3-70b-versatile",
            "meta-llama/llama-4-scout-17b-16e-instruct", "Qwen3.5-4B_mixed_int4"))
            assertEquals("The model `$modelo` does not exist", HttpNube.ocultarClaves("The model `$modelo` does not exist"))
    }
}
