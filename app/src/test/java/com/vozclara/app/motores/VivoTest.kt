package com.vozclara.app.motores

import com.vozclara.app.captura.AjustesGrabacion
import com.vozclara.app.comun.ModoUso
import com.vozclara.app.motores.asr.ContextoNube
import com.vozclara.app.motores.asr.MotorElegido
import com.vozclara.app.motores.asr.SegmentoAsr
import com.vozclara.app.motores.asr.vivo.AcumuladorVivo
import com.vozclara.app.motores.asr.vivo.DetectorVoz
import com.vozclara.app.motores.asr.vivo.EleccionVivo
import com.vozclara.app.motores.asr.vivo.EventoVivo
import com.vozclara.app.motores.asr.vivo.LatenciaVivo
import com.vozclara.app.motores.asr.vivo.MotivoSinVivo
import com.vozclara.app.motores.asr.vivo.MotorVivoLocal
import com.vozclara.app.motores.asr.vivo.SegmentadorVoz
import com.vozclara.app.motores.asr.vivo.SelectorVivo
import com.vozclara.app.motores.asr.vivo.VadEnergia
import com.vozclara.app.motores.modelos.CatalogoModelos
import com.vozclara.app.motores.nube.AjustesNube
import com.vozclara.app.motores.nube.CatalogoProveedores
import com.vozclara.app.motores.nube.TipoErrorNube
import com.vozclara.app.motores.nube.vivo.AssemblyAi
import com.vozclara.app.motores.nube.vivo.Deepgram
import com.vozclara.app.motores.nube.vivo.ElevenLabs
import com.vozclara.app.motores.nube.vivo.Gladia
import com.vozclara.app.motores.nube.vivo.Mistral
import com.vozclara.app.motores.nube.vivo.ProtocoloVivo
import com.vozclara.app.motores.nube.vivo.SesionStreaming
import com.vozclara.app.motores.nube.vivo.Speechmatics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.PI
import kotlin.math.sin

class VivoTest {
    private val v = DetectorVoz.VENTANA
    private val msV = v * 1000L / DetectorVoz.FRECUENCIA // 32 ms

    /** Pasa [patron] (prob. por ventana) por el segmentador y devuelve los tramos cerrados. */
    private fun segmentar(s: SegmentadorVoz, patron: List<Float>) = patron.mapNotNull { s.procesar(FloatArray(v), it) }

    // ── Segmentador ──

    @Test fun cierraTramoTrasSilencioConPrerrollo() {
        val s = SegmentadorVoz(silencioFinMs = 500)
        val patron = List(20) { 0f } + List(40) { 0.9f } + List(30) { 0f }
        val tramos = segmentar(s, patron)
        assertEquals(1, tramos.size)
        val t = tramos[0]
        // Empieza ~200 ms antes de la voz (20 × 32 = 640 ms; prerrollo de 6 ventanas = 192 ms).
        assertEquals(20 * msV - 6 * msV, t.inicioMs)
        // Voz (40 ventanas) + prerrollo + poca cola, sin los 500 ms de silencio.
        assertTrue(t.duracionMs in (40 * msV)..(40 * msV + 6 * msV + 3 * msV))
        assertNull(s.instantanea())
    }

    @Test fun descartaRuidoCorto() {
        val s = SegmentadorVoz(minVozMs = 250)
        assertTrue(segmentar(s, List(5) { 0f } + List(3) { 0.9f } + List(30) { 0f }).isEmpty())
    }

    @Test fun cortaHablaContinuaEnElPuntoMenosProbable() {
        val s = SegmentadorVoz(maxTramoMs = 5_000, busquedaCorteMs = 2_000)
        // 10 s de voz continua con un «valle» (prob. 0,6) hacia los 4 s.
        val patron = List(320) { i -> if (i == 125) 0.6f else 0.95f }
        val tramos = segmentar(s, patron)
        assertTrue(tramos.isNotEmpty())
        assertEquals(126 * msV, tramos[0].duracionMs)
        // El siguiente tramo empieza justo donde acabó el anterior (sin perder audio).
        val siguiente = tramos.getOrNull(1) ?: s.vaciar()!!
        assertEquals(tramos[0].inicioMs + tramos[0].duracionMs, siguiente.inicioMs)
    }

    @Test fun instantaneaYVaciarAlTerminar() {
        val s = SegmentadorVoz()
        segmentar(s, List(30) { 0.9f })
        val i = s.instantanea()
        assertNotNull(i)
        assertEquals(30 * msV, i!!.duracionMs)
        val f = s.vaciar()
        assertEquals(i.serie, f!!.serie)
        assertEquals(i.serie + 1, s.serieActual)
    }

    @Test fun vadEnergiaDistingueVozDeSilencio() {
        val d = VadEnergia()
        val ruido = FloatArray(v) { ((it * 7919) % 13 - 6) * 0.0002f }
        repeat(50) { d.probabilidad(ruido) }
        assertTrue(d.probabilidad(ruido) < 0.2f)
        val voz = FloatArray(v) { (0.3 * sin(2 * PI * 220 * it / 16_000)).toFloat() }
        assertTrue(d.probabilidad(voz) > 0.8f)
    }

    @Test fun audioCtxProporcionalAlTramo() {
        assertEquals(128, MotorVivoLocal.audioCtx(8_000)) // 0,5 s → mínimo
        assertEquals(5 * 50 + 64, MotorVivoLocal.audioCtx(5 * 16_000))
        assertEquals(1500, MotorVivoLocal.audioCtx(40 * 16_000))
    }

    @Test fun limpiezaDelTextoLocal() {
        assertNull(com.vozclara.app.motores.asr.vivo.TextoVivoLocal.limpiar("[Música]"))
        assertNull(com.vozclara.app.motores.asr.vivo.TextoVivoLocal.limpiar(" (risas) "))
        // Bucle de repetición que dio whisper con un tramo de 1 s.
        assertEquals("Ueno, ¡sí, asato!", com.vozclara.app.motores.asr.vivo.TextoVivoLocal.limpiar("Ueno, ¡sí, asato! Ueno, ¡sí, asato! Ueno, ¡sí, asato!"))
        assertEquals("Hola. Adiós.", com.vozclara.app.motores.asr.vivo.TextoVivoLocal.limpiar("Hola. hola. Adiós."))
        assertEquals("Buenos días a todos.", com.vozclara.app.motores.asr.vivo.TextoVivoLocal.limpiar("Buenos días a todos."))
    }

    @Test fun limpiezaDeBuclesDentroDeUnaFrase() {
        val l = com.vozclara.app.motores.asr.vivo.TextoVivoLocal::limpiar
        // Bucle visto en el móvil en la fase 16 (tramo cortado al parar la grabación).
        assertEquals("y confirmar los responsables de que... la nera por último.",
            l("y confirmar los responsables de que... " + "la nera, ".repeat(23) + "la n por último."))
        assertEquals("gracias", l("gracias gracias gracias gracias"))
        assertEquals("vale, sí, de acuerdo", l("vale, sí, vale, sí, vale, sí, de acuerdo"))
        // Dos repeticiones no son un bucle; tampoco se toca el texto normal.
        assertEquals("muy muy bien", l("muy muy bien"))
        // Palabras reales que empiezan como la repetida no son un trozo cortado (revisión de la fase 16).
        assertEquals("eso, es lo que quiero", l("eso, eso, eso, es lo que quiero"))
        assertEquals("entonces, en la sala", l("entonces, entonces, entonces, en la sala"))
        assertEquals("es decir, es de Madrid", l("es decir, es decir, es decir, es de Madrid"))
        assertEquals("la nera", l("la nera, la nera, la nera, la ne"))
        assertEquals("En primer lugar, el equipo de diseño.", l("En primer lugar, el equipo de diseño."))
    }

    // ── Acumulador ──

    @Test fun parcialSeSustituyeYFinalConfirma() {
        val a = AcumuladorVivo()
        a.aplicar(EventoVivo.Parcial("hola"), 500)
        a.aplicar(EventoVivo.Parcial("hola qué"), 900)
        assertEquals("hola qué", a.texto().provisional)
        a.aplicar(EventoVivo.Final("Hola, ¿qué tal?", 0, 1_200), 1_300)
        assertEquals("", a.texto().provisional)
        assertEquals("Hola, ¿qué tal?", a.texto().confirmado)
    }

    @Test fun unirTrozosSinPuntoYSepararFrases() {
        val a = AcumuladorVivo()
        a.aplicar(EventoVivo.Final("Esto es", 0, 800), 0)
        a.aplicar(EventoVivo.Final("una prueba.", 900, 1_800), 0)
        a.aplicar(EventoVivo.Final("Segunda frase", 2_000, 3_000), 0)
        val s = a.segmentos()
        assertEquals(2, s.size)
        assertEquals("Esto es una prueba.", s[0].texto)
        assertEquals(0L, s[0].inicioMs); assertEquals(1_800L, s[0].finMs)
    }

    @Test fun mismoIdSustituyeYDesplazamiento() {
        val a = AcumuladorVivo()
        a.desplazamientoMs = 10_000
        a.aplicar(EventoVivo.Final("hola que tal", 0, 1_000, id = "t1"), 0)
        a.aplicar(EventoVivo.Final("Hola, ¿qué tal?", 0, 1_000, id = "t1"), 0)
        val s = a.segmentos()
        assertEquals(1, s.size)
        assertEquals("Hola, ¿qué tal?", s[0].texto)
        assertEquals(10_000L, s[0].inicioMs)
    }

    @Test fun deltasSeAnadenHastaFinDeFrase() {
        val a = AcumuladorVivo()
        a.aplicar(EventoVivo.Delta("Hola"), 500)
        a.aplicar(EventoVivo.Delta(" a todos."), 1_000)
        a.aplicar(EventoVivo.Delta(" Empezamos"), 1_500)
        val s = a.segmentos()
        assertEquals(listOf("Hola a todos.", "Empezamos"), s.map { it.texto })
        a.consolidar(2_000)
        assertEquals(2, a.segmentos().size)
    }

    @Test fun consolidarGuardaElProvisional() {
        val a = AcumuladorVivo()
        a.confirmar(SegmentoAsr(0, 1_000, "Primera.", 1f, emptyList()))
        a.aplicar(EventoVivo.Parcial("y lo último"), 0)
        a.consolidar(2_500)
        assertEquals("Primera. y lo último", a.texto().confirmado)
        assertEquals(2_500L, a.segmentos().last().finMs)
    }

    // ── Protocolos (ejemplos según la documentación oficial) ──

    private val sesion = SesionStreaming("m", LatenciaVivo.NORMAL, listOf("VozClara", "ONU"))

    @Test fun deepgram() {
        val p = Deepgram()
        val url = p.url("wss://api.deepgram.com/v1/listen", sesion.copy(modelo = "nova-3"))
        assertTrue(url.contains("model=nova-3") && url.contains("language=es") && url.contains("encoding=linear16") && url.contains("sample_rate=16000"))
        assertTrue(url.contains("interim_results=true") && url.contains("keyterm=VozClara"))
        val parcial = """{"type":"Results","is_final":false,"start":0.0,"duration":1.2,"channel":{"alternatives":[{"transcript":"hola a","confidence":0.9,"words":[]}]}}"""
        assertEquals(listOf(EventoVivo.Parcial("hola a")), p.parsear(parcial))
        val final = """{"type":"Results","is_final":true,"speech_final":true,"start":1.5,"duration":1.0,"channel":{"alternatives":[{"transcript":"hola a todos","confidence":0.95,
            "words":[{"word":"hola","start":1.5,"end":1.8,"confidence":0.99,"punctuated_word":"Hola"},{"word":"todos","start":2.0,"end":2.5,"confidence":0.9,"punctuated_word":"todos."}]}]}}"""
        val f = p.parsear(final).single() as EventoVivo.Final
        assertEquals(1_500L, f.inicioMs); assertEquals(2_500L, f.finMs)
        assertEquals(listOf("Hola", "todos."), f.palabras.map { it.texto })
        assertEquals(listOf(EventoVivo.Fin), p.parsear("""{"type":"Metadata","request_id":"x","duration":3.0}"""))
        assertEquals("""{"type":"CloseStream"}""", p.mensajeFin(10))
    }

    @Test fun assemblyAi() {
        val p = AssemblyAi()
        val url = p.url("wss://streaming.assemblyai.com/v3/ws", sesion.copy(modelo = "universal-3-6-pro"))
        assertTrue(url.contains("speech_model=universal-3-6-pro") && url.contains("encoding=pcm_s16le") && url.contains("language_codes=%5B%22es%22%5D"))
        assertTrue(url.contains("format_turns=true"))
        assertEquals(TipoErrorNube.CLAVE, p.errorCierre(1008)); assertNull(p.errorCierre(3008)); assertEquals(TipoErrorNube.PETICION, p.errorCierre(3006))
        assertEquals(TipoErrorNube.PETICION, Deepgram().errorCierre(1008)); assertNull(Deepgram().errorCierre(1000))
        val parcial = """{"type":"Turn","turn_order":0,"turn_is_formatted":false,"end_of_turn":false,"transcript":"hola a","words":[]}"""
        assertEquals(listOf(EventoVivo.Parcial("hola a", "aai:0")), p.parsear(parcial))
        val final = """{"type":"Turn","turn_order":0,"turn_is_formatted":true,"end_of_turn":true,"transcript":"Hola a todos.",
            "words":[{"text":"Hola","start":400,"end":700,"confidence":0.9,"word_is_final":true},{"text":"todos.","start":900,"end":1300,"confidence":0.8,"word_is_final":true}]}"""
        val f = p.parsear(final).single() as EventoVivo.Final
        assertEquals("aai:0", f.id); assertEquals(400L, f.inicioMs); assertEquals(1_300L, f.finMs)
        assertEquals(listOf(EventoVivo.Fin), p.parsear("""{"type":"Termination","audio_duration_seconds":5}"""))
        assertEquals(TipoErrorNube.PETICION.name, (p.parsear("""{"type":"Error","error_code":3006,"error":"bad"}""").single() as EventoVivo.Error).clave)
    }

    @Test fun speechmatics() {
        val p = Speechmatics()
        val inicio = p.mensajeInicial(sesion.copy(modelo = "enhanced"))
        assertTrue(inicio.contains("\"message\":\"StartRecognition\"") && inicio.contains("\"encoding\":\"pcm_s16le\"") && inicio.contains("\"language\":\"es\""))
        assertTrue(inicio.contains("\"enable_partials\":true") && inicio.contains("additional_vocab"))
        assertEquals(listOf(EventoVivo.Parcial("hola a")), p.parsear("""{"message":"AddPartialTranscript","metadata":{"start_time":0.1,"end_time":0.9,"transcript":"hola a"},"results":[]}"""))
        val f = p.parsear(
            """{"message":"AddTranscript","metadata":{"start_time":0.1,"end_time":1.2,"transcript":"Hola a todos."},
            "results":[{"type":"word","start_time":0.1,"end_time":0.4,"alternatives":[{"content":"Hola","confidence":0.98}]},
            {"type":"punctuation","start_time":1.2,"end_time":1.2,"attaches_to":"previous","alternatives":[{"content":".","confidence":1}]}]}""",
        ).single() as EventoVivo.Final
        assertEquals("Hola a todos.", f.texto); assertEquals(100L, f.inicioMs); assertEquals(1, f.palabras.size)
        assertEquals("""{"message":"EndOfStream","last_seq_no":42}""", p.mensajeFin(42))
        assertEquals(listOf(EventoVivo.Fin), p.parsear("""{"message":"EndOfTranscript"}"""))
        assertEquals(listOf(EventoVivo.Listo), p.parsear("""{"message":"RecognitionStarted","id":"x"}"""))
        assertTrue(p.esperaListo)
        assertEquals(TipoErrorNube.CLAVE, p.errorCierre(4001)); assertEquals(TipoErrorNube.CUPO, p.errorCierre(4005)); assertNull(p.errorCierre(4013))
    }

    @Test fun gladia() {
        val p = Gladia()
        val cuerpo = p.inicioHttp(sesion.copy(modelo = "solaria-1"))
        assertTrue(cuerpo.contains("\"encoding\":\"wav/pcm\"") && cuerpo.contains("\"sample_rate\":16000") && cuerpo.contains("\"receive_partial_transcripts\":true"))
        assertEquals("wss://api.gladia.io/v2/live?token=abc", p.urlSocket("""{"id":"1","url":"wss://api.gladia.io/v2/live?token=abc"}"""))
        val msg = """{"session_id":"s","type":"transcript","data":{"id":"u1","is_final":%s,"utterance":{"start":0.5,"end":1.5,"confidence":0.9,"channel":0,"text":"Hola","language":"es",
            "words":[{"word":"Hola","start":0.5,"end":0.9,"confidence":0.9}]}}}"""
        assertEquals(listOf(EventoVivo.Parcial("Hola", "gl:u1")), p.parsear(msg.format("false")))
        val f = p.parsear(msg.format("true")).single() as EventoVivo.Final
        assertEquals("gl:u1", f.id); assertEquals(500L, f.inicioMs)
    }

    @Test fun mistral() {
        val p = Mistral()
        assertEquals("wss://x/realtime?model=voxtral-mini-transcribe-realtime-3", p.url("wss://x/realtime", sesion.copy(modelo = "voxtral-mini-transcribe-realtime-3")))
        val inicio = p.mensajeInicial(sesion)
        assertTrue(inicio.contains("\"type\":\"session.update\"") && inicio.contains("\"target_streaming_delay_ms\":480") && inicio.contains("\"language\":\"es\""))
        assertEquals("""{"type":"input_audio.append","audio":"QUJD"}""", p.audioJson("QUJD"))
        assertEquals(listOf(EventoVivo.Delta(" hola")), p.parsear("""{"type":"transcription.text.delta","text":" hola"}"""))
        assertEquals(listOf(EventoVivo.Fin), p.parsear("""{"type":"transcription.done","text":"hola"}"""))
        assertEquals(TipoErrorNube.PETICION.name, (p.parsear("""{"type":"error","error":{"message":"x","code":1}}""").single() as EventoVivo.Error).clave)
    }

    @Test fun elevenLabs() {
        val p = ElevenLabs()
        val url = p.url("wss://api.elevenlabs.io/v1/speech-to-text/realtime", sesion.copy(modelo = "scribe_v2_realtime"))
        assertTrue(url.contains("model_id=scribe_v2_realtime") && url.contains("audio_format=pcm_16000") && url.contains("commit_strategy=vad"))
        assertEquals(listOf(EventoVivo.Parcial("hola")), p.parsear("""{"message_type":"partial_transcript","text":"hola"}"""))
        val sinTiempos = p.parsear("""{"message_type":"committed_transcript","text":"Hola."}""").single() as EventoVivo.Final
        val conTiempos = p.parsear(
            """{"message_type":"committed_transcript_with_timestamps","text":"Hola.","language_code":"es",
            "words":[{"text":"Hola.","start":0.2,"end":0.6,"type":"word","logprob":0.0},{"text":" ","start":0.6,"end":0.6,"type":"spacing"}]}""",
        ).single() as EventoVivo.Final
        assertEquals(sinTiempos.id, conTiempos.id) // el segundo sustituye al primero
        assertEquals(1, conTiempos.palabras.size); assertEquals(200L, conTiempos.inicioMs)
        assertEquals(TipoErrorNube.CLAVE.name, (p.parsear("""{"message_type":"auth_error","error":"bad key"}""").single() as EventoVivo.Error).clave)
        p.mensajeFin(0)
        // Tras pedir el cierre, el fin llega con la versión con tiempos (la última de cada confirmación).
        assertTrue(!p.parsear("""{"message_type":"committed_transcript","text":"Fin."}""").contains(EventoVivo.Fin))
        assertTrue(p.parsear("""{"message_type":"committed_transcript_with_timestamps","text":"Fin.","words":[]}""").contains(EventoVivo.Fin))
    }

    @Test fun catalogoConStreamingParaLosSeis() {
        val cat = CatalogoProveedores.desdeTexto(File("src/main/assets/proveedores.json").readText())
        val vivos = cat.transcripcion.filter { it.vivo }
        assertEquals(setOf("mistral", "elevenlabs", "deepgram", "assemblyai", "speechmatics", "gladia"), vivos.map { it.id }.toSet())
        for (p in vivos) {
            assertTrue(p.id, p.vivoUrl.startsWith(if (p.id == "gladia") "https://" else "wss://") && p.vivoModelos.isNotEmpty())
            assertNotNull(p.id, ProtocoloVivo.para(p.api))
        }
    }

    // ── Selector ──

    private val modelos = CatalogoModelos.desdeTexto(File("src/main/assets/catalogo_modelos.json").readText())
    private val nube = CatalogoProveedores.desdeTexto(File("src/main/assets/proveedores.json").readText())
    private fun ctx(vararg claves: String, soloLocal: Boolean = false, avisos: Set<String> = emptySet()) =
        ContextoNube(nube, AjustesNube(soloLocal = soloLocal, avisosAceptados = avisos), claves.toSet())

    @Test fun automaticoPrefiereLocalRapidoYLuegoNube() {
        val g = AjustesGrabacion(vivo = true)
        val rapido = SelectorVivo.elegir(ModoUso.SIMPLE, g, modelos, { it == "ggml-base-q5_1" || it == "ggml-large-v3-turbo-q5_0" }, ctx("deepgram"))
        assertEquals("ggml-base-q5_1", (rapido as EleccionVivo.Local).modelo.id)
        val soloTurbo = SelectorVivo.elegir(ModoUso.SIMPLE, g, modelos, { it == "ggml-large-v3-turbo-q5_0" }, ctx("deepgram"))
        assertEquals("deepgram", (soloTurbo as EleccionVivo.Nube).proveedor.id)
        assertEquals("nova-3", soloTurbo.modelo)
        val sinNube = SelectorVivo.elegir(ModoUso.SIMPLE, g, modelos, { it == "ggml-large-v3-turbo-q5_0" }, ctx())
        assertEquals("ggml-large-v3-turbo-q5_0", (sinNube as EleccionVivo.Local).modelo.id)
        assertEquals(EleccionVivo.NoDisponible(MotivoSinVivo.SIN_NADA), SelectorVivo.elegir(ModoUso.SIMPLE, g, modelos, { false }, ctx()))
    }

    @Test fun nubeRespetaOrdenAvisosYSoloLocal() {
        val g = AjustesGrabacion(vivo = true, vivoMotor = MotorElegido.NUBE)
        // Mistral (GRATIS) va antes que Deepgram (CRÉDITO) solo si se aceptó su aviso de privacidad.
        val sinAviso = SelectorVivo.elegir(ModoUso.MEDIO, g, modelos, { false }, ctx("mistral", "deepgram")) as EleccionVivo.Nube
        assertEquals("deepgram", sinAviso.proveedor.id)
        val conAviso = SelectorVivo.elegir(ModoUso.MEDIO, g, modelos, { false }, ctx("mistral", "deepgram", avisos = setOf("mistral"))) as EleccionVivo.Nube
        assertEquals("mistral", conAviso.proveedor.id)
        assertEquals(
            EleccionVivo.NoDisponible(MotivoSinVivo.SIN_NUBE),
            SelectorVivo.elegir(ModoUso.MEDIO, g, modelos, { true }, ctx("deepgram", soloLocal = true)),
        )
        // Groq no tiene streaming.
        assertEquals(EleccionVivo.NoDisponible(MotivoSinVivo.SIN_NUBE), SelectorVivo.elegir(ModoUso.MEDIO, g, modelos, { false }, ctx("groq")))
        val exacto = SelectorVivo.elegir(ModoUso.AVANZADO, g.copy(vivoProveedor = "gladia"), modelos, { false }, ctx("deepgram", "gladia")) as EleccionVivo.Nube
        assertEquals("gladia", exacto.proveedor.id)
    }

    @Test fun modeloElegidoYLatencia() {
        val g = AjustesGrabacion(vivo = true, vivoMotor = MotorElegido.LOCAL, vivoModelo = "ggml-small-q5_1", vivoLatencia = LatenciaVivo.BAJA)
        val e = SelectorVivo.elegir(ModoUso.AVANZADO, g, modelos, { true }, ctx())
        assertEquals("ggml-small-q5_1", (e as EleccionVivo.Local).modelo.id)
        assertEquals(LatenciaVivo.BAJA, SelectorVivo.config(e, g, ModoUso.AVANZADO, "", 4, "x")!!.latencia)
        assertEquals(LatenciaVivo.NORMAL, SelectorVivo.config(e, g, ModoUso.MEDIO, "", 4, "x")!!.latencia)
        assertEquals(EleccionVivo.NoDisponible(MotivoSinVivo.SIN_MODELO), SelectorVivo.elegir(ModoUso.MEDIO, g, modelos, { false }, ctx("deepgram")))
    }
}
