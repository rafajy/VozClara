package com.vozclara.app.motores

import com.vozclara.app.comun.ModoUso
import com.vozclara.app.datos.bd.SumaUso
import com.vozclara.app.motores.asr.AjustesTranscripcion
import com.vozclara.app.motores.asr.ContextoNube
import com.vozclara.app.motores.asr.Eleccion
import com.vozclara.app.motores.asr.MotivoSinNube
import com.vozclara.app.motores.asr.MotorElegido
import com.vozclara.app.motores.asr.SegmentoAsr
import com.vozclara.app.motores.asr.SelectorMotores
import com.vozclara.app.motores.modelos.CatalogoModelos
import com.vozclara.app.motores.nube.AjustesNube
import com.vozclara.app.motores.nube.CatalogoProveedores
import com.vozclara.app.motores.nube.EstadoUso
import com.vozclara.app.motores.nube.HttpNube
import com.vozclara.app.motores.nube.LogicaCupos
import com.vozclara.app.motores.nube.TipoErrorNube
import com.vozclara.app.motores.nube.TipoProveedor
import com.vozclara.app.motores.nube.TroceadoNube
import com.vozclara.app.motores.nube.TrozoNube
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class CatalogoNubeTest {
    private val cat = CatalogoProveedores.desdeTexto(File("src/main/assets/proveedores.json").readText())

    @Test fun catalogoCompletoYCoherente() {
        val ids = cat.transcripcion.map { it.id }
        assertEquals(listOf("groq", "gemini", "mistral", "cloudflare", "elevenlabs", "deepgram", "assemblyai", "speechmatics", "gladia", "openai"), ids)
        val apis = setOf("openai", "gemini", "mistral", "cloudflare", "elevenlabs", "deepgram", "assemblyai", "speechmatics", "gladia")
        for (p in cat.transcripcion) {
            assertTrue(p.id, p.api in apis)
            assertTrue(p.id, p.modelos.isNotEmpty() && p.modelos.none { it.contains('<') })
            assertTrue(p.id, p.endpoint.startsWith("https://") && p.prueba.startsWith("https://") && p.consola.startsWith("https://"))
            assertTrue(p.id, p.maxSegundosTrozo > TroceadoNube.BUSQUEDA_MS / 1000)
            assertTrue(p.id, p.formatoTrozo == "flac" || p.formatoTrozo == "wav")
        }
        assertEquals(TipoProveedor.PAGO, cat.proveedor("openai")!!.tipo)
        assertTrue(cat.proveedor("cloudflare")!!.necesitaCuenta)
    }
}

class TroceadoNubeTest {
    private fun energia(ms: Long, silencios: List<LongRange> = emptyList()) =
        FloatArray((ms / 100).toInt()) { i -> if (silencios.any { (i * 100L) in it }) 0.0001f else 0.05f }

    @Test fun audioCortoUnSoloTrozo() {
        val t = TroceadoNube.planificar(0, 300_000, 600_000, FloatArray(0))
        assertEquals(listOf(TrozoNube(0, 300_000, 0, 300_000)), t)
    }

    @Test fun cortaEnElSilencioSinSolape() {
        val dur = 1_500_000L
        val t = TroceadoNube.planificar(0, dur, 600_000, energia(dur, listOf(585_000L..586_000L, 1_170_000L..1_171_000L)))
        assertEquals(3, t.size)
        assertTrue(t[0].hastaMs in 585_000L..586_000L)
        assertEquals(t[0].hastaMs, t[1].desdeMs)
        assertEquals(t[0].conservarHastaMs, t[1].conservarDesdeMs)
        assertEquals(dur, t.last().hastaMs)
        t.forEach { assertTrue(it.duracionMs <= 600_000) }
    }

    @Test fun sinSilencioSolapaUnSegundo() {
        val dur = 900_000L
        val t = TroceadoNube.planificar(0, dur, 600_000, energia(dur))
        assertEquals(2, t.size)
        assertEquals(600_000, t[0].hastaMs)
        assertEquals(599_000, t[1].desdeMs)
        assertEquals(599_500, t[0].conservarHastaMs)
        assertEquals(599_500, t[1].conservarDesdeMs)
    }

    @Test fun ajustarPasaATiempoAbsolutoYQuitaElSolape() {
        val trozo = TrozoNube(599_000, 900_000, 599_500, 900_000)
        val segs = listOf(SegmentoAsr(0, 800, "repetido", 1f, emptyList()), SegmentoAsr(1_000, 4_000, "nuevo", 1f, emptyList()))
        val r = TroceadoNube.ajustar(trozo, segs)
        assertEquals(listOf("nuevo"), r.map { it.texto })
        assertEquals(600_000, r[0].inicioMs)
    }

    @Test fun solapeSinPalabrasRepetidas() {
        fun p(t: String, i: Long) = com.vozclara.app.motores.asr.PalabraAsr(" $t", i, i + 300, 1f)
        // Trozo 1 [0, 600 s) conserva hasta 599,5 s; trozo 2 empieza en 599 s y conserva desde 599,5 s.
        val t1 = TrozoNube(0, 600_000, 0, 599_500)
        val t2 = TrozoNube(599_000, 900_000, 599_500, 900_000)
        val s1 = SegmentoAsr(598_000, 600_000, "uno dos tres", 1f, listOf(p("uno", 598_000), p("dos", 598_800), p("tres", 599_400)))
        val s2 = SegmentoAsr(0, 2_000, "tres cuatro", 1f, listOf(p("tres", 400), p("cuatro", 1_200)))
        val a = TroceadoNube.ajustar(t1, listOf(s1)).single()
        val b = TroceadoNube.ajustar(t2, listOf(s2)).single()
        assertEquals("uno dos", a.texto)
        assertEquals("tres cuatro", b.texto)
        assertEquals(599_400L, b.inicioMs)
    }

    @Test fun trozosPequenosTras413() {
        val t = TroceadoNube.planificar(0, 200_000, 60_000, FloatArray(0))
        assertEquals(4, t.size)
        t.forEach { assertTrue(it.duracionMs <= 60_000) }
    }

    @Test fun empiezaDondeSeQuedoOtroProveedor() {
        val t = TroceadoNube.planificar(599_000, 700_000, 600_000, FloatArray(0), conservarDesdeMs = 599_500)
        assertEquals(599_500, t.single().conservarDesdeMs)
    }
}

class ErroresNubeTest {
    @Test fun clasificaRespuestas() {
        assertEquals(TipoErrorNube.CLAVE, HttpNube.clasificar(401, """{"error":{"message":"Invalid API Key"}}""", null).tipo)
        assertEquals(TipoErrorNube.CLAVE, HttpNube.clasificar(403, "{}", null).tipo)
        val minuto = HttpNube.clasificar(429, """{"error":{"message":"Rate limit reached on requests per minute (RPM)"}}""", "7")
        assertEquals(TipoErrorNube.LIMITE, minuto.tipo)
        assertEquals(7L, minuto.esperaS)
        assertEquals(TipoErrorNube.CUPO, HttpNube.clasificar(429, """{"error":{"message":"Rate limit reached for model on requests per day (RPD): Limit 100"}}""", null).tipo)
        // Límite por hora con espera larga: pausa temporal, no cupo del día.
        val hora = HttpNube.clasificar(429, "{}", "3600")
        assertEquals(TipoErrorNube.LIMITE, hora.tipo); assertEquals(3600L, hora.esperaS)
        val groqHora = HttpNube.clasificar(429, """{"error":{"message":"Rate limit reached for model `whisper-large-v3-turbo` on audio seconds per hour (ASH): Limit 1800, Used 1700, Requested 600. Please try again in 7m12.5s.","type":"seconds","code":"rate_limit_exceeded"}}""", null)
        assertEquals(TipoErrorNube.LIMITE, groqHora.tipo); assertEquals(433L, groqHora.esperaS)
        val geminiMinuto = HttpNube.clasificar(429, """{"error":{"code":429,"message":"You exceeded your current quota, please check your plan and billing details.","status":"RESOURCE_EXHAUSTED","details":[{"@type":"type.googleapis.com/google.rpc.QuotaFailure","violations":[{"quotaMetric":"generativelanguage.googleapis.com/generate_content_free_tier_requests","quotaId":"GenerateRequestsPerMinutePerProjectPerModel-FreeTier"}]},{"@type":"type.googleapis.com/google.rpc.RetryInfo","retryDelay":"31s"}]}}""", null)
        assertEquals(TipoErrorNube.LIMITE, geminiMinuto.tipo); assertEquals(31L, geminiMinuto.esperaS)
        val geminiDia = HttpNube.clasificar(429, """{"error":{"code":429,"message":"You exceeded your current quota","details":[{"violations":[{"quotaId":"GenerateRequestsPerDayPerProjectPerModel-FreeTier"}]}]}}""", null)
        assertEquals(TipoErrorNube.CUPO, geminiDia.tipo)
        assertTrue(HttpNube.claveValida("gsk_abc123"))
        assertFalse(HttpNube.claveValida("gsk_abc\u200b123"))
        assertFalse(HttpNube.claveValida("gsk abc"))
        assertEquals(TipoErrorNube.LIMITE, HttpNube.clasificar(429, "{}", null).tipo)
        assertEquals(TipoErrorNube.CREDITO, HttpNube.clasificar(402, "{}", null).tipo)
        assertEquals(TipoErrorNube.CREDITO, HttpNube.clasificar(401, """{"error":"Your balance is insufficient"}""", null).tipo)
        assertEquals(TipoErrorNube.GRANDE, HttpNube.clasificar(413, "", null).tipo)
        assertEquals(TipoErrorNube.SERVIDOR, HttpNube.clasificar(503, "", null).tipo)
        assertEquals(TipoErrorNube.PETICION, HttpNube.clasificar(400, """{"message":"model not found"}""", null).tipo)
        assertEquals("model not found", HttpNube.mensajeProveedor("""{"message":"model not found"}"""))
    }
}

class CuposTest {
    private val cat = CatalogoProveedores.desdeTexto(File("src/main/assets/proveedores.json").readText())
    private fun uso(peticiones: Int = 0, audioS: Long = 0, totalS: Long = 0, agotado: Boolean = false) =
        EstadoUso(SumaUso(peticiones, audioS * 1000, 0), SumaUso(peticiones, audioS * 1000, 0), SumaUso(0, totalS * 1000, 0), agotado)

    @Test fun groqPorPeticionesYAudio() {
        val g = cat.proveedor("groq")!!
        assertEquals(0.5f, LogicaCupos.fraccionUsada(g, uso(peticiones = 50))!!, 0.001f)
        assertEquals(0.5f, LogicaCupos.fraccionUsada(g, uso(audioS = 3600))!!, 0.001f)
        assertEquals(3600L, LogicaCupos.audioRestanteS(g, uso(audioS = 3600)))
        assertTrue(LogicaCupos.agotado(g, uso(peticiones = 100)))
        assertTrue(LogicaCupos.agotado(g, uso(agotado = true)))
        assertFalse(LogicaCupos.agotado(g, uso(peticiones = 99)))
    }

    @Test fun cloudflarePorNeuronasYCreditoPorSaldo() {
        val cf = cat.proveedor("cloudflare")!!
        val restante = LogicaCupos.audioRestanteS(cf, uso())!!
        assertTrue(restante in 12_800L..12_900L) // ≈ 214 min con 10.000 neuronas
        val dg = cat.proveedor("deepgram")!!
        assertEquals(200.0, LogicaCupos.saldo(dg, uso())!!, 0.001)
        assertEquals(200.0 - 0.29 * 10, LogicaCupos.saldo(dg, uso(totalS = 36_000))!!, 0.001)
        assertNull(LogicaCupos.fraccionUsada(cat.proveedor("mistral")!!, uso()))
    }
}

class SelectorNubeTest {
    private val modelos = CatalogoModelos.desdeTexto(File("src/main/assets/catalogo_modelos.json").readText())
    private val cat = CatalogoProveedores.desdeTexto(File("src/main/assets/proveedores.json").readText())
    private val local = "ggml-large-v3-turbo-q5_0"

    private fun elegir(
        modo: ModoUso, a: AjustesTranscripcion = AjustesTranscripcion(), conf: Set<String> = emptySet(), nube: AjustesNube = AjustesNube(),
        usos: Map<String, EstadoUso> = emptyMap(), red: Boolean = true, durS: Long = 60, instalados: Set<String> = setOf(local),
    ) = SelectorMotores.elegir(modo, a, modelos, { it in instalados }, 4, ContextoNube(cat, nube, conf, usos, red, durS * 1000))

    @Test fun ordenGratisCreditoPagoYOrdenDelUsuario() {
        assertEquals(listOf("groq", "gemini", "mistral", "cloudflare", "elevenlabs", "deepgram", "assemblyai", "speechmatics", "gladia"),
            SelectorMotores.ordenar(cat, AjustesNube()).map { it.id })
        val propio = SelectorMotores.ordenar(cat, AjustesNube(soloGratis = false, orden = listOf("mistral", "gladia", "groq"))).map { it.id }
        assertEquals("mistral", propio[0]); assertEquals("groq", propio[1])
        assertEquals("gladia", propio[5]); assertEquals("openai", propio.last())
    }

    @Test fun sinClavesNubeDeshabilitadaYAutomaticoLocal() {
        assertEquals(Eleccion.NubeNoDisponible(MotivoSinNube.SIN_CLAVES), elegir(ModoUso.MEDIO, AjustesTranscripcion(motor = MotorElegido.NUBE)))
        assertTrue(elegir(ModoUso.SIMPLE, durS = 7200) is Eleccion.Local)
        assertEquals(Eleccion.NubeNoDisponible(MotivoSinNube.SOLO_LOCAL),
            elegir(ModoUso.MEDIO, AjustesTranscripcion(motor = MotorElegido.NUBE), setOf("groq"), AjustesNube(soloLocal = true)))
        // El de pago no cuenta con «Solo servicios gratuitos».
        assertEquals(Eleccion.NubeNoDisponible(MotivoSinNube.SIN_CLAVES), elegir(ModoUso.MEDIO, AjustesTranscripcion(motor = MotorElegido.NUBE), setOf("openai")))
    }

    @Test fun automaticoLocalSiCortoNubeSiLargoOSinModelo() {
        assertTrue(elegir(ModoUso.SIMPLE, conf = setOf("groq"), durS = 600) is Eleccion.Local)
        val largo = elegir(ModoUso.SIMPLE, conf = setOf("groq", "deepgram"), durS = 3600) as Eleccion.Nube
        assertEquals(listOf("groq", "deepgram"), largo.opciones.nube)
        assertEquals(local, largo.opciones.modelo)
        assertTrue(largo.opciones.respaldoLocal)
        val sinModelo = elegir(ModoUso.SIMPLE, conf = setOf("groq"), instalados = emptySet()) as Eleccion.Nube
        assertEquals("", sinModelo.opciones.modelo)
        assertTrue(elegir(ModoUso.SIMPLE, conf = setOf("groq"), durS = 3600, red = false) is Eleccion.Local)
    }

    @Test fun nubeSaltaAgotadosYRespetaElExacto() {
        val usos = mapOf("groq" to EstadoUso(agotadoHoy = true))
        val e = elegir(ModoUso.MEDIO, AjustesTranscripcion(motor = MotorElegido.NUBE), setOf("groq", "mistral"), usos = usos) as Eleccion.Nube
        assertEquals(listOf("mistral"), e.opciones.nube)
        assertEquals("voxtral-mini-transcribe-3", e.opciones.modelosNube["mistral"])
        assertEquals(Eleccion.NubeNoDisponible(MotivoSinNube.AGOTADOS),
            elegir(ModoUso.MEDIO, AjustesTranscripcion(motor = MotorElegido.NUBE), setOf("groq"), usos = usos))
        val exacto = elegir(ModoUso.AVANZADO, AjustesTranscripcion(motor = MotorElegido.NUBE), setOf("groq", "mistral"),
            AjustesNube(proveedor = "mistral", modelos = mapOf("mistral" to "voxtral-small-transcribe-3"))) as Eleccion.Nube
        assertEquals(listOf("mistral"), exacto.opciones.nube)
        assertEquals("voxtral-small-transcribe-3", exacto.opciones.modelosNube["mistral"])
        assertFalse(exacto.opciones.respaldoLocal)
        assertEquals(Eleccion.NubeNoDisponible(MotivoSinNube.SIN_RED),
            elegir(ModoUso.MEDIO, AjustesTranscripcion(motor = MotorElegido.NUBE), setOf("groq"), red = false))
    }
}
