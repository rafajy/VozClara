package com.vozclara.app.motores.nube.vivo

import com.vozclara.app.motores.asr.PalabraAsr
import com.vozclara.app.motores.asr.vivo.EventoVivo
import com.vozclara.app.motores.asr.vivo.LatenciaVivo
import com.vozclara.app.motores.nube.TipoErrorNube
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.net.URLEncoder

/** Datos para abrir una sesión de streaming. Audio siempre PCM s16le mono a 16 kHz. */
data class SesionStreaming(val modelo: String, val latencia: LatenciaVivo, val vocabulario: List<String>)

/**
 * Protocolo WebSocket de un proveedor (documentación oficial consultada el 2026-12-15). Las funciones son puras
 * (con tests); la conexión la hace [MotorVivoNube]. Una instancia por conexión (algunos guardan estado).
 */
interface ProtocoloVivo {
    /** URL del WebSocket (o, en Gladia, la del POST que la devuelve). */
    fun url(base: String, s: SesionStreaming): String
    /** Gladia: cuerpo JSON del POST inicial que devuelve la URL del WebSocket. null = conexión directa. */
    fun inicioHttp(s: SesionStreaming): String? = null
    /** Primer mensaje de texto tras conectar (configuración), si hace falta. */
    fun mensajeInicial(s: SesionStreaming): String? = null
    /** true = audio en tramas binarias; false = JSON con base64 ([audioJson]). */
    val audioBinario: Boolean get() = true
    fun audioJson(base64: String): String = ""
    /** Mensaje para cerrar ordenadamente; [enviados] = nº de tramas de audio enviadas. null = cerrar el socket. */
    fun mensajeFin(enviados: Int): String?
    /** Mensaje para mantener viva la conexión en pausa (null = no hace falta o no existe). */
    fun mantener(): String? = null
    fun parsear(texto: String): List<EventoVivo>
    /** true si hay que esperar [EventoVivo.Listo] antes de mandar audio. */
    val esperaListo: Boolean get() = false
    /** Tipo de error de un código de cierre del WebSocket (null = cierre normal o corte reintentable). */
    fun errorCierre(codigo: Int): TipoErrorNube? = when (codigo) {
        1000, 1001, 1006, 1011, 1012, 1013 -> null
        1008 -> TipoErrorNube.CLAVE
        else -> if (codigo in 4000..4999) TipoErrorNube.PETICION else null
    }

    companion object {
        /** Protocolo para el campo `api` de `proveedores.json`. */
        fun para(api: String): ProtocoloVivo? = when (api) {
            "deepgram" -> Deepgram()
            "assemblyai" -> AssemblyAi()
            "speechmatics" -> Speechmatics()
            "gladia" -> Gladia()
            "mistral" -> Mistral()
            "elevenlabs" -> ElevenLabs()
            else -> null
        }
    }
}

private val json = Json { ignoreUnknownKeys = true }

private fun objeto(texto: String): JsonObject? = runCatching { json.parseToJsonElement(texto).jsonObject }.getOrNull()
private fun JsonObject.cad(k: String): String? = (this[k] as? JsonPrimitive)?.contentOrNull
private fun JsonObject.num(k: String): Double? = (this[k] as? JsonPrimitive)?.doubleOrNull
private fun JsonObject.bool(k: String): Boolean = (this[k] as? JsonPrimitive)?.booleanOrNull == true
private fun JsonObject.obj(k: String): JsonObject? = this[k] as? JsonObject
private fun JsonObject.arr(k: String): JsonArray? = this[k] as? JsonArray
private fun seg(s: Double?): Long? = s?.let { (it * 1000).toLong() }
private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

/** Palabras con tiempos en segundos. */
private fun palabrasSeg(a: JsonArray?, campoTexto: String, campoProb: String = "confidence"): List<PalabraAsr> =
    a.orEmpty().mapNotNull { e ->
        val o = e as? JsonObject ?: return@mapNotNull null
        val t = o.cad(campoTexto)?.trim().orEmpty()
        if (t.isEmpty()) return@mapNotNull null
        PalabraAsr(t, seg(o.num("start")) ?: 0, seg(o.num("end")) ?: 0, (o.num(campoProb) ?: 1.0).toFloat())
    }

private fun errorDe(tipo: TipoErrorNube, detalle: String?) = EventoVivo.Error(tipo.name, detalle.orEmpty().take(200))

/** Deepgram /v1/listen: audio binario; `Results` con `is_final`; `CloseStream` → `Metadata` y cierre. */
class Deepgram : ProtocoloVivo {
    override fun url(base: String, s: SesionStreaming): String = buildString {
        append(base).append("?model=").append(enc(s.modelo)).append("&language=es&encoding=linear16&sample_rate=16000&channels=1")
        append("&interim_results=true&punctuate=true&smart_format=true&endpointing=").append(if (s.latencia == LatenciaVivo.BAJA) 200 else 400)
        // nova-3: keyterm; modelos anteriores: keywords.
        val p = if (s.modelo.startsWith("nova-3")) "keyterm" else "keywords"
        s.vocabulario.take(50).forEach { append('&').append(p).append('=').append(enc(it)) }
    }
    override fun mensajeFin(enviados: Int) = """{"type":"CloseStream"}"""
    override fun mantener() = """{"type":"KeepAlive"}"""
    // 1008: datos no válidos; la clave mala falla ya al conectar (HTTP 401).
    override fun errorCierre(codigo: Int): TipoErrorNube? = when (codigo) { 1008 -> TipoErrorNube.PETICION; else -> super.errorCierre(codigo) }
    override fun parsear(texto: String): List<EventoVivo> {
        val o = objeto(texto) ?: return emptyList()
        return when (o.cad("type")) {
            "Results" -> {
                val alt = o.obj("channel")?.arr("alternatives")?.firstOrNull() as? JsonObject ?: return emptyList()
                val t = alt.cad("transcript").orEmpty()
                if (o.bool("is_final")) {
                    val ini = o.num("start"); val dur = o.num("duration")
                    listOf(EventoVivo.Final(t, seg(ini), seg(if (ini != null && dur != null) ini + dur else null), palabrasSeg(alt.arr("words"), "punctuated_word")))
                } else listOf(EventoVivo.Parcial(t))
            }
            "Metadata" -> listOf(EventoVivo.Fin)
            "Error" -> listOf(errorDe(TipoErrorNube.PETICION, o.cad("description") ?: o.cad("message")))
            else -> emptyList()
        }
    }
}

/** AssemblyAI Universal Streaming v3: audio binario; `Turn` (parcial hasta `end_of_turn` con formato); `Terminate`. */
class AssemblyAi : ProtocoloVivo {
    override fun url(base: String, s: SesionStreaming): String = buildString {
        append(base).append("?speech_model=").append(enc(s.modelo)).append("&encoding=pcm_s16le&sample_rate=16000")
        append("&language_codes=").append(enc("""["es"]""")).append("&format_turns=true")
        if (s.vocabulario.isNotEmpty()) append("&keyterms_prompt=").append(enc(Json.encodeToString(JsonArray.serializer(), JsonArray(s.vocabulario.take(100).map { JsonPrimitive(it) }))))
    }
    override fun mensajeFin(enviados: Int) = """{"type":"Terminate"}"""
    // 1008: no autorizado; 3005/3008: error interno o sesión caducada (se reconecta); 3006/3007: parámetro o ritmo de audio.
    override fun errorCierre(codigo: Int): TipoErrorNube? = when (codigo) {
        1008 -> TipoErrorNube.CLAVE
        3005, 3008 -> null
        3006, 3007 -> TipoErrorNube.PETICION
        else -> super.errorCierre(codigo)
    }
    override fun parsear(texto: String): List<EventoVivo> {
        val o = objeto(texto) ?: return emptyList()
        return when (o.cad("type")) {
            "Turn" -> {
                val t = o.cad("transcript").orEmpty()
                val id = "aai:" + ((o["turn_order"] as? JsonPrimitive)?.intOrNull ?: 0)
                if (o.bool("end_of_turn")) {
                    // Las palabras vienen en milisegundos.
                    val palabras = o.arr("words").orEmpty().mapNotNull { e ->
                        val w = e as? JsonObject ?: return@mapNotNull null
                        val tx = w.cad("text")?.trim().orEmpty().ifEmpty { return@mapNotNull null }
                        PalabraAsr(tx, w.num("start")?.toLong() ?: 0, w.num("end")?.toLong() ?: 0, (w.num("confidence") ?: 1.0).toFloat())
                    }
                    // Sin formato llega primero; la versión con formato (mismo turn_order) la sustituye.
                    listOf(EventoVivo.Final(t, palabras.firstOrNull()?.inicioMs, palabras.lastOrNull()?.finMs, palabras, id))
                } else listOf(EventoVivo.Parcial(t, id))
            }
            "Termination" -> listOf(EventoVivo.Fin)
            "Error" -> listOf(errorDe(TipoErrorNube.PETICION, o.cad("error")))
            else -> emptyList()
        }
    }
}

/** Speechmatics RT v2: `StartRecognition`; audio binario; `AddPartialTranscript`/`AddTranscript`; `EndOfStream`. */
class Speechmatics : ProtocoloVivo {
    override fun url(base: String, s: SesionStreaming) = base
    override fun mensajeInicial(s: SesionStreaming): String = buildJsonObject {
        put("message", "StartRecognition")
        putJsonObject("audio_format") { put("type", "raw"); put("encoding", "pcm_s16le"); put("sample_rate", 16000) }
        putJsonObject("transcription_config") {
            put("language", "es")
            put("operating_point", s.modelo)
            put("enable_partials", true)
            put("max_delay", if (s.latencia == LatenciaVivo.BAJA) 1.0 else if (s.latencia == LatenciaVivo.NORMAL) 2.0 else 4.0)
            if (s.vocabulario.isNotEmpty()) putJsonArray("additional_vocab") { s.vocabulario.take(100).forEach { add(buildJsonObject { put("content", it) }) } }
        }
    }.toString()
    override fun mensajeFin(enviados: Int) = """{"message":"EndOfStream","last_seq_no":$enviados}"""
    // El servidor no acepta audio hasta «RecognitionStarted».
    override val esperaListo = true
    // 4001 no autorizado, 4003 no permitido, 4004 modelo no válido, 4005 cupo, 4006 tiempo máximo; 4013 y 1011 se reintentan.
    override fun errorCierre(codigo: Int): TipoErrorNube? = when (codigo) {
        4001, 4003 -> TipoErrorNube.CLAVE
        4005, 4006 -> TipoErrorNube.CUPO
        4013 -> null
        else -> super.errorCierre(codigo)
    }
    override fun parsear(texto: String): List<EventoVivo> {
        val o = objeto(texto) ?: return emptyList()
        return when (o.cad("message")) {
            "AddPartialTranscript" -> listOf(EventoVivo.Parcial(o.obj("metadata")?.cad("transcript").orEmpty()))
            "AddTranscript" -> {
                val m = o.obj("metadata")
                val palabras = o.arr("results").orEmpty().mapNotNull { e ->
                    val r = e as? JsonObject ?: return@mapNotNull null
                    if (r.cad("type") != "word") return@mapNotNull null
                    val alt = r.arr("alternatives")?.firstOrNull() as? JsonObject ?: return@mapNotNull null
                    PalabraAsr(alt.cad("content").orEmpty(), seg(r.num("start_time")) ?: 0, seg(r.num("end_time")) ?: 0, (alt.num("confidence") ?: 1.0).toFloat())
                }
                listOf(EventoVivo.Final(m?.cad("transcript").orEmpty(), seg(m?.num("start_time")), seg(m?.num("end_time")), palabras))
            }
            "RecognitionStarted" -> listOf(EventoVivo.Listo)
            "EndOfTranscript" -> listOf(EventoVivo.Fin)
            "Error" -> listOf(errorDe(TipoErrorNube.PETICION, o.cad("reason")))
            else -> emptyList()
        }
    }
}

/** Gladia live v2: POST /v2/live → URL con token; audio binario; `transcript` con `is_final`; `stop_recording`. */
class Gladia : ProtocoloVivo {
    override fun url(base: String, s: SesionStreaming) = base
    override fun inicioHttp(s: SesionStreaming): String = buildJsonObject {
        put("encoding", "wav/pcm"); put("bit_depth", 16); put("sample_rate", 16000); put("channels", 1)
        put("model", s.modelo)
        putJsonObject("language_config") { putJsonArray("languages") { add(JsonPrimitive("es")) }; put("code_switching", false) }
        putJsonObject("messages_config") { put("receive_partial_transcripts", true); put("receive_final_transcripts", true) }
        // Sin vocabulario: el esquema de `custom_vocabulary` en directo no está claro en la documentación (un campo
        // desconocido daría 422 y la sesión no arrancaría).
    }.toString()
    override fun mensajeFin(enviados: Int) = """{"type":"stop_recording"}"""

    /** URL del WebSocket en la respuesta del POST. */
    fun urlSocket(respuesta: String): String? = objeto(respuesta)?.cad("url")

    override fun parsear(texto: String): List<EventoVivo> {
        val o = objeto(texto) ?: return emptyList()
        return when (o.cad("type")) {
            "transcript" -> {
                val d = o.obj("data") ?: return emptyList()
                val u = d.obj("utterance") ?: return emptyList()
                val id = "gl:" + d.cad("id").orEmpty()
                if (d.bool("is_final")) listOf(EventoVivo.Final(u.cad("text").orEmpty(), seg(u.num("start")), seg(u.num("end")), palabrasSeg(u.arr("words"), "word"), id))
                else listOf(EventoVivo.Parcial(u.cad("text").orEmpty(), id))
            }
            "end_session" -> listOf(EventoVivo.Fin)
            else -> o.obj("error")?.let { listOf(errorDe(TipoErrorNube.PETICION, it.cad("message"))) } ?: emptyList()
        }
    }
}

/** Mistral Voxtral Realtime: `session.update`; audio en `input_audio.append` (base64); deltas definitivos; `input_audio.end`. */
class Mistral : ProtocoloVivo {
    override fun url(base: String, s: SesionStreaming) = "$base?model=${enc(s.modelo)}"
    override fun mensajeInicial(s: SesionStreaming): String = buildJsonObject {
        put("type", "session.update")
        putJsonObject("session") {
            putJsonObject("audio_format") { put("encoding", "pcm_s16le"); put("sample_rate", 16000) }
            put("target_streaming_delay_ms", when (s.latencia) { LatenciaVivo.BAJA -> 240; LatenciaVivo.NORMAL -> 480; LatenciaVivo.ESTABLE -> 1200 })
            put("language", "es")
        }
    }.toString()
    override val audioBinario = false
    override fun audioJson(base64: String) = """{"type":"input_audio.append","audio":"$base64"}"""
    override fun mensajeFin(enviados: Int) = """{"type":"input_audio.end"}"""
    override fun parsear(texto: String): List<EventoVivo> {
        val o = objeto(texto) ?: return emptyList()
        return when (o.cad("type")) {
            "transcription.text.delta" -> listOf(EventoVivo.Delta(o.cad("text").orEmpty()))
            "turn.end" -> listOf(EventoVivo.FinTurno)
            "transcription.done" -> listOf(EventoVivo.Fin)
            "error" -> listOf(errorDe(TipoErrorNube.PETICION, o.obj("error")?.cad("message") ?: o.cad("message")))
            else -> emptyList()
        }
    }
}

/**
 * ElevenLabs Scribe Realtime: audio en `input_audio_chunk` (base64) con confirmación automática por VAD;
 * `partial_transcript` y `committed_transcript(_with_timestamps)`. Para cerrar se confirma lo pendiente.
 */
class ElevenLabs : ProtocoloVivo {
    private var confirmados = 0
    private var conTiempos = 0
    @Volatile private var finPedido = false

    override fun url(base: String, s: SesionStreaming) = buildString {
        append(base).append("?model_id=").append(enc(s.modelo)).append("&audio_format=pcm_16000&language_code=es")
        append("&commit_strategy=vad&include_timestamps=true")
        if (s.latencia == LatenciaVivo.BAJA) append("&vad_silence_threshold_secs=0.8")
        s.vocabulario.take(50).forEach { append("&keyterms=").append(enc(it)) }
    }
    override val audioBinario = false
    override fun audioJson(base64: String) = """{"message_type":"input_audio_chunk","audio_base_64":"$base64","commit":false,"sample_rate":16000}"""
    override fun mensajeFin(enviados: Int): String {
        finPedido = true
        return """{"message_type":"input_audio_chunk","audio_base_64":"","commit":true,"sample_rate":16000}"""
    }
    override fun parsear(texto: String): List<EventoVivo> {
        val o = objeto(texto) ?: return emptyList()
        val tipo = o.cad("message_type") ?: return emptyList()
        val fin = if (finPedido) listOf(EventoVivo.Fin) else emptyList()
        return when (tipo) {
            "partial_transcript" -> listOf(EventoVivo.Parcial(o.cad("text").orEmpty()))
            // El k-ésimo «committed» y el k-ésimo «con tiempos» son el mismo texto: comparten id y el segundo sustituye al primero.
            // El fin llega con la versión con tiempos (se pide include_timestamps=true), que es la última de cada confirmación.
            "committed_transcript" -> listOf(EventoVivo.Final(o.cad("text").orEmpty(), id = "el:" + confirmados++))
            "committed_transcript_with_timestamps" -> {
                val palabras = o.arr("words").orEmpty().mapNotNull { e ->
                    val w = e as? JsonObject ?: return@mapNotNull null
                    if (w.cad("type") != "word") return@mapNotNull null
                    val lp = w.num("logprob")
                    PalabraAsr(w.cad("text").orEmpty().trim(), seg(w.num("start")) ?: 0, seg(w.num("end")) ?: 0, lp?.let { kotlin.math.exp(it).toFloat() } ?: 1f)
                }
                listOf(EventoVivo.Final(o.cad("text").orEmpty(), palabras.firstOrNull()?.inicioMs, palabras.lastOrNull()?.finMs, palabras, "el:" + conTiempos++)) + fin
            }
            "session_started", "warning" -> emptyList()
            "auth_error" -> listOf(errorDe(TipoErrorNube.CLAVE, o.cad("error")))
            "quota_exceeded" -> listOf(errorDe(TipoErrorNube.CUPO, o.cad("error")))
            "rate_limited", "commit_throttled", "queue_overflow", "resource_exhausted" -> listOf(errorDe(TipoErrorNube.LIMITE, o.cad("error")))
            "insufficient_audio_activity" -> fin
            else -> if (tipo.endsWith("error") || o.containsKey("error")) listOf(errorDe(TipoErrorNube.PETICION, o.cad("error"))) else emptyList()
        }
    }
}
