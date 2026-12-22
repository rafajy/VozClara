package com.vozclara.app.motores

import com.vozclara.app.motores.asr.PalabraAsr
import com.vozclara.app.motores.asr.Prompt
import com.vozclara.app.motores.asr.TextoAsr
import com.vozclara.app.motores.asr.Troceado
import com.vozclara.app.motores.modelos.CalidadAsr
import com.vozclara.app.motores.modelos.CatalogoModelos
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class TextoAsrTest {
    private fun fichas(vararg t: String): Triple<ByteArray, IntArray, Int> {
        val bytes = t.joinToString("").toByteArray()
        var acc = 0
        val fines = IntArray(t.size) { i -> acc += t[i].toByteArray().size; acc }
        return Triple(bytes, fines, t.size)
    }

    @Test fun palabrasDesdeFichas() {
        val (b, f, n) = fichas(" Hola", ",", " qué", " tal", "?", " Ma", "ñ", "ana")
        val p = TextoAsr.palabras(b, f, LongArray(n) { it * 100L }, LongArray(n) { it * 100L + 90 }, FloatArray(n) { 0.5f }, 1000)
        assertEquals(listOf(" Hola,", " qué", " tal?", " Mañana"), p.map { it.texto })
        assertEquals(1000L, p[0].inicioMs)
        assertEquals(1190L, p[0].finMs)
        assertEquals(1500L, p[3].inicioMs)
        assertEquals(1790L, p[3].finMs)
        assertEquals("Hola, qué tal? Mañana", TextoAsr.unir(p))
    }

    @Test fun caracterPartidoEntreFichas() {
        val n = "ñ".toByteArray() // 2 bytes repartidos en dos fichas
        val bytes = " a".toByteArray() + n
        val p = TextoAsr.palabras(bytes, intArrayOf(2, 3, 4), LongArray(3), LongArray(3), FloatArray(3) { 1f })
        assertEquals(" añ", p.single().texto)
    }

    private fun ps(vararg t: String) = t.mapIndexed { i, s -> PalabraAsr(s, i * 100L, i * 100L + 90, 0.9f) }

    @Test fun quitaMuletillas() {
        assertEquals("Hola, qué tal.", TextoAsr.unir(TextoAsr.quitarMuletillas(ps(" Hola,", " eh,", " qué", " tal."))))
        assertEquals("Bueno, vamos allá.", TextoAsr.unir(TextoAsr.quitarMuletillas(ps(" Eh,", " bueno,", " mmm", " vamos", " allá."))))
        assertEquals("Lo dejo aquí.", TextoAsr.unir(TextoAsr.quitarMuletillas(ps(" Lo", " dejo", " aquí", " eh."))))
        assertTrue(TextoAsr.esMuletilla(" Mmm..."))
        assertFalse(TextoAsr.esMuletilla(" mesa"))
        assertFalse(TextoAsr.esMuletilla(" él"))
        assertFalse(TextoAsr.esMuletilla(" e"))
    }

    @Test fun numerosEnLetras() {
        assertEquals("cero", TextoAsr.enLetras(0))
        assertEquals("veintiuno", TextoAsr.enLetras(21))
        assertEquals("cien", TextoAsr.enLetras(100))
        assertEquals("ciento uno", TextoAsr.enLetras(101))
        assertEquals("treinta y cinco", TextoAsr.enLetras(35))
        assertEquals("mil novecientos noventa y nueve", TextoAsr.enLetras(1999))
        assertEquals("veintiún mil", TextoAsr.enLetras(21000))
        assertEquals("un millón doscientos mil", TextoAsr.enLetras(1_200_000))
        assertEquals("tengo veinticinco años y a las 10:30 pago 2,50", TextoAsr.numerosALetras("tengo 25 años y a las 10:30 pago 2,50"))
    }

    @Test fun troceado() {
        assertEquals(listOf(0L to 40_000L), Troceado.trozos(0, 40_000) { a, _ -> a })
        val t = Troceado.trozos(0, 1_500_000) { a, b -> (a + b) / 2 }
        assertEquals(3, t.size)
        assertEquals(0L, t.first().first)
        assertEquals(1_500_000L, t.last().second)
        for (i in 1 until t.size) assertEquals(t[i - 1].second, t[i].first)
        assertTrue(t.all { it.second - it.first <= Troceado.TROZO_MS + Troceado.BUSQUEDA_MS })
        // Silencio en el centro de una señal.
        val m = FloatArray(16000) { if (it in 8000..9600) 0f else 0.5f }
        val pos = Troceado.posicionMasSilenciosa(m, 16000)
        assertTrue(pos in 500L..600L)
    }

    @Test fun prompt() {
        assertTrue(Prompt.inicial("").startsWith("Hola"))
        assertTrue(Prompt.inicial("VozClara, ONU; Kubernetes").endsWith("Términos: VozClara, ONU, Kubernetes."))
        assertTrue(Prompt.esAlucinacion("Subtítulos realizados por la comunidad de Amara.org"))
        assertFalse(Prompt.esAlucinacion("Hoy hablamos de transcripción."))
    }

    @Test fun catalogoValido() {
        val c = CatalogoModelos.desdeTexto(File("src/main/assets/catalogo_modelos.json").readText())
        assertEquals("ggml-large-v3-turbo-q8_0", CatalogoModelos.predeterminado(c).id)
        assertEquals("ggml-large-v3-turbo-q8_0", CatalogoModelos.paraCalidad(c, CalidadAsr.EQUILIBRADO)!!.id)
        assertEquals("parakeet-ultra-int8", CatalogoModelos.paraCalidad(c, CalidadAsr.PRECISO)!!.id)
        assertTrue(CalidadAsr.entries.all { CatalogoModelos.paraCalidad(c, it) != null })
        // Los de varios archivos (Parakeet) llevan URL y SHA-256 por archivo.
        assertTrue(c.whisper.all { m ->
            m.bytes > 0 && if (m.multiarchivo) m.archivos.all { it.sha256.length == 64 && it.url.startsWith("https://") && it.bytes > 0 }
            else m.sha256.length == 64 && m.url.startsWith("https://")
        })
        assertEquals(c.whisper.size, c.whisper.map { it.id }.distinct().size)
    }
}
