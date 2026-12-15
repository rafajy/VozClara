package com.vozclara.app.motores.nube

import com.vozclara.app.motores.asr.SegmentoAsr
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File

/** Lo que se pide a un proveedor además del audio. */
data class PeticionNube(
    val modelo: String,
    /** Términos del vocabulario personalizado. */
    val terminos: List<String> = emptyList(),
    /** Prompt inicial (estilo + términos) para las APIs tipo Whisper. */
    val prompt: String = "",
    val hablantes: Boolean = false,
    val numHablantes: Int? = null,
)

/**
 * Peticiones de cada API de transcripción (05_MODELOS_IA.md §4.1). Todas en español; los tiempos de los
 * segmentos devueltos son relativos al trozo. Las APIs asíncronas (AssemblyAI, Speechmatics, Gladia) suben el
 * audio, esperan el resultado consultando cada pocos segundos y después borran el trabajo del servidor.
 */
object ApisNube {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun transcribir(p: Proveedor, c: Credenciales, trozo: File, duracionMs: Long, pet: PeticionNube): List<SegmentoAsr> = protegido {
        topeSondeo = maxOf(10 * 60_000L, 3 * duracionMs)
        val cuerpo = when (p.api) {
            "openai" -> openai(p, c, trozo, pet)
            "mistral" -> mistral(p, c, trozo, pet)
            "gemini" -> gemini(p, c, trozo, pet)
            "cloudflare" -> cloudflare(p, c, trozo, pet)
            "elevenlabs" -> elevenlabs(p, c, trozo, pet)
            "deepgram" -> deepgram(p, c, trozo, pet)
            "assemblyai" -> assemblyai(p, c, trozo, pet)
            "speechmatics" -> speechmatics(p, c, trozo, pet)
            "gladia" -> gladia(p, c, trozo, pet)
            else -> throw ErrorNube(TipoErrorNube.PETICION, detalle = "api ${p.api}")
        }
        ParseoNube.parsear(p.api, cuerpo, duracionMs)
    }

    /**
     * Todo fallo sale como [ErrorNube] (así se salta el proveedor en vez de cortar la cadena). Una clave o una URL con
     * caracteres no válidos hace que OkHttp lance IllegalArgumentException con la cabecera dentro: se descarta el mensaje.
     */
    private suspend fun <T> protegido(bloque: suspend () -> T): T = try {
        bloque()
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: ErrorNube) {
        throw e
    } catch (e: IllegalArgumentException) {
        throw ErrorNube(TipoErrorNube.CLAVE, detalle = "formato")
    } catch (e: Exception) {
        throw ErrorNube(TipoErrorNube.PETICION, detalle = e.javaClass.simpleName)
    }

    @Volatile private var topeSondeo = 10 * 60_000L

    /**
     * Consulta un trabajo asíncrono hasta que [listo] devuelva un resultado: cada 3 s, reintentando solo la consulta
     * ante fallos de red (no se vuelve a subir el audio) y con un tope de tiempo.
     */
    private suspend fun sondear(peticion: () -> Request, listo: (String) -> String?): String {
        val inicio = System.currentTimeMillis()
        var fallos = 0
        while (true) {
            delay(ESPERA_SONDEO)
            if (System.currentTimeMillis() - inicio > topeSondeo) throw ErrorNube(TipoErrorNube.SERVIDOR, detalle = "tiempo")
            val r = try {
                HttpNube.ejecutar(peticion()).also { fallos = 0 }
            } catch (e: ErrorNube) {
                if ((e.tipo == TipoErrorNube.RED || e.tipo == TipoErrorNube.SERVIDOR || e.tipo == TipoErrorNube.LIMITE) && fallos < 5) { fallos++; continue }
                throw e
            }
            listo(r)?.let { return it }
        }
    }

    /** «Probar conexión»: una petición barata que solo comprueba la clave (y la cuenta de Cloudflare). */
    suspend fun probar(p: Proveedor, c: Credenciales) = protegido {
        if (p.necesitaCuenta && c.cuenta.isNullOrBlank()) throw ErrorNube(TipoErrorNube.CLAVE, detalle = "cuenta")
        HttpNube.ejecutar(peticion(p, c, HttpNube.url(p.prueba, c)).get().build())
    }

    private fun peticion(p: Proveedor, c: Credenciales, url: String): Request.Builder =
        HttpNube.autenticar(Request.Builder().url(url), p.api, c)

    private fun archivo(trozo: File, formato: String) = trozo.asRequestBody(HttpNube.mime(formato))

    // ── Síncronas ──

    /** OpenAI y Groq. Las marcas de tiempo (verbose_json) solo existen en los modelos Whisper; con hablantes, `diarized_json`. */
    private suspend fun openai(p: Proveedor, c: Credenciales, trozo: File, pet: PeticionNube): String {
        val m = pet.modelo
        val whisper = p.id == "groq" || m.startsWith("whisper")
        val b = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("file", trozo.name, archivo(trozo, p.formatoTrozo))
            .addFormDataPart("model", m)
            .addFormDataPart("temperature", "0")
        if (m.contains("diarize")) {
            // Con hablantes (gpt-4o-transcribe-diarize): sin prompt ni marcas por palabra; trozos > 30 s piden chunking_strategy.
            b.addFormDataPart("language", "es")
            b.addFormDataPart("response_format", "diarized_json")
            b.addFormDataPart("chunking_strategy", "auto")
            return HttpNube.ejecutar(peticion(p, c, p.endpoint).post(b.build()).build())
        }
        if (m == "gpt-transcribe") {
            b.addFormDataPart("languages[]", "es")
            pet.terminos.take(100).forEach { b.addFormDataPart("keywords[]", it) }
        } else {
            b.addFormDataPart("language", "es")
            if (pet.prompt.isNotBlank()) b.addFormDataPart("prompt", pet.prompt.take(800))
        }
        if (whisper) {
            b.addFormDataPart("response_format", "verbose_json")
            b.addFormDataPart("timestamp_granularities[]", "segment")
            b.addFormDataPart("timestamp_granularities[]", "word")
        } else {
            b.addFormDataPart("response_format", "json")
        }
        return HttpNube.ejecutar(peticion(p, c, p.endpoint).post(b.build()).build())
    }

    /** Mistral Voxtral. Con marcas de tiempo no se envía el idioma (la API no admite ambos a la vez). */
    private suspend fun mistral(p: Proveedor, c: Credenciales, trozo: File, pet: PeticionNube): String {
        val b = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("file", trozo.name, archivo(trozo, p.formatoTrozo))
            .addFormDataPart("model", pet.modelo)
            .addFormDataPart("timestamp_granularities", "segment")
        if (pet.hablantes) b.addFormDataPart("diarize", "true")
        pet.terminos.take(100).forEach { b.addFormDataPart("context_bias", it) }
        return HttpNube.ejecutar(peticion(p, c, p.endpoint).post(b.build()).build())
    }

    /** Gemini: modelo de transcripción (`gemini-transcribe-*`) con su configuración; otro modelo recibe una instrucción. */
    private suspend fun gemini(p: Proveedor, c: Credenciales, trozo: File, pet: PeticionNube): String {
        val mime = HttpNube.mime(p.formatoTrozo).toString()
        val transcriptor = pet.modelo.contains("transcribe")
        val config = if (transcriptor) {
            buildJsonObject {
                putJsonObject("audioTranscriptionConfig") {
                    putJsonArray("languageCodes") { add("es-ES") }
                    if (pet.terminos.isNotEmpty()) putJsonArray("customVocabulary") { pet.terminos.take(1000).forEach { add(it) } }
                    put("wordTimestamp", true)
                    if (pet.hablantes) put("diarization", true)
                }
            }
        } else {
            buildJsonObject { put("temperature", 0) }
        }
        val instruccion = if (transcriptor) "" else {
            val terminos = if (pet.terminos.isEmpty()) "" else " Términos que pueden aparecer: ${pet.terminos.joinToString(", ")}."
            JsonPrimitive("Transcribe literalmente este audio en español, con puntuación y mayúsculas correctas. " +
                "Devuelve solo el texto, sin comentarios.$terminos").toString().let { """{"text":$it},""" }
        }
        val prefijo = """{"contents":[{"role":"user","parts":[$instruccion{"inlineData":{"mimeType":"$mime","data":""""
        val sufijo = """"}}]}],"generationConfig":$config}"""
        val url = HttpNube.url(p.endpoint, c, pet.modelo)
        return HttpNube.ejecutar(peticion(p, c, url).post(HttpNube.JsonConArchivo(prefijo, trozo, sufijo)).build())
    }

    /** Cloudflare: whisper‑large‑v3‑turbo recibe JSON con el audio en base64; el whisper clásico, el archivo tal cual. */
    private suspend fun cloudflare(p: Proveedor, c: Credenciales, trozo: File, pet: PeticionNube): String {
        if (c.cuenta.isNullOrBlank()) throw ErrorNube(TipoErrorNube.CLAVE, detalle = "cuenta")
        val url = HttpNube.url(p.endpoint, c, pet.modelo)
        val cuerpo = if (pet.modelo.endsWith("/whisper")) {
            trozo.asRequestBody(HttpNube.mime(p.formatoTrozo))
        } else {
            val extra = buildJsonObject {
                put("language", "es")
                put("vad_filter", true)
                if (pet.prompt.isNotBlank()) put("initial_prompt", pet.prompt.take(800))
            }.toString().removePrefix("{")
            HttpNube.JsonConArchivo("""{"audio":"""", trozo, """",$extra""")
        }
        return HttpNube.ejecutar(peticion(p, c, url).post(cuerpo).build())
    }

    private suspend fun elevenlabs(p: Proveedor, c: Credenciales, trozo: File, pet: PeticionNube): String {
        val b = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("file", trozo.name, archivo(trozo, p.formatoTrozo))
            .addFormDataPart("model_id", pet.modelo)
            .addFormDataPart("language_code", "es")
            .addFormDataPart("timestamps_granularity", "word")
            .addFormDataPart("tag_audio_events", "false")
            .addFormDataPart("diarize", pet.hablantes.toString())
        pet.numHablantes?.let { b.addFormDataPart("num_speakers", it.toString()) }
        // Cada término: como mucho 50 caracteres y 5 palabras, sin < > { } [ ] \.
        pet.terminos.map { it.replace(Regex("[<>{}\\[\\]\\\\]"), "").take(50) }
            .filter { it.isNotBlank() && it.split(' ').size <= 5 }.take(1000)
            .forEach { b.addFormDataPart("keyterms", it) }
        return HttpNube.ejecutar(peticion(p, c, p.endpoint).post(b.build()).build())
    }

    private suspend fun deepgram(p: Proveedor, c: Credenciales, trozo: File, pet: PeticionNube): String {
        val url = p.endpoint.toHttpUrl().newBuilder()
            .addQueryParameter("model", pet.modelo)
            .addQueryParameter("language", "es")
            .addQueryParameter("smart_format", "true")
            .addQueryParameter("punctuate", "true")
            .addQueryParameter("utterances", "true")
            .apply {
                if (pet.hablantes) addQueryParameter("diarize_model", "latest")
                // keyterm solo existe en Nova‑3.
                if (pet.modelo.startsWith("nova-3")) pet.terminos.take(100).forEach { addQueryParameter("keyterm", it) }
            }.build()
        return HttpNube.ejecutar(peticion(p, c, url.toString()).post(archivo(trozo, p.formatoTrozo)).build())
    }

    // ── Asíncronas ──

    private suspend fun assemblyai(p: Proveedor, c: Credenciales, trozo: File, pet: PeticionNube): String {
        val base = p.endpoint.trimEnd('/')
        val subida = HttpNube.ejecutar(peticion(p, c, "$base/upload").post(trozo.asRequestBody(OCTETOS)).build())
        val audioUrl = campo(subida, "upload_url")
        val cuerpo = buildJsonObject {
            put("audio_url", audioUrl)
            putJsonArray("speech_models") { add(pet.modelo) }
            put("language_code", "es")
            put("punctuate", true)
            put("format_text", true)
            if (pet.hablantes) {
                put("speaker_labels", true)
                pet.numHablantes?.let { put("speakers_expected", it) }
            }
            if (pet.terminos.isNotEmpty()) putJsonArray("keyterms_prompt") {
                pet.terminos.filter { it.split(' ').size <= 6 }.take(200).forEach { add(it) }
            }
        }.toString()
        val creado = HttpNube.ejecutar(peticion(p, c, "$base/transcript").post(cuerpo.toRequestBody(HttpNube.JSON)).build())
        val id = campo(creado, "id")
        try {
            return sondear({ peticion(p, c, "$base/transcript/$id").get().build() }) { r ->
                when (campo(r, "status")) {
                    "completed" -> r
                    "error" -> throw ErrorNube(TipoErrorNube.PETICION, detalle = campoOpcional(r, "error").orEmpty())
                    else -> null
                }
            }
        } finally {
            borrarSinEsperar(peticion(p, c, "$base/transcript/$id").delete().build())
        }
    }

    private suspend fun speechmatics(p: Proveedor, c: Credenciales, trozo: File, pet: PeticionNube): String {
        val base = p.endpoint.trimEnd('/')
        val config = buildJsonObject {
            put("type", "transcription")
            putJsonObject("transcription_config") {
                put("language", "es")
                put("operating_point", pet.modelo)
                put("diarization", if (pet.hablantes) "speaker" else "none")
                if (pet.terminos.isNotEmpty()) putJsonArray("additional_vocab") {
                    pet.terminos.take(1000).forEach { t -> add(buildJsonObject { put("content", t) }) }
                }
            }
        }.toString()
        val b = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("data_file", trozo.name, archivo(trozo, p.formatoTrozo))
            .addFormDataPart("config", config)
        val creado = HttpNube.ejecutar(peticion(p, c, "$base/jobs").post(b.build()).build())
        val id = campo(creado, "id")
        try {
            sondear({ peticion(p, c, "$base/jobs/$id").get().build() }) { r ->
                val estado = runCatching { json.parseToJsonElement(r).jsonObject["job"]?.jsonObject?.get("status")?.jsonPrimitive?.content }.getOrNull()
                when (estado) {
                    "done" -> r
                    "rejected", "deleted", "expired" -> throw ErrorNube(TipoErrorNube.PETICION, detalle = estado)
                    else -> null
                }
            }
            return HttpNube.ejecutar(peticion(p, c, "$base/jobs/$id/transcript?format=json-v2").get().build())
        } finally {
            borrarSinEsperar(peticion(p, c, "$base/jobs/$id").delete().build())
        }
    }

    private suspend fun gladia(p: Proveedor, c: Credenciales, trozo: File, pet: PeticionNube): String {
        val base = p.endpoint.trimEnd('/')
        val subida = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("audio", trozo.name, archivo(trozo, p.formatoTrozo)).build()
        val audioUrl = campo(HttpNube.ejecutar(peticion(p, c, "$base/upload").post(subida).build()), "audio_url")
        val cuerpo = buildJsonObject {
            put("audio_url", audioUrl)
            put("model", pet.modelo)
            putJsonObject("language_config") {
                putJsonArray("languages") { add("es") }
                put("code_switching", false)
            }
            put("diarization", pet.hablantes)
            if (pet.hablantes && pet.numHablantes != null) putJsonObject("diarization_config") { put("number_of_speakers", pet.numHablantes) }
            if (pet.terminos.isNotEmpty()) {
                put("custom_vocabulary", true)
                putJsonObject("custom_vocabulary_config") { putJsonArray("vocabulary") { pet.terminos.take(1000).forEach { add(it) } } }
            }
        }.toString()
        val id = campo(HttpNube.ejecutar(peticion(p, c, "$base/pre-recorded").post(cuerpo.toRequestBody(HttpNube.JSON)).build()), "id")
        try {
            return sondear({ peticion(p, c, "$base/pre-recorded/$id").get().build() }) { r ->
                when (campo(r, "status")) {
                    "done" -> r
                    "error" -> throw ErrorNube(TipoErrorNube.PETICION, detalle = campoOpcional(r, "error_code").orEmpty())
                    else -> null
                }
            }
        } finally {
            borrarSinEsperar(peticion(p, c, "$base/pre-recorded/$id").delete().build())
        }
    }

    private const val ESPERA_SONDEO = 3_000L
    private val OCTETOS = "application/octet-stream".toMediaType()

    private fun campoOpcional(cuerpo: String, nombre: String): String? =
        runCatching { (json.parseToJsonElement(cuerpo).jsonObject[nombre] as? JsonPrimitive)?.content }.getOrNull()

    private fun campo(cuerpo: String, nombre: String): String =
        campoOpcional(cuerpo, nombre)?.takeIf { it.isNotBlank() } ?: throw ErrorNube(TipoErrorNube.RESPUESTA, detalle = nombre)

    /** Borra el trabajo en el servidor (privacidad); si falla, el proveedor lo borrará con su caducidad. */
    private fun borrarSinEsperar(r: Request) {
        HttpNube.cliente.newCall(r).enqueue(object : okhttp3.Callback {
            override fun onFailure(call: okhttp3.Call, e: java.io.IOException) = Unit
            override fun onResponse(call: okhttp3.Call, response: okhttp3.Response) = response.close()
        })
    }
}
