package com.vozclara.app.motores.nube

import com.vozclara.app.motores.asr.PalabraAsr
import com.vozclara.app.motores.asr.SegmentoAsr
import com.vozclara.app.motores.asr.TextoAsr
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlin.math.roundToLong

/** Palabra con hablante (antes de agrupar en segmentos). Tiempos en ms relativos al trozo. */
data class PalabraNube(val texto: String, val inicioMs: Long, val finMs: Long, val confianza: Float = 1f, val hablante: String? = null, val pegada: Boolean = false)

/**
 * Convierte la respuesta de cada API en segmentos (lógica pura, probada con JSON de ejemplo).
 * Los tiempos son relativos al trozo enviado; [duracionMs] se usa cuando el proveedor solo devuelve el texto.
 */
object ParseoNube {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun parsear(api: String, cuerpo: String, duracionMs: Long): List<SegmentoAsr> {
        val raiz = try { json.parseToJsonElement(cuerpo) } catch (e: Exception) { throw ErrorNube(TipoErrorNube.RESPUESTA, detalle = "JSON") }
        return try {
            when (api) {
                "openai" -> openai(raiz, duracionMs)
                "mistral" -> mistral(raiz, duracionMs)
                "gemini" -> gemini(raiz, duracionMs)
                "cloudflare" -> cloudflare(raiz, duracionMs)
                "elevenlabs" -> elevenlabs(raiz, duracionMs)
                "deepgram" -> deepgram(raiz, duracionMs)
                "assemblyai" -> assemblyai(raiz, duracionMs)
                "speechmatics" -> speechmatics(raiz, duracionMs)
                "gladia" -> gladia(raiz, duracionMs)
                else -> throw ErrorNube(TipoErrorNube.RESPUESTA, detalle = api)
            }
        } catch (e: ErrorNube) {
            throw e
        } catch (e: Exception) {
            throw ErrorNube(TipoErrorNube.RESPUESTA, detalle = e.javaClass.simpleName)
        }
    }

    // ── Formatos ──

    /** OpenAI y Groq: `segments[]` (verbose_json) con `words[]` opcional a nivel raíz; si no, solo `text`. */
    fun openai(r: JsonElement, duracionMs: Long): List<SegmentoAsr> {
        val o = r.jsonObject
        val palabras = o.arr("words").map { w -> PalabraNube(w.str("word"), ms(w.num("start")), ms(w.num("end"))) }
        val segs = o.arr("segments")
        if (segs.isEmpty()) return soloTexto(o.str("text"), duracionMs)
        return segs.mapNotNull { s ->
            val ini = ms(s.num("start")); val fin = ms(s.num("end"))
            val texto = TextoAsr.normalizarEspacios(s.str("text"))
            if (texto.isEmpty()) return@mapNotNull null
            val propias = palabras.filter { (it.inicioMs + it.finMs) / 2 in ini until fin.coerceAtLeast(ini + 1) }
            val conf = s.numOrNull("no_speech_prob")?.let { (1 - it).toFloat() } ?: 1f
            SegmentoAsr(ini, fin, texto, conf, propias.map { it.aPalabra() }, s.strOrNull("speaker"))
        }
    }

    /** Mistral Voxtral: `segments[]` con `start`, `end`, `text` y `speaker_id` (sin palabras). */
    fun mistral(r: JsonElement, duracionMs: Long): List<SegmentoAsr> {
        val o = r.jsonObject
        val segs = o.arr("segments")
        if (segs.isEmpty()) return soloTexto(o.str("text"), duracionMs)
        return segs.mapNotNull { s ->
            val texto = TextoAsr.normalizarEspacios(s.str("text"))
            if (texto.isEmpty()) null
            else SegmentoAsr(ms(s.num("start")), ms(s.num("end")), texto, s.numOrNull("score")?.toFloat() ?: 1f, emptyList(), s.strOrNull("speaker_id"))
        }
    }

    /**
     * Gemini (generateContent): cada `part` trae `audioTranscription` {text, speakerLabel, words[{word, startOffset, endOffset}]}
     * con tiempos como «1.5s»; con un modelo de propósito general solo llega `text`.
     */
    fun gemini(r: JsonElement, duracionMs: Long): List<SegmentoAsr> {
        val o = r.jsonObject
        val partes = o.arr("candidates").firstOrNull()?.obj("content")?.arr("parts").orEmpty()
        if (partes.isEmpty()) {
            val motivo = o.arr("candidates").firstOrNull()?.strOrNull("finishReason") ?: o.obj("promptFeedback")?.strOrNull("blockReason")
            if (motivo != null && motivo != "STOP") throw ErrorNube(TipoErrorNube.RESPUESTA, detalle = motivo)
            return emptyList()
        }
        val res = ArrayList<SegmentoAsr>()
        for (p in partes) {
            val t = p.obj("audioTranscription")
            if (t == null) { res += soloTexto(p.str("text"), duracionMs); continue }
            val palabras = t.arr("words").map { w ->
                PalabraNube(w.str("word"), duracionGoogle(w.strOrNull("startOffset")), duracionGoogle(w.strOrNull("endOffset")),
                    hablante = w.strOrNull("speakerLabel") ?: t.strOrNull("speakerLabel"))
            }
            val texto = TextoAsr.normalizarEspacios(t.strOrNull("text") ?: p.str("text"))
            if (palabras.isEmpty()) { res += soloTexto(texto, duracionMs).map { it.copy(hablante = t.strOrNull("speakerLabel")) }; continue }
            // Una parte puede ser larga: se agrupa por pausas y frases como el resto.
            res += agrupar(palabras)
        }
        return res
    }

    /** Cloudflare Workers AI: `{result: {text, segments[{start,end,text,words[]}], words[]}}`. */
    fun cloudflare(r: JsonElement, duracionMs: Long): List<SegmentoAsr> {
        val o = r.jsonObject
        if (o["success"]?.let { (it as? JsonPrimitive)?.booleanOrNull } == false) {
            throw ErrorNube(TipoErrorNube.PETICION, detalle = o.arr("errors").firstOrNull()?.strOrNull("message").orEmpty())
        }
        val res = o.obj("result") ?: o
        val segs = res.arr("segments")
        if (segs.isNotEmpty()) {
            return segs.mapNotNull { s ->
                val texto = TextoAsr.normalizarEspacios(s.str("text"))
                if (texto.isEmpty()) null
                else SegmentoAsr(ms(s.num("start")), ms(s.num("end")), texto, s.numOrNull("no_speech_prob")?.let { (1 - it).toFloat() } ?: 1f,
                    s.arr("words").map { w -> PalabraNube(w.str("word"), ms(w.num("start")), ms(w.num("end"))).aPalabra() })
            }
        }
        val palabras = res.arr("words").map { w -> PalabraNube(w.str("word"), ms(w.num("start")), ms(w.num("end"))) }
        return if (palabras.isNotEmpty()) agrupar(palabras) else soloTexto(res.str("text"), duracionMs)
    }

    /** ElevenLabs Scribe: `words[]` con `type` (word/spacing/audio_event), `start`, `end`, `speaker_id`, `logprob`. */
    fun elevenlabs(r: JsonElement, duracionMs: Long): List<SegmentoAsr> {
        val o = r.jsonObject
        val palabras = o.arr("words").filter { it.strOrNull("type") == null || it.str("type") == "word" }.map { w ->
            PalabraNube(w.str("text"), ms(w.num("start")), ms(w.num("end")),
                w.numOrNull("logprob")?.let { kotlin.math.exp(it).toFloat() } ?: 1f, w.strOrNull("speaker_id"))
        }
        return if (palabras.isNotEmpty()) agrupar(palabras) else soloTexto(o.str("text"), duracionMs)
    }

    /** Deepgram: `results.utterances[]` (si se pidieron) o `results.channels[0].alternatives[0].words[]`. */
    fun deepgram(r: JsonElement, duracionMs: Long): List<SegmentoAsr> {
        val res = r.jsonObject.obj("results") ?: throw ErrorNube(TipoErrorNube.RESPUESTA, detalle = "results")
        fun palabra(w: JsonElement) = PalabraNube(
            w.strOrNull("punctuated_word") ?: w.str("word"), ms(w.num("start")), ms(w.num("end")),
            w.numOrNull("confidence")?.toFloat() ?: 1f, w.numOrNull("speaker")?.let { "speaker_${it.toInt()}" },
        )
        val enunciados = res.arr("utterances")
        if (enunciados.isNotEmpty()) {
            return enunciados.mapNotNull { u ->
                val texto = TextoAsr.normalizarEspacios(u.str("transcript"))
                if (texto.isEmpty()) null
                else SegmentoAsr(ms(u.num("start")), ms(u.num("end")), texto, u.numOrNull("confidence")?.toFloat() ?: 1f,
                    u.arr("words").map { palabra(it).aPalabra() }, u.numOrNull("speaker")?.let { "speaker_${it.toInt()}" })
            }
        }
        val alt = res.arr("channels").firstOrNull()?.arr("alternatives")?.firstOrNull() ?: return emptyList()
        val palabras = alt.arr("words").map(::palabra)
        return if (palabras.isNotEmpty()) agrupar(palabras) else soloTexto(alt.str("transcript"), duracionMs)
    }

    /** AssemblyAI: `utterances[]` (con hablantes) o `words[]`; tiempos en milisegundos. */
    fun assemblyai(r: JsonElement, duracionMs: Long): List<SegmentoAsr> {
        val o = r.jsonObject
        fun palabra(w: JsonElement) = PalabraNube(w.str("text"), w.num("start").roundToLong(), w.num("end").roundToLong(),
            w.numOrNull("confidence")?.toFloat() ?: 1f, w.strOrNull("speaker"))
        val enunciados = o.arr("utterances")
        if (enunciados.isNotEmpty()) {
            return enunciados.mapNotNull { u ->
                val texto = TextoAsr.normalizarEspacios(u.str("text"))
                if (texto.isEmpty()) null
                else SegmentoAsr(u.num("start").roundToLong(), u.num("end").roundToLong(), texto, u.numOrNull("confidence")?.toFloat() ?: 1f,
                    u.arr("words").map { palabra(it).aPalabra() }, u.strOrNull("speaker"))
            }
        }
        val palabras = o.arr("words").map(::palabra)
        return if (palabras.isNotEmpty()) agrupar(palabras) else soloTexto(o.str("text"), duracionMs)
    }

    /** Speechmatics json-v2: `results[]` de tipo word/punctuation con `alternatives[0]` {content, confidence, speaker}. */
    fun speechmatics(r: JsonElement, duracionMs: Long): List<SegmentoAsr> {
        val palabras = ArrayList<PalabraNube>()
        for (x in r.jsonObject.arr("results")) {
            val alt = x.arr("alternatives").firstOrNull() ?: continue
            val hablante = alt.strOrNull("speaker")?.takeIf { it != "UU" }
            val p = PalabraNube(alt.str("content"), ms(x.num("start_time")), ms(x.num("end_time")),
                alt.numOrNull("confidence")?.toFloat() ?: 1f, hablante, pegada = x.strOrNull("type") == "punctuation" &&
                    x.strOrNull("attaches_to") != "next")
            palabras += p
        }
        return agrupar(palabras)
    }

    /** Gladia: `result.transcription.utterances[]` {start, end, text, speaker, confidence, words[]}; tiempos en segundos. */
    fun gladia(r: JsonElement, duracionMs: Long): List<SegmentoAsr> {
        val t = r.jsonObject.obj("result")?.obj("transcription") ?: throw ErrorNube(TipoErrorNube.RESPUESTA, detalle = "transcription")
        val enunciados = t.arr("utterances")
        if (enunciados.isEmpty()) return soloTexto(t.strOrNull("full_transcript").orEmpty(), duracionMs)
        return enunciados.mapNotNull { u ->
            val texto = TextoAsr.normalizarEspacios(u.str("text"))
            if (texto.isEmpty()) null
            else SegmentoAsr(ms(u.num("start")), ms(u.num("end")), texto, u.numOrNull("confidence")?.toFloat() ?: 1f,
                u.arr("words").map { w -> PalabraNube(w.str("word"), ms(w.num("start")), ms(w.num("end")), w.numOrNull("confidence")?.toFloat() ?: 1f).aPalabra() },
                u.numOrNull("speaker")?.let { "speaker_${it.toInt()}" })
        }
    }

    // ── Agrupación de palabras en segmentos ──

    /**
     * Agrupa palabras en segmentos: corta al cambiar de hablante, en pausas de 1 s o más, tras un punto final
     * si el segmento ya dura 4 s, y siempre a los 20 s.
     */
    fun agrupar(palabras: List<PalabraNube>): List<SegmentoAsr> {
        val res = ArrayList<SegmentoAsr>()
        var actual = ArrayList<PalabraNube>()
        fun cerrar() {
            if (actual.isEmpty()) return
            val ps = actual.map { it.aPalabra() }
            val texto = TextoAsr.unir(ps)
            if (texto.isNotEmpty()) {
                res += SegmentoAsr(actual.first().inicioMs, actual.maxOf { it.finMs }, texto,
                    actual.map { it.confianza }.average().toFloat(), ps, actual.firstNotNullOfOrNull { it.hablante })
            }
            actual = ArrayList()
        }
        for (p in palabras) {
            if (p.pegada && actual.isNotEmpty()) {
                val u = actual.last()
                actual[actual.size - 1] = u.copy(texto = u.texto + p.texto.trim(), finMs = maxOf(u.finMs, p.finMs))
                continue
            }
            if (p.texto.isBlank()) continue
            val previa = actual.lastOrNull()
            if (previa != null) {
                val cambiaHablante = p.hablante != null && previa.hablante != null && p.hablante != previa.hablante
                val pausa = p.inicioMs - previa.finMs >= 1_000
                val dura = previa.finMs - actual.first().inicioMs
                val finFrase = previa.texto.trimEnd().lastOrNull() in listOf('.', '?', '!', '…') && dura >= 4_000
                if (cambiaHablante || pausa || finFrase || dura >= 20_000) cerrar()
            }
            actual.add(p)
        }
        cerrar()
        return res
    }

    private fun soloTexto(texto: String, duracionMs: Long): List<SegmentoAsr> {
        val t = TextoAsr.normalizarEspacios(texto)
        return if (t.isEmpty()) emptyList() else listOf(SegmentoAsr(0, duracionMs, t, 1f, emptyList()))
    }

    private fun PalabraNube.aPalabra() = PalabraAsr(" " + texto.trim(), inicioMs, finMs, confianza)

    /** «1.500s» (duración de Google) → ms. */
    fun duracionGoogle(s: String?): Long = s?.trim()?.removeSuffix("s")?.toDoubleOrNull()?.let { (it * 1000).roundToLong() } ?: 0

    private fun ms(segundos: Double): Long = (segundos * 1000).roundToLong()

    // ── Acceso cómodo a JSON ──
    private fun JsonElement.obj(k: String): JsonObject? = (this as? JsonObject)?.get(k)?.takeIf { it !is JsonNull } as? JsonObject
    private fun JsonElement.arr(k: String): List<JsonElement> = ((this as? JsonObject)?.get(k) as? JsonArray)?.jsonArray.orEmpty()
    private fun JsonElement.strOrNull(k: String): String? = ((this as? JsonObject)?.get(k) as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content
    private fun JsonElement.str(k: String): String = strOrNull(k).orEmpty()
    private fun JsonElement.numOrNull(k: String): Double? = ((this as? JsonObject)?.get(k) as? JsonPrimitive)?.doubleOrNull
    private fun JsonElement.num(k: String): Double = numOrNull(k) ?: 0.0
}
