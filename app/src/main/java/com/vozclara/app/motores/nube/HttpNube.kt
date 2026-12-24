package com.vozclara.app.motores.nube

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.Response
import okio.BufferedSink
import java.io.File
import java.io.IOException
import java.util.Base64
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Tipo de fallo de un proveedor: decide si se reintenta, se espera o se pasa al siguiente. */
enum class TipoErrorNube {
    /** 401/403: clave no válida o sin permiso. */
    CLAVE,
    /** 429 por minuto u hora: esperar y reintentar. */
    LIMITE,
    /** Cupo del día o del mes agotado: pasar al siguiente proveedor. */
    CUPO,
    /** Crédito agotado (402 o mensaje de saldo). */
    CREDITO,
    /** 413: el trozo es demasiado grande. */
    GRANDE,
    /** 400/404/422: el proveedor no acepta la petición (modelo o parámetro cambiado). */
    PETICION,
    /** 5xx: reintentar. */
    SERVIDOR,
    /** Sin conexión o tiempo agotado: reintentar. */
    RED,
    /** La respuesta no tiene el formato esperado. */
    RESPUESTA,
    /** Está activado el modo solo local. */
    SOLO_LOCAL,
}

/** Error de nube. [detalle] es el mensaje (recortado) del proveedor; nunca contiene la clave. */
class ErrorNube(val tipo: TipoErrorNube, val codigo: Int = 0, val esperaS: Long? = null, val detalle: String = "") :
    Exception("$tipo $codigo ${detalle.take(200)}") {
    /** Proveedor que falló (para el mensaje al usuario). */
    var proveedor: Proveedor? = null
}

/** Credenciales de un proveedor (la cuenta solo la usa Cloudflare). */
data class Credenciales(val clave: String, val cuenta: String? = null)

/** Cliente HTTP compartido y utilidades de las APIs de nube. */
object HttpNube {
    val cliente: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(5, TimeUnit.MINUTES)
            .readTimeout(10, TimeUnit.MINUTES)
            .retryOnConnectionFailure(true)
            .build()
    }

    val JSON: MediaType = "application/json; charset=utf-8".toMediaType()

    /** Versión de la API de Claude (docs: API versions, 2026-10-21; ya no admite `temperature`). */
    const val VERSION_ANTHROPIC = "2026-10-21"

    fun mime(formato: String): MediaType = (if (formato == "wav") "audio/wav" else "audio/flac").toMediaType()

    /** Añade la cabecera de autenticación propia de cada API. */
    fun autenticar(b: Request.Builder, api: String, c: Credenciales): Request.Builder = when (api) {
        "gemini" -> b.header("x-goog-api-key", c.clave)
        "elevenlabs" -> b.header("xi-api-key", c.clave)
        "deepgram" -> b.header("Authorization", "Token ${c.clave}")
        "assemblyai" -> b.header("Authorization", c.clave)
        "gladia" -> b.header("x-gladia-key", c.clave)
        "anthropic" -> b.header("Authorization", "Bearer ${c.clave}").header("anthropic-version", VERSION_ANTHROPIC)
        else -> b.header("Authorization", "Bearer ${c.clave}")
    }

    /** Sustituye `{CUENTA}` y `{MODELO}` en una URL del catálogo. */
    fun url(plantilla: String, c: Credenciales, modelo: String = ""): String =
        plantilla.replace("{CUENTA}", c.cuenta.orEmpty().trim()).replace("{MODELO}", modelo)

    /** Ejecuta la petición (cancelable con la corrutina) y devuelve el cuerpo; si no es 2xx lanza [ErrorNube]. */
    suspend fun ejecutar(peticion: Request, http: OkHttpClient = cliente): String = withContext(Dispatchers.IO) {
        val r = try { esperar(http.newCall(peticion)) } catch (e: IOException) { throw ErrorNube(TipoErrorNube.RED, detalle = e.javaClass.simpleName) }
        r.use {
            // Se lee fuera del hilo principal (NetworkOnMainThreadException) y nada que no sea ErrorNube sale de aquí.
            val cuerpo = try { it.body.string() } catch (e: IOException) {
                throw ErrorNube(TipoErrorNube.RED, detalle = e.javaClass.simpleName)
            } catch (e: RuntimeException) {
                throw ErrorNube(TipoErrorNube.RED, detalle = e.javaClass.simpleName)
            }
            if (it.isSuccessful) cuerpo else throw clasificar(it.code, cuerpo, it.header("retry-after"))
        }
    }

    /** Una clave solo puede tener caracteres ASCII visibles (OkHttp copia la cabecera entera en sus errores). */
    fun claveValida(clave: String): Boolean = clave.isNotEmpty() && clave.all { it.code in 0x21..0x7E }

    private suspend fun esperar(llamada: Call): Response = suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { llamada.cancel() }
        llamada.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) { if (cont.isActive) cont.resumeWithException(e) }
            override fun onResponse(call: Call, response: Response) {
                cont.resume(response) { _, r, _ -> r.close() }
            }
        })
    }

    /** Cupo del día o del mes (no se renueva en minutos). */
    private val CUPO = Regex("per ?day|daily|per ?month|monthly|\\bRPD\\b|\\bASD\\b|limit reached for the day|neurons", RegexOption.IGNORE_CASE)
    /** Espera indicada en el cuerpo: Gemini `"retryDelay": "31s"`, Groq «try again in 7m12.5s». */
    private val ESPERA_GEMINI = Regex("\"retryDelay\"\\s*:\\s*\"([0-9.]+)s\"")
    private val ESPERA_GROQ = Regex("try again in (?:([0-9]+)h)?(?:([0-9]+)m)?(?:([0-9.]+)s)?", RegexOption.IGNORE_CASE)

    fun esperaEnCuerpo(cuerpo: String): Long? {
        ESPERA_GEMINI.find(cuerpo)?.let { return it.groupValues[1].toDoubleOrNull()?.let { s -> kotlin.math.ceil(s).toLong() } }
        val m = ESPERA_GROQ.find(cuerpo) ?: return null
        val (h, min, seg) = m.destructured
        if (h.isEmpty() && min.isEmpty() && seg.isEmpty()) return null
        return (h.toLongOrNull() ?: 0) * 3600 + (min.toLongOrNull() ?: 0) * 60 + kotlin.math.ceil(seg.toDoubleOrNull() ?: 0.0).toLong()
    }
    private val CREDITO = Regex("credit|balance|insufficient|payment|billing|exceeded your current", RegexOption.IGNORE_CASE)

    /** Clasifica una respuesta de error (lógica pura, con tests). */
    fun clasificar(codigo: Int, cuerpo: String, retryAfter: String?): ErrorNube {
        val detalle = mensajeProveedor(cuerpo)
        val espera = retryAfter?.trim()?.toDoubleOrNull()?.let { kotlin.math.ceil(it).toLong() } ?: esperaEnCuerpo(cuerpo)
        return when {
            codigo == 402 -> ErrorNube(TipoErrorNube.CREDITO, codigo, detalle = detalle)
            // Diario o mensual: el proveedor queda agotado hasta mañana.
            codigo == 429 && CUPO.containsMatchIn(cuerpo) -> ErrorNube(TipoErrorNube.CUPO, codigo, espera, detalle)
            codigo == 429 && CREDITO.containsMatchIn(cuerpo) && !Regex("quota", RegexOption.IGNORE_CASE).containsMatchIn(cuerpo) ->
                ErrorNube(TipoErrorNube.CREDITO, codigo, detalle = detalle)
            // Por minuto u hora (aunque diga «quota»): esperar lo indicado; si es mucho, se pausa solo ese tiempo.
            codigo == 429 -> ErrorNube(TipoErrorNube.LIMITE, codigo, espera, detalle)
            (codigo == 401 || codigo == 403) && CREDITO.containsMatchIn(cuerpo) -> ErrorNube(TipoErrorNube.CREDITO, codigo, detalle = detalle)
            codigo == 401 || codigo == 403 -> ErrorNube(TipoErrorNube.CLAVE, codigo, detalle = detalle)
            codigo == 413 -> ErrorNube(TipoErrorNube.GRANDE, codigo, detalle = detalle)
            codigo >= 500 -> ErrorNube(TipoErrorNube.SERVIDOR, codigo, detalle = detalle)
            else -> ErrorNube(TipoErrorNube.PETICION, codigo, detalle = detalle)
        }
    }

    /** Mensaje legible del cuerpo de error (campo `message`/`error`/`detail` si es JSON), recortado. */
    fun mensajeProveedor(cuerpo: String): String {
        val m = Regex("\"(message|detail|error|err_msg)\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").find(cuerpo)
        return ocultarClaves((m?.groupValues?.get(2) ?: cuerpo).replace("\\\"", "\"").replace(Regex("\\s+"), " ").trim()).take(200)
    }

    /**
     * Auditoría c31: algunos servicios repiten parte de la clave en el mensaje de error («Incorrect API key provided:
     * sk-…»). Ese texto llega a la pantalla y al registro de errores: se ocultan las palabras con un prefijo de clave
     * conocido y los tramos de ≥ 16 letras y cifras sin guiones ni puntos. Los nombres de modelo («whisper-large-v3-turbo»,
     * «gemini-2.5-flash-preview-05-20») se quedan: se parten en tramos cortos y el usuario necesita verlos.
     */
    fun ocultarClaves(texto: String): String =
        Regex("[A-Za-z0-9_\\-*.]{16,}").replace(texto) { r ->
            val v = r.value
            val conPrefijo = PREFIJOS_CLAVE.any { v.startsWith(it) }
            val tramoLargo = v.split('-', '.').any { t -> t.length >= 16 && t.any(Char::isDigit) && t.any(Char::isLetter) }
            if (conPrefijo || tramoLargo) "[…]" else v
        }

    private val PREFIJOS_CLAVE = listOf("sk-", "sk_", "gsk_", "AIza", "xai-", "pk_", "key_", "Bearer")

    /** Cuerpo JSON `prefijo + base64(archivo) + sufijo` escrito por partes (sin cargar el audio en memoria). */
    class JsonConArchivo(private val prefijo: String, private val archivo: File, private val sufijo: String) : RequestBody() {
        override fun contentType(): MediaType = JSON
        override fun contentLength(): Long = -1
        override fun writeTo(sink: BufferedSink) {
            sink.writeUtf8(prefijo)
            val salida = Base64.getEncoder().wrap(object : java.io.OutputStream() {
                override fun write(b: Int) { sink.writeByte(b) }
                override fun write(b: ByteArray, off: Int, len: Int) { sink.write(b, off, len) }
            })
            archivo.inputStream().use { it.copyTo(salida, 64 * 1024) }
            salida.close()
            sink.writeUtf8(sufijo)
        }
    }
}
