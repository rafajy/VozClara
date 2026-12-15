package com.vozclara.app.motores

import com.vozclara.app.motores.nube.ErrorNube
import com.vozclara.app.motores.nube.ParseoNube
import com.vozclara.app.motores.nube.TipoErrorNube
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Respuestas de ejemplo de cada API (formato de su documentación, diciembre de 2026). */
class ParseoNubeTest {
    @Test fun openaiYGroqVerbose() {
        val r = """{"text":"Hola, buenos días. ¿Qué tal?","segments":[
            {"id":0,"start":0.0,"end":1.8,"text":" Hola, buenos días.","no_speech_prob":0.01},
            {"id":1,"start":2.0,"end":3.1,"text":" ¿Qué tal?","no_speech_prob":0.02}],
            "words":[{"word":"Hola,","start":0.0,"end":0.5},{"word":"buenos","start":0.6,"end":1.0},{"word":"días.","start":1.0,"end":1.8},
            {"word":"¿Qué","start":2.0,"end":2.4},{"word":"tal?","start":2.4,"end":3.1}]}"""
        val s = ParseoNube.parsear("openai", r, 3_500)
        assertEquals(listOf("Hola, buenos días.", "¿Qué tal?"), s.map { it.texto })
        assertEquals(2_000L, s[1].inicioMs); assertEquals(3_100L, s[1].finMs)
        assertEquals(3, s[0].palabras.size)
        assertEquals(" buenos", s[0].palabras[1].texto)
        assertEquals(0.99f, s[0].confianza, 0.001f)
    }

    @Test fun openaiSoloTexto() {
        val s = ParseoNube.parsear("openai", """{"text":"Texto sin marcas.","usage":{"type":"duration","seconds":4}}""", 4_000)
        assertEquals(1, s.size); assertEquals(0L, s[0].inicioMs); assertEquals(4_000L, s[0].finMs)
    }

    @Test fun openaiDiarizado() {
        val r = """{"task":"transcribe","duration":4.2,"text":"Hola. Buenas.","segments":[
            {"type":"transcript.text.segment","id":"seg_001","start":0.0,"end":1.5,"text":"Hola.","speaker":"A"},
            {"type":"transcript.text.segment","id":"seg_002","start":1.8,"end":4.2,"text":"Buenas.","speaker":"B"}],
            "usage":{"type":"duration","seconds":5}}"""
        val s = ParseoNube.parsear("openai", r, 4_200)
        assertEquals(listOf("Hola.", "Buenas."), s.map { it.texto })
        assertEquals(listOf("A", "B"), s.map { it.hablante })
        assertEquals(1_800L, s[1].inicioMs)
    }

    @Test fun mistral() {
        val r = """{"model":"voxtral-mini-transcribe-3","text":"Uno. Dos.","language":null,"segments":[
            {"type":"transcription_segment","text":" Uno.","start":0.2,"end":1.0,"speaker_id":"speaker_1"},
            {"type":"transcription_segment","text":" Dos.","start":1.5,"end":2.2,"speaker_id":"speaker_2"}],
            "usage":{"prompt_audio_seconds":3}}"""
        val s = ParseoNube.parsear("mistral", r, 3_000)
        assertEquals(listOf("Uno.", "Dos."), s.map { it.texto })
        assertEquals("speaker_2", s[1].hablante)
        assertEquals(1_500L, s[1].inicioMs)
    }

    @Test fun geminiTranscripcionConPalabras() {
        val r = """{"candidates":[{"content":{"parts":[{"text":"Hola mundo.","audioTranscription":{"text":"Hola mundo.","speakerLabel":"spk:0",
            "languageCode":"es","words":[{"word":"Hola","startOffset":"0.100s","endOffset":"0.400s"},{"word":"mundo.","startOffset":"0.500s","endOffset":"0.900s"}]}}],
            "role":"model"},"finishReason":"STOP"}]}"""
        val s = ParseoNube.parsear("gemini", r, 1_000)
        assertEquals("Hola mundo.", s.single().texto)
        assertEquals(100L, s[0].inicioMs); assertEquals(900L, s[0].finMs)
        assertEquals("spk:0", s[0].hablante)
    }

    @Test fun geminiTextoYBloqueo() {
        val s = ParseoNube.parsear("gemini", """{"candidates":[{"content":{"parts":[{"text":"Solo texto."}]},"finishReason":"STOP"}]}""", 5_000)
        assertEquals(5_000L, s.single().finMs)
        val e = runCatching { ParseoNube.parsear("gemini", """{"candidates":[{"finishReason":"SAFETY"}]}""", 1_000) }.exceptionOrNull()
        assertEquals(TipoErrorNube.RESPUESTA, (e as ErrorNube).tipo)
    }

    @Test fun cloudflare() {
        val r = """{"result":{"text":"Hola. Adiós.","word_count":2,"transcription_info":{"language":"es"},"segments":[
            {"start":0.0,"end":1.0,"text":" Hola.","no_speech_prob":0.1,"words":[{"word":" Hola.","start":0.0,"end":1.0}]},
            {"start":1.2,"end":2.0,"text":" Adiós.","words":[]}],"vtt":"WEBVTT"},"success":true,"errors":[],"messages":[]}"""
        val s = ParseoNube.parsear("cloudflare", r, 2_000)
        assertEquals(listOf("Hola.", "Adiós."), s.map { it.texto })
        assertEquals(0.9f, s[0].confianza, 0.001f)
        assertEquals(" Hola.", s[0].palabras.single().texto)
        val fallo = runCatching { ParseoNube.parsear("cloudflare", """{"success":false,"errors":[{"code":5006,"message":"bad input"}],"result":null}""", 1) }
        assertEquals(TipoErrorNube.PETICION, (fallo.exceptionOrNull() as ErrorNube).tipo)
    }

    @Test fun elevenlabsQuitaEspaciosYAgrupaPorHablante() {
        val r = """{"language_code":"spa","language_probability":0.99,"text":"Hola. Sí.","words":[
            {"text":"Hola.","type":"word","start":0.1,"end":0.5,"speaker_id":"speaker_0","logprob":0.0},
            {"text":" ","type":"spacing","start":0.5,"end":0.6,"speaker_id":"speaker_0"},
            {"text":"(risas)","type":"audio_event","start":0.6,"end":0.9},
            {"text":"Sí.","type":"word","start":1.0,"end":1.3,"speaker_id":"speaker_1","logprob":-0.1}]}"""
        val s = ParseoNube.parsear("elevenlabs", r, 2_000)
        assertEquals(listOf("Hola.", "Sí."), s.map { it.texto })
        assertEquals("speaker_1", s[1].hablante)
        assertEquals(1f, s[0].confianza, 0.001f)
    }

    @Test fun deepgramEnunciadosYPalabras() {
        val conEnunciados = """{"metadata":{"duration":3.0},"results":{"channels":[{"alternatives":[{"transcript":"hola qué tal","words":[]}]}],
            "utterances":[{"start":0.1,"end":1.2,"confidence":0.97,"channel":0,"transcript":"Hola, ¿qué tal?","speaker":0,
            "words":[{"word":"hola","punctuated_word":"Hola,","start":0.1,"end":0.4,"confidence":0.99,"speaker":0}]}]}}"""
        val a = ParseoNube.parsear("deepgram", conEnunciados, 3_000)
        assertEquals("Hola, ¿qué tal?", a.single().texto)
        assertEquals("speaker_0", a[0].hablante)
        assertEquals(" Hola,", a[0].palabras.single().texto)
        val soloPalabras = """{"results":{"channels":[{"alternatives":[{"transcript":"uno dos","words":[
            {"word":"uno","punctuated_word":"Uno.","start":0.0,"end":0.4,"confidence":0.9},
            {"word":"dos","punctuated_word":"Dos.","start":2.0,"end":2.4,"confidence":0.8}]}]}]}}"""
        val b = ParseoNube.parsear("deepgram", soloPalabras, 3_000)
        assertEquals(listOf("Uno.", "Dos."), b.map { it.texto }) // pausa ≥ 1 s → dos segmentos
    }

    @Test fun assemblyaiMilisegundos() {
        val r = """{"id":"abc","status":"completed","text":"Hola. Adiós.","audio_duration":3,
            "words":[{"text":"Hola.","start":100,"end":500,"confidence":0.9,"speaker":null},{"text":"Adiós.","start":600,"end":1000,"confidence":0.8,"speaker":null}],
            "utterances":null}"""
        val s = ParseoNube.parsear("assemblyai", r, 3_000)
        assertEquals("Hola. Adiós.", s.single().texto)
        assertEquals(100L, s[0].inicioMs); assertEquals(1_000L, s[0].finMs)
        assertNull(s[0].hablante)
        val hablantes = """{"status":"completed","utterances":[{"speaker":"A","text":"Hola.","confidence":0.9,"start":0,"end":800,"words":[]},
            {"speaker":"B","text":"Buenas.","confidence":0.9,"start":900,"end":1500,"words":[]}]}"""
        assertEquals(listOf("A", "B"), ParseoNube.parsear("assemblyai", hablantes, 2_000).map { it.hablante })
    }

    @Test fun speechmaticsPuntuacionPegada() {
        val r = """{"format":"2.9","results":[
            {"type":"word","start_time":0.1,"end_time":0.5,"alternatives":[{"content":"Hola","confidence":0.98,"language":"es","speaker":"S1"}]},
            {"type":"punctuation","start_time":0.5,"end_time":0.5,"attaches_to":"previous","alternatives":[{"content":",","confidence":1.0,"speaker":"S1"}]},
            {"type":"word","start_time":0.6,"end_time":0.9,"alternatives":[{"content":"amigo","confidence":0.95,"speaker":"S1"}]},
            {"type":"punctuation","start_time":0.9,"end_time":0.9,"attaches_to":"previous","alternatives":[{"content":".","confidence":1.0,"speaker":"S1"}]},
            {"type":"word","start_time":1.0,"end_time":1.3,"alternatives":[{"content":"Sí","confidence":0.9,"speaker":"S2"}]}]}"""
        val s = ParseoNube.parsear("speechmatics", r, 2_000)
        assertEquals(listOf("Hola, amigo.", "Sí"), s.map { it.texto })
        assertEquals("S2", s[1].hablante)
    }

    @Test fun gladiaEnunciados() {
        val r = """{"id":"x","status":"done","result":{"transcription":{"full_transcript":"Hola. Adiós.","languages":["es"],"utterances":[
            {"start":0.2,"end":1.0,"text":" Hola.","confidence":0.9,"channel":0,"speaker":0,"language":"es","words":[{"word":" Hola.","start":0.2,"end":1.0,"confidence":0.9}]},
            {"start":1.4,"end":2.0,"text":"Adiós.","confidence":0.8,"channel":0,"speaker":1,"language":"es","words":[]}]}}}"""
        val s = ParseoNube.parsear("gladia", r, 2_000)
        assertEquals(listOf("Hola.", "Adiós."), s.map { it.texto })
        assertEquals("speaker_1", s[1].hablante)
        assertEquals(200L, s[0].palabras.single().inicioMs)
    }

    @Test fun respuestaRotaEsErrorDeRespuesta() {
        val e = runCatching { ParseoNube.parsear("openai", "<html>502</html>", 1) }.exceptionOrNull()
        assertTrue(e is ErrorNube && e.tipo == TipoErrorNube.RESPUESTA)
    }

    @Test fun agrupaFrasesLargas() {
        val palabras = (0 until 60).map { i ->
            com.vozclara.app.motores.nube.PalabraNube(if (i % 15 == 14) "fin." else "palabra", i * 400L, i * 400L + 350)
        }
        val s = ParseoNube.agrupar(palabras)
        assertTrue(s.size >= 3)
        s.forEach { assertTrue(it.finMs - it.inicioMs <= 20_500) }
        assertEquals(1_000L, ParseoNube.duracionGoogle("1s"))
        assertEquals(1_500L, ParseoNube.duracionGoogle("1.500s"))
    }
}
