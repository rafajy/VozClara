package com.vozclara.app.motores.nube.vivo

import android.util.Base64
import android.util.Log
import com.vozclara.app.motores.asr.SegmentoAsr
import com.vozclara.app.motores.asr.vivo.AcumuladorVivo
import com.vozclara.app.motores.asr.vivo.ConfigVivo
import com.vozclara.app.motores.asr.vivo.EventoVivo
import com.vozclara.app.motores.asr.vivo.MotorTranscripcionVivo
import com.vozclara.app.motores.asr.vivo.OyenteVivo
import com.vozclara.app.motores.nube.Credenciales
import com.vozclara.app.motores.nube.ErrorNube
import com.vozclara.app.motores.nube.HttpNube
import com.vozclara.app.motores.nube.Proveedor
import com.vozclara.app.motores.nube.TipoErrorNube
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Transcripción en vivo en la nube por WebSocket ([ProtocoloVivo] de cada proveedor). Envía PCM s16le a 16 kHz en
 * bloques de 100 ms. Si la conexión se corta por la red o el servidor, reconecta (hasta [MAX_RECONEXIONES] veces)
 * y sigue con los tiempos desplazados. La clave nunca se registra.
 */
class MotorVivoNube(
    private val proveedor: Proveedor,
    private val credenciales: Credenciales,
    private val config: ConfigVivo,
) : MotorTranscripcionVivo {
    private val sesion = SesionStreaming(
        config.modelo, config.latencia,
        config.vocabulario.split(',', ';', '\n').map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
    )
    private val acumulador = AcumuladorVivo()
    private var oyente: OyenteVivo? = null
    @Volatile private var conexion: Conexion? = null
    private val bloque = ByteArray(BYTES_BLOQUE)
    private var lleno = 0
    @Volatile private var muestras = 0L
    @Volatile private var ultimoEnvioMs = 0L
    @Volatile private var terminando = false
    @Volatile private var fallido = false
    private var reconexiones = 0
    private var vigilante: Thread? = null

    override val audioEnviadoMs: Long get() = muestras * 1000 / 16_000

    /** Una conexión WebSocket con su protocolo (algunos protocolos guardan estado). */
    private inner class Conexion(val protocolo: ProtocoloVivo) : WebSocketListener() {
        lateinit var ws: WebSocket
        val abierta = CountDownLatch(1)
        val lista = CountDownLatch(1)
        val fin = CountDownLatch(1)
        @Volatile var error: ErrorNube? = null
        @Volatile var cerrada = false
        var tramas = 0

        override fun onOpen(webSocket: WebSocket, response: Response) { abierta.countDown() }

        override fun onMessage(webSocket: WebSocket, text: String) {
            // Mensajes tardíos de una conexión ya sustituida (reconexión): se ignoran.
            if (conexion != null && conexion !== this) return
            for (e in protocolo.parsear(text)) when (e) {
                EventoVivo.Fin -> fin.countDown()
                EventoVivo.Listo -> lista.countDown()
                is EventoVivo.Error -> {
                    // Auditoría c31: sin el texto del servidor (algún servicio repite en él parte de la clave).
                    Log.w(TAG, "${proveedor.id}: ${e.clave}")
                    if (!terminando) { fallido = true; oyente?.error(e.clave, e.detalle) }
                }
                else -> if (acumulador.aplicar(e, audioEnviadoMs)) oyente?.texto(acumulador.texto())
            }
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {}

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(1000, null)
            val tipo = protocolo.errorCierre(code)
            Log.w(TAG, "${proveedor.id}: cierre $code")
            if (!terminando && tipo != null && (conexion == null || conexion === this)) {
                fallido = true
                oyente?.error(tipo.name, reason)
            }
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { cerrada = true; fin.countDown(); abierta.countDown() }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            val e = if (response != null) {
                val cuerpo = runCatching { response.body.string() }.getOrDefault("")
                HttpNube.clasificar(response.code, cuerpo, response.header("Retry-After"))
            } else ErrorNube(TipoErrorNube.RED, detalle = t.javaClass.simpleName)
            error = e; cerrada = true
            abierta.countDown(); fin.countDown()
            if (!terminando && e.tipo !in REINTENTABLES) { fallido = true; oyente?.error(e.tipo.name, e.detalle) }
        }
    }

    override fun iniciar(oyente: OyenteVivo) {
        this.oyente = oyente
        conexion = conectar()
        vigilante = Thread({ mantenerViva() }, "VozClara-vivo-nube").apply { isDaemon = true; start() }
    }

    /** Conecta (bloqueante, máx. 15 s). Lanza [ErrorNube] si no puede. */
    private fun conectar(): Conexion {
        val protocolo = ProtocoloVivo.para(proveedor.api) ?: throw ErrorNube(TipoErrorNube.PETICION, detalle = "sin protocolo")
        val base = proveedor.vivoUrl
        var url = protocolo.url(base, sesion)
        var autenticar = true
        protocolo.inicioHttp(sesion)?.let { cuerpo ->
            // Gladia: el POST (con la clave) devuelve una URL de WebSocket con su propio token.
            val pet = HttpNube.autenticar(Request.Builder().url(base), proveedor.api, credenciales)
                .post(cuerpo.toRequestBody("application/json".toMediaType())).build()
            HttpNube.cliente.newCall(pet).execute().use { r ->
                val texto = r.body.string()
                if (!r.isSuccessful) throw HttpNube.clasificar(r.code, texto, r.header("Retry-After"))
                url = (protocolo as? Gladia)?.urlSocket(texto) ?: throw ErrorNube(TipoErrorNube.RESPUESTA)
            }
            autenticar = false
        }
        val b = Request.Builder().url(url)
        val peticion = (if (autenticar) HttpNube.autenticar(b, proveedor.api, credenciales) else b).build()
        val c = Conexion(protocolo)
        c.ws = clienteWs.newWebSocket(peticion, c)
        if (!c.abierta.await(15, TimeUnit.SECONDS)) { c.ws.cancel(); throw ErrorNube(TipoErrorNube.RED, detalle = "tiempo de conexión") }
        c.error?.let { throw it }
        if (c.cerrada) throw ErrorNube(TipoErrorNube.RED, detalle = "cerrada al abrir")
        protocolo.mensajeInicial(sesion)?.let { c.ws.send(it) }
        if (protocolo.esperaListo && !c.lista.await(10, TimeUnit.SECONDS)) {
            c.ws.cancel(); throw c.error ?: ErrorNube(TipoErrorNube.RESPUESTA, detalle = "sin confirmación de sesión")
        }
        acumulador.desplazamientoMs = audioEnviadoMs
        return c
    }

    override fun enviar(pcm: FloatArray, n: Int) {
        if (terminando || fallido) return
        for (i in 0 until n) {
            val v = (pcm[i].coerceIn(-1f, 1f) * 32767f).toInt()
            bloque[lleno++] = (v and 0xFF).toByte()
            bloque[lleno++] = ((v shr 8) and 0xFF).toByte()
            muestras++
            if (lleno == bloque.size) { mandar(bloque.copyOf()); lleno = 0 }
        }
    }

    private fun mandar(datos: ByteArray) {
        var c = conexion
        if (c == null || c.cerrada) {
            // Corte de red o del servidor: se reconecta y se sigue (lo dicho mientras tanto se pierde).
            if (reconexiones >= MAX_RECONEXIONES) { if (!fallido) { fallido = true; oyente?.error((c?.error?.tipo ?: TipoErrorNube.RED).name) }; return }
            reconexiones++
            acumulador.consolidar(audioEnviadoMs)
            // Sin conexión «actual» mientras se conecta: así se aceptan los mensajes de la nueva y no los de la vieja.
            conexion = null
            c = try { conectar() } catch (e: Exception) {
                Log.w(TAG, "${proveedor.id}: no se pudo reconectar (${(e as? ErrorNube)?.tipo})"); null
            }
            conexion = c
            if (c == null) return
        }
        val ok = if (c.protocolo.audioBinario) c.ws.send(datos.toByteString())
        else c.ws.send(c.protocolo.audioJson(Base64.encodeToString(datos, Base64.NO_WRAP)))
        if (ok) { c.tramas++; ultimoEnvioMs = System.currentTimeMillis() }
    }

    /** En pausa no llega audio: algunos servicios cierran a los ~10 s sin datos (Deepgram) si no se les avisa. */
    private fun mantenerViva() {
        while (!terminando) {
            try { Thread.sleep(1_000) } catch (_: InterruptedException) { return }
            val c = conexion ?: continue
            if (System.currentTimeMillis() - ultimoEnvioMs > 5_000) c.protocolo.mantener()?.let { if (!c.cerrada) c.ws.send(it); ultimoEnvioMs = System.currentTimeMillis() }
        }
    }

    override fun terminar(maxEsperaMs: Long): List<SegmentoAsr> {
        terminando = true
        vigilante?.interrupt()
        val c = conexion
        if (c != null && !c.cerrada && !fallido) {
            if (lleno > 0) { mandar(bloque.copyOf(lleno)); lleno = 0 }
            val m = c.protocolo.mensajeFin(c.tramas)
            if (m != null) { c.ws.send(m); c.fin.await(maxEsperaMs, TimeUnit.MILLISECONDS) }
            c.ws.close(1000, null)
        } else c?.ws?.cancel()
        acumulador.consolidar(audioEnviadoMs)
        return acumulador.segmentos()
    }

    override fun cancelar() {
        terminando = true
        vigilante?.interrupt()
        conexion?.ws?.cancel()
    }

    companion object {
        private const val TAG = "VozClaraVivoNube"
        /** 100 ms de PCM s16le mono a 16 kHz. */
        const val BYTES_BLOQUE = 3_200
        const val MAX_RECONEXIONES = 3
        private val REINTENTABLES = setOf(TipoErrorNube.RED, TipoErrorNube.SERVIDOR)
        private val clienteWs: OkHttpClient by lazy {
            HttpNube.cliente.newBuilder().readTimeout(0, TimeUnit.MILLISECONDS).pingInterval(20, TimeUnit.SECONDS).build()
        }
    }
}
