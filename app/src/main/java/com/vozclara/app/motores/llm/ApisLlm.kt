package com.vozclara.app.motores.llm

import com.vozclara.app.motores.nube.Credenciales
import com.vozclara.app.motores.nube.ErrorNube
import com.vozclara.app.motores.nube.HttpNube
import com.vozclara.app.motores.nube.Proveedor
import com.vozclara.app.motores.nube.TipoErrorNube
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** Lo que se pide a un modelo de lenguaje: instrucción de sistema, mensaje del usuario y límites. */
data class PeticionLlm(
    val sistema: String,
    val usuario: String,
    val maxTokensSalida: Int = 2048,
    /** null = la del modelo. Claude (API 2026-10-21) no la admite y se omite siempre. */
    val temperatura: Float? = null,
)

/** Respuesta: texto y tokens gastados (0 si el proveedor no los da). */
data class RespuestaLlm(val texto: String, val tokensEntrada: Long = 0, val tokensSalida: Long = 0) {
    val tokens: Long get() = tokensEntrada + tokensSalida
}

/**
 * Clientes HTTP de generación de texto: compatible con OpenAI (Groq, Mistral, OpenRouter, Cloudflare), Gemini,
 * Claude (Messages) y OpenAI (Responses). El cuerpo y el análisis de la respuesta son funciones puras (con tests).
 */
object ApisLlm {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun generar(p: Proveedor, c: Credenciales, modelo: String, pet: PeticionLlm): RespuestaLlm {
        val url = HttpNube.url(p.endpoint, c, modelo)
        val cuerpo = cuerpo(p.api, modelo, pet).toString().toRequestBody(HttpNube.JSON)
        val peticion = try {
            HttpNube.autenticar(Request.Builder().url(url), p.api, c).post(cuerpo).build()
        } catch (e: IllegalArgumentException) {
            // Clave con caracteres no válidos: OkHttp copiaría la cabecera en el mensaje; se descarta.
            throw ErrorNube(TipoErrorNube.CLAVE, detalle = "formato")
        }
        val r = HttpNube.ejecutar(peticion)
        return try { leer(p.api, r) } catch (e: ErrorNube) { throw e } catch (e: Exception) {
            throw ErrorNube(TipoErrorNube.RESPUESTA, detalle = e.javaClass.simpleName)
        }
    }

    /** Cuerpo JSON de la petición según la API. */
    fun cuerpo(api: String, modelo: String, pet: PeticionLlm): JsonObject = when (api) {
        "gemini" -> buildJsonObject {
            put("systemInstruction", buildJsonObject { put("parts", partes(pet.sistema)) })
            put("contents", buildJsonArray { add(buildJsonObject { put("role", "user"); put("parts", partes(pet.usuario)) }) })
            put("generationConfig", buildJsonObject {
                put("maxOutputTokens", pet.maxTokensSalida)
                pet.temperatura?.let { put("temperature", it) }
            })
        }
        "anthropic" -> buildJsonObject {
            put("model", modelo)
            put("max_tokens", pet.maxTokensSalida)
            put("system", pet.sistema)
            put("messages", buildJsonArray { add(mensaje("user", pet.usuario)) })
        }
        "openai_responses" -> buildJsonObject {
            put("model", modelo)
            put("instructions", pet.sistema)
            put("input", pet.usuario)
            put("max_output_tokens", pet.maxTokensSalida)
            put("store", false)
        }
        else -> buildJsonObject {
            put("model", modelo)
            put("messages", buildJsonArray { add(mensaje("system", pet.sistema)); add(mensaje("user", pet.usuario)) })
            // Cloudflare pone 256 si no se indica: siempre explícito.
            put("max_tokens", pet.maxTokensSalida)
            pet.temperatura?.let { put("temperature", it) }
        }
    }

    /** Texto y tokens de la respuesta; si no hay texto, [ErrorNube] RESPUESTA (o PETICION si el modelo se negó). */
    fun leer(api: String, cuerpo: String): RespuestaLlm {
        val o = json.parseToJsonElement(cuerpo).jsonObject
        val (texto, entrada, salida) = when (api) {
            "gemini" -> {
                val partes = o["candidates"]?.jsonArray?.firstOrNull()?.jsonObject?.get("content")?.jsonObject?.get("parts")?.jsonArray
                // Las partes «thought» son el razonamiento interno del modelo: no van al resumen.
                val t = partes?.filter { (it.jsonObject["thought"] as? JsonPrimitive)?.contentOrNull != "true" }
                    ?.mapNotNull { it.jsonObject.texto("text") }?.joinToString("")
                val u = o["usageMetadata"]?.jsonObject
                Triple(t, u.numero("promptTokenCount"), u.numero("candidatesTokenCount"))
            }
            "anthropic" -> {
                val t = o["content"]?.jsonArray?.filter { it.jsonObject.texto("type") == "text" }?.mapNotNull { it.jsonObject.texto("text") }?.joinToString("")
                val u = o["usage"]?.jsonObject
                Triple(t, u.numero("input_tokens"), u.numero("output_tokens"))
            }
            "openai_responses" -> {
                val t = o.texto("output_text") ?: o["output"]?.jsonArray
                    ?.filter { it.jsonObject.texto("type") == "message" }
                    ?.flatMap { it.jsonObject["content"]?.jsonArray.orEmpty() }
                    ?.filter { it.jsonObject.texto("type") == "output_text" }
                    ?.mapNotNull { it.jsonObject.texto("text") }?.joinToString("")
                val u = o["usage"]?.jsonObject
                Triple(t, u.numero("input_tokens"), u.numero("output_tokens"))
            }
            else -> {
                // Compatible con OpenAI; Cloudflare (ruta nativa) responde `result.response`.
                val m = o["choices"]?.jsonArray?.firstOrNull()?.jsonObject?.get("message")?.jsonObject
                val t = m?.texto("content") ?: o["result"]?.jsonObject?.texto("response")
                val u = o["usage"]?.jsonObject
                Triple(t, u.numero("prompt_tokens"), u.numero("completion_tokens"))
            }
        }
        val limpio = texto?.let(::quitarRazonamiento)?.trim()
        if (limpio.isNullOrEmpty()) throw ErrorNube(TipoErrorNube.RESPUESTA, detalle = "sin texto")
        return RespuestaLlm(limpio, entrada, salida)
    }

    /** Algunos modelos abiertos devuelven su razonamiento entre `<think>…</think>` dentro del texto: se quita. */
    fun quitarRazonamiento(t: String): String = quitarCerca(t.replace(Regex("(?s)<think>.*?</think>"), "").replace(Regex("(?s)^.*?</think>"), ""))

    /** Corrección 14: algunos modelos (Ministral) envuelven toda la respuesta en un bloque ```markdown … ```: se quita la cerca. */
    fun quitarCerca(t: String): String {
        val r = t.trimStart()
        if (!r.startsWith("```")) return t
        val sinInicio = r.substringAfter('\n', "")
        return sinInicio.replace(Regex("\\n?```\\s*$"), "")
    }

    private fun partes(texto: String): JsonArray = buildJsonArray { add(buildJsonObject { put("text", texto) }) }
    private fun mensaje(rol: String, texto: String) = buildJsonObject { put("role", rol); put("content", texto) }
    private fun JsonObject.texto(clave: String): String? = (this[clave] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject?.numero(clave: String): Long = (this?.get(clave) as? JsonPrimitive)?.longOrNull ?: 0L
}
