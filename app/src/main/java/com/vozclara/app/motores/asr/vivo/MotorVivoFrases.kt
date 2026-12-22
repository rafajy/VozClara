package com.vozclara.app.motores.asr.vivo

import android.util.Log
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.vozclara.app.BuildConfig
import com.vozclara.app.motores.asr.ConfigSherpa
import com.vozclara.app.motores.asr.MotorWhisperLocal
import com.vozclara.app.motores.asr.PalabraAsr
import com.vozclara.app.motores.asr.SegmentoAsr
import com.vozclara.app.motores.asr.TextoParakeet
import java.io.File
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Modelo de archivos (sherpa-onnx) con el que se repasa cada frase confirmada en vivo. */
data class RepasoVivo(val carpeta: File, val motor: String, val idioma: String = "es")

/**
 * Base de los motores en vivo que dan el texto por frases (corrección 11; antes solo [MotorVivoSherpa]): cola de entrada
 * con tope, hilo propio, texto provisional y confirmado ([AcumuladorVivo]) y repaso de cada frase con un modelo de
 * archivos ([RepasoVivo]: Parakeet) en otro hilo. Las subclases solo cargan el modelo, le pasan el audio y avisan con
 * [parcial] y [frase].
 */
abstract class MotorVivoFrases(
    protected val config: ConfigVivo,
    private val repaso: RepasoVivo?,
    private val nombre: String,
) : MotorTranscripcionVivo {
    private val acumulador = AcumuladorVivo()
    private var oyente: OyenteVivo? = null
    /** Con tope ([MAX_ENTRADA] bloques ≈ 5 s): si se llena, se descarta y se avisa del retraso (como el vivo de whisper). */
    private val entrada = LinkedBlockingQueue<FloatArray>(MAX_ENTRADA)
    @Volatile private var fallido = false
    @Volatile private var avisadoRetraso = false
    private val cerrojoPublicar = Any()
    private val pendientesRepaso = LinkedBlockingQueue<Frase>(MAX_REPASO)
    @Volatile private var terminando = false
    @Volatile protected var cancelado = false
        private set
    private var hilo: Thread? = null
    private var hiloRepaso: Thread? = null
    @Volatile private var muestras = 0L
    private val contador = AtomicInteger()

    // Solo en el hilo del motor.
    /** Muestras ya entregadas al modelo (desde el inicio de la grabación). */
    protected var procesadas = 0L
        private set
    private var ultimoParcial = ""
    private var finAnteriorConVoz = false
    /** Últimos [HISTORIAL] de audio (solo con repaso), para recortar cada frase. */
    private val historial = if (repaso != null) FloatArray(HISTORIAL) else FloatArray(0)

    /** Estadísticas para el laboratorio de modelos (corrección 11). */
    @Volatile var frases = 0; private set
    @Volatile var repasadas = 0; private set
    /** Retraso medio (ms) entre el fin de una frase en el audio y su confirmación. */
    @Volatile var retrasoMedioMs = 0L; private set
    @Volatile var descartadoMs = 0L; private set
    private var sumaRetraso = 0L
    /** Hora (reloj) a la que se entregó al modelo la muestra [procesadas]. */
    private var relojProcesadas = 0L

    private class Frase(val id: String, val pcm: FloatArray, val inicioMs: Long, val finMs: Long)

    override val audioEnviadoMs: Long get() = muestras * 1000 / DetectorVoz.FRECUENCIA

    /** Carga el modelo con [hilos] hilos; si no puede, lanza `IllegalStateException(MODELO_NO_CARGA)`. */
    protected abstract fun cargar(hilos: Int)
    /** Pasa [b] al modelo (puede llamar a [parcial] y [frase]). */
    protected abstract fun alimentar(b: FloatArray)
    /** Fin del audio: procesa lo pendiente y confirma la última frase. */
    protected abstract fun acabar()
    protected abstract fun liberarModelo()
    /** Hilos como mucho (los modelos pequeños van de sobra con 2). */
    protected open val maxHilos: Int = 2

    override fun iniciar(oyente: OyenteVivo) {
        this.oyente = oyente
        try {
            cargar(config.hilos.coerceIn(1, maxHilos))
        } catch (e: IllegalStateException) {
            runCatching { liberarModelo() }
            throw e
        } catch (e: Throwable) {
            Log.w(TAG, "No carga el modelo en vivo ($nombre)", e)
            runCatching { liberarModelo() }
            throw IllegalStateException(MotorWhisperLocal.MODELO_NO_CARGA)
        }
        hilo = Thread({ bucle() }, "VozClara-vivo-$nombre").apply { start() }
        if (repaso != null) hiloRepaso = Thread({ bucleRepaso(repaso) }, "VozClara-vivo-repaso").apply { start() }
    }

    override fun enviar(pcm: FloatArray, n: Int) {
        if (terminando || fallido || n <= 0) return
        muestras += n
        if (!entrada.offer(pcm.copyOf(n), 100, TimeUnit.MILLISECONDS)) {
            descartadoMs += n * 1000L / DetectorVoz.FRECUENCIA
            if (!avisadoRetraso) {
                avisadoRetraso = true
                Log.w(TAG, "El vivo ($nombre) va con retraso: se descarta audio")
                oyente?.error(MotorVivoLocal.RETRASO)
            }
        }
    }

    private fun bucle() {
        runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_DISPLAY) }
        try {
            while (!cancelado) {
                var b = entrada.poll(40, TimeUnit.MILLISECONDS)
                if (b == null) { if (terminando) break else continue }
                // Llegan bloques de 20 ms: se juntan los que esperan (hasta 0,2 s) para llamar menos al modelo.
                while (b!!.size < BLOQUE) { val otro = entrada.poll() ?: break; b += otro }
                entregar(b)
            }
            if (!cancelado) {
                while (true) { entregar(entrada.poll() ?: break) }
                acabar()
            }
        } catch (e: Throwable) {
            Log.w(TAG, "Fallo del vivo ($nombre)", e)
            fallido = true; entrada.clear()
            oyente?.error(MotorWhisperLocal.FALLO_MOTOR)
        } finally {
            runCatching { liberarModelo() }
        }
    }

    private fun entregar(b: FloatArray) {
        if (historial.isNotEmpty()) {
            for (i in b.indices) historial[((procesadas + i) % HISTORIAL).toInt()] = b[i]
        }
        procesadas += b.size
        relojProcesadas = System.currentTimeMillis()
        alimentar(b)
    }

    /** Texto provisional de la frase en curso. */
    protected fun parcial(t: String) {
        val x = t.trim()
        if (x == ultimoParcial) return
        ultimoParcial = x
        acumulador.provisional(x)
        publicar()
    }

    /** Confirma una frase ([inicioMs]–[finMs] desde el inicio de la grabación). */
    protected fun frase(texto: String, palabras: List<PalabraAsr>, inicioMs: Long, finMs: Long) {
        val t = texto.trim()
        ultimoParcial = ""
        if (t.isEmpty()) { acumulador.provisional(""); publicar(); return }
        val id = "k${contador.incrementAndGet()}"
        val ini = palabras.firstOrNull()?.inicioMs ?: inicioMs
        acumulador.aplicar(EventoVivo.Final(t, ini, finMs, palabras, id), finMs)
        publicar()
        frases++
        // Retraso: hora de ahora menos la hora a la que llegó al modelo el audio del fin de la frase.
        val finEnReloj = relojProcesadas - (procesadas * 1000 / DetectorVoz.FRECUENCIA - finMs).coerceAtLeast(0)
        sumaRetraso += (System.currentTimeMillis() - finEnReloj).coerceAtLeast(0)
        retrasoMedioMs = sumaRetraso / frases
        // Solo frases con al menos 1 s de voz (sin contar el silencio que las cierra) o 3 palabras.
        val vozMs = (palabras.lastOrNull()?.finMs ?: finMs) - (palabras.firstOrNull()?.inicioMs ?: inicioMs)
        if (repaso != null && (vozMs >= MIN_REPASO_MS || palabras.size >= 3)) {
            // La frase con 0,3 s de margen delante (el corte puede caer justo al empezar a hablar). Sin margen si la frase
            // anterior se cortó hablando (regla de 20 s): repetiría su última palabra.
            val desde = if (finAnteriorConVoz) inicioMs else (inicioMs - MARGEN_MS).coerceAtLeast(0)
            val pcm = recortar(desde, finMs)
            if (pcm.isNotEmpty() && !pendientesRepaso.offer(Frase(id, pcm, desde, finMs)) && BuildConfig.DEBUG) {
                Log.d(TAG, "Repaso con retraso: la frase $id se queda como la dio el modelo en vivo")
            }
        }
        val ultimaFin = palabras.lastOrNull()?.finMs
        finAnteriorConVoz = ultimaFin != null && finMs - ultimaFin < MARGEN_MS
    }

    /** Audio [desdeMs, hastaMs) del historial (lo que siga en él). */
    private fun recortar(desdeMs: Long, hastaMs: Long): FloatArray {
        val f = DetectorVoz.FRECUENCIA / 1000
        val a = maxOf(desdeMs * f, procesadas - HISTORIAL, 0L)
        val b = minOf(hastaMs * f, procesadas)
        if (b <= a) return FloatArray(0)
        return FloatArray((b - a).toInt()) { k -> historial[((a + k) % HISTORIAL).toInt()] }
    }

    private fun bucleRepaso(rp: RepasoVivo) {
        val rec = try {
            OfflineRecognizer(null, OfflineRecognizerConfig(modelConfig = ConfigSherpa.offline(rp.carpeta, rp.motor, rp.idioma, 1), decodingMethod = "greedy_search"))
        } catch (e: Throwable) {
            Log.w(TAG, "No carga el modelo de repaso; el vivo sigue sin repaso", e)
            pendientesRepaso.clear()
            return
        }
        try {
            while (!cancelado) {
                val f = pendientesRepaso.poll(100, TimeUnit.MILLISECONDS)
                if (f == null) { if (terminando && hilo?.isAlive != true) break else continue }
                val st = rec.createStream()
                val res = try { st.acceptWaveform(f.pcm, DetectorVoz.FRECUENCIA); rec.decode(st); rec.getResult(st) } finally { st.release() }
                var t = res.text.trim()
                if (t.isEmpty() || cancelado) continue
                if (t.first().isLowerCase()) t = t.replaceFirstChar { it.titlecase() }
                val palabras = if (res.timestamps.size == res.tokens.size && res.tokens.isNotEmpty())
                    TextoParakeet.palabras(res.tokens, res.timestamps, res.durations ?: FloatArray(0), f.inicioMs, f.finMs)
                else TextoParakeet.palabrasRepartidas(t, f.inicioMs, f.finMs)
                acumulador.aplicar(EventoVivo.Final(t, palabras.firstOrNull()?.inicioMs ?: f.inicioMs, f.finMs, palabras, f.id), f.finMs)
                repasadas++
                publicar()
            }
        } catch (e: Throwable) {
            Log.w(TAG, "Fallo del repaso en vivo", e)
        } finally {
            rec.release()
        }
    }

    /** Foto y entrega bajo un mismo cerrojo: el hilo del repaso no puede pisar con una foto vieja una más nueva. */
    private fun publicar() = synchronized(cerrojoPublicar) { oyente?.texto(acumulador.texto()) }

    override fun terminar(maxEsperaMs: Long): List<SegmentoAsr> {
        terminando = true
        val limite = System.currentTimeMillis() + maxEsperaMs
        hilo?.join(maxEsperaMs)
        hiloRepaso?.join((limite - System.currentTimeMillis()).coerceAtLeast(1))
        if (hilo?.isAlive == true || hiloRepaso?.isAlive == true) { cancelado = true; hilo?.join(2_000); hiloRepaso?.join(2_000) }
        acumulador.consolidar(audioEnviadoMs)
        return acumulador.segmentos()
    }

    override fun cancelar() {
        terminando = true; cancelado = true
        hilo?.join(2_000); hiloRepaso?.join(2_000)
    }

    /** Pausa que cierra una frase (s): más corta con latencia baja. */
    protected fun silencioFin(): Float = when (config.latencia) {
        LatenciaVivo.BAJA -> 0.8f
        LatenciaVivo.NORMAL -> 1.2f
        LatenciaVivo.ESTABLE -> 1.6f
    }

    companion object {
        const val TAG = "VozClaraVivo"
        /** Frases esperando repaso como mucho; si hay más, se quedan como las dio el modelo en vivo. */
        const val MAX_REPASO = 3
        /** Frases con menos de 1 s de voz y menos de 3 palabras no se repasan (Parakeet es multilingüe: con un «sí» suelto puede equivocarse de idioma). */
        const val MIN_REPASO_MS = 1_000L
        /** Bloques de 20 ms en la cola de entrada: ≈5 s. */
        const val MAX_ENTRADA = 250
        /** 0,2 s a 16 kHz. */
        const val BLOQUE = 3_200
        const val MARGEN_MS = 300L
        /** 40 s de audio a 16 kHz (las frases se cortan como mucho a los 20 s). */
        const val HISTORIAL = 640_000
    }
}
