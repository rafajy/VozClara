package com.vozclara.app.motores.asr.vivo

import android.util.Log
import com.k2fsa.sherpa.onnx.EndpointConfig
import com.k2fsa.sherpa.onnx.EndpointRule
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineNemoEncDecCtcModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineStream
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import com.vozclara.app.BuildConfig
import com.vozclara.app.motores.asr.MotorWhisperLocal
import com.vozclara.app.motores.asr.SegmentoAsr
import com.vozclara.app.motores.asr.TextoParakeet
import com.vozclara.app.motores.modelos.ModeloWhisper
import java.io.File
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Modelo de archivos (sherpa-onnx) con el que se repasa cada frase confirmada en vivo. */
data class RepasoVivo(val carpeta: File, val motor: String)

/**
 * Transcripción en vivo con un modelo en streaming de sherpa-onnx (Kroko español, corrección 10). El texto sale palabra a
 * palabra (provisional) y cada frase se confirma cuando el modelo detecta una pausa (reglas de fin de frase de
 * sherpa-onnx). Si hay un modelo de archivos de sherpa-onnx descargado ([repaso]: Parakeet o FastConformer), cada frase
 * confirmada se vuelve a transcribir con él en otro hilo y sustituye a la de Kroko (más precisa); si el repaso se
 * retrasa, esa frase se queda como la dio Kroko.
 *
 * Medido en el PC (80 frases de FLEURS en español, 17 min seguidos): whisper Base en vivo ≈12,7 % de errores por palabra;
 * Kroko 5,3 % a 26× tiempo real con 2 hilos (55 ms como mucho por bloque de 100 ms); con el repaso de Parakeet, 4,4 %
 * (≈1,6 s por frase con 1 hilo).
 */
class MotorVivoSherpa(
    private val carpeta: File,
    private val config: ConfigVivo,
    private val repaso: RepasoVivo?,
) : MotorTranscripcionVivo {
    private val acumulador = AcumuladorVivo()
    private var oyente: OyenteVivo? = null
    private var reconocedor: OnlineRecognizer? = null
    private var flujo: OnlineStream? = null
    /** Con tope ([MAX_ENTRADA] bloques ≈ 5 s): si se llena, se descarta y se avisa del retraso (como el vivo de whisper). */
    private val entrada = LinkedBlockingQueue<FloatArray>(MAX_ENTRADA)
    @Volatile private var fallido = false
    @Volatile private var avisadoRetraso = false
    private val cerrojoPublicar = Any()
    private val pendientesRepaso = LinkedBlockingQueue<Frase>(MAX_REPASO)
    @Volatile private var terminando = false
    @Volatile private var cancelado = false
    private var hilo: Thread? = null
    private var hiloRepaso: Thread? = null
    @Volatile private var muestras = 0L

    // Solo en [hilo]: audio de la frase en curso y dónde empieza (muestras desde el inicio de la grabación).
    private var inicioFrase = 0L
    private var procesadas = 0L
    private val audioFrase = ArrayList<FloatArray>()
    private var tamFrase = 0
    private var ultimoParcial = ""
    /** Final de la frase anterior ([MARGEN] muestras): se antepone a la siguiente para el repaso. */
    private var cola = FloatArray(0)
    private var finAnteriorConVoz = false
    private val contador = AtomicInteger()

    private class Frase(val id: String, val pcm: FloatArray, val inicioMs: Long, val finMs: Long)

    override val audioEnviadoMs: Long get() = muestras * 1000 / DetectorVoz.FRECUENCIA

    override fun iniciar(oyente: OyenteVivo) {
        this.oyente = oyente
        val hilos = config.hilos.coerceIn(1, MAX_HILOS)
        fun archivo(vararg nombres: String) = nombres.map { File(carpeta, it) }.firstOrNull { it.isFile }?.path
            ?: throw IllegalStateException(MotorWhisperLocal.MODELO_NO_CARGA)
        val r = try {
            OnlineRecognizer(
                null,
                OnlineRecognizerConfig(
                    featConfig = FeatureConfig(sampleRate = DetectorVoz.FRECUENCIA, featureDim = 80, dither = 0f),
                    modelConfig = OnlineModelConfig(
                        transducer = OnlineTransducerModelConfig(
                            encoder = archivo("encoder.int8.onnx", "encoder.onnx"),
                            decoder = archivo("decoder.int8.onnx", "decoder.onnx"),
                            joiner = archivo("joiner.int8.onnx", "joiner.onnx"),
                        ),
                        tokens = archivo("tokens.txt"),
                        numThreads = hilos,
                    ),
                    endpointConfig = EndpointConfig(
                        // Sin voz: se corta tras 2,4 s de silencio; con voz, tras [silencioFin] de pausa; como mucho, frases de 20 s.
                        rule1 = EndpointRule(false, 2.4f, 0f),
                        rule2 = EndpointRule(true, silencioFin(), 0f),
                        rule3 = EndpointRule(false, 0f, 20f),
                    ),
                    enableEndpoint = true,
                    decodingMethod = "greedy_search",
                ),
            )
        } catch (e: Throwable) {
            Log.w(TAG, "No carga el modelo en streaming", e)
            throw IllegalStateException(MotorWhisperLocal.MODELO_NO_CARGA)
        }
        reconocedor = r
        flujo = r.createStream()
        hilo = Thread({ bucle() }, "VozClara-vivo-sherpa").apply { start() }
        if (repaso != null) hiloRepaso = Thread({ bucleRepaso(repaso) }, "VozClara-vivo-repaso").apply { start() }
    }

    /** Pausa que cierra una frase (s): más corta con latencia baja. */
    private fun silencioFin(): Float = when (config.latencia) {
        LatenciaVivo.BAJA -> 0.8f
        LatenciaVivo.NORMAL -> 1.2f
        LatenciaVivo.ESTABLE -> 1.6f
    }

    override fun enviar(pcm: FloatArray, n: Int) {
        if (terminando || fallido || n <= 0) return
        muestras += n
        if (!entrada.offer(pcm.copyOf(n), 100, TimeUnit.MILLISECONDS) && !avisadoRetraso) {
            avisadoRetraso = true
            Log.w(TAG, "El vivo en streaming va con retraso: se descarta audio")
            oyente?.error(MotorVivoLocal.RETRASO)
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
                alimentar(b)
            }
            if (!cancelado) {
                // Lo que quede en la cola, el final del audio y la última frase.
                while (true) { alimentar(entrada.poll() ?: break) }
                flujo?.inputFinished()
                decodificar()
                cerrarFrase()
            }
        } catch (e: Throwable) {
            Log.w(TAG, "Fallo del vivo en streaming", e)
            fallido = true; entrada.clear()
            oyente?.error(MotorWhisperLocal.FALLO_MOTOR)
        } finally {
            flujo?.release(); flujo = null
            reconocedor?.release(); reconocedor = null
        }
    }

    private fun alimentar(b: FloatArray) {
        val s = flujo ?: return
        s.acceptWaveform(b, DetectorVoz.FRECUENCIA)
        if (repaso != null) { audioFrase += b; tamFrase += b.size }
        procesadas += b.size
        decodificar()
        val r = reconocedor ?: return
        if (r.isEndpoint(s)) cerrarFrase()
    }

    private fun decodificar() {
        val r = reconocedor ?: return
        val s = flujo ?: return
        while (r.isReady(s)) r.decode(s)
        val t = r.getResult(s).text.trim()
        if (t != ultimoParcial) {
            ultimoParcial = t
            acumulador.provisional(t)
            publicar()
        }
    }

    /** Confirma la frase en curso (si tiene texto) y empieza otra. */
    private fun cerrarFrase() {
        val r = reconocedor ?: return
        val s = flujo ?: return
        val res = r.getResult(s)
        val texto = res.text.trim()
        val inicioMs = inicioFrase * 1000 / DetectorVoz.FRECUENCIA
        val finMs = procesadas * 1000 / DetectorVoz.FRECUENCIA
        if (texto.isNotEmpty()) {
            val id = "k${contador.incrementAndGet()}"
            val palabras = TextoParakeet.palabras(res.tokens, res.timestamps, FloatArray(0), inicioMs, finMs)
            val ini = palabras.firstOrNull()?.inicioMs ?: inicioMs
            acumulador.aplicar(EventoVivo.Final(texto, ini, finMs, palabras, id), finMs)
            publicar()
            // Solo frases con al menos 1 s de voz (sin contar el silencio que las cierra) o 3 palabras.
            val vozMs = (palabras.lastOrNull()?.finMs ?: 0L) - (palabras.firstOrNull()?.inicioMs ?: 0L)
            if (repaso != null && (vozMs >= MIN_REPASO_MS || palabras.size >= 3)) {
                // La frase con 0,3 s de margen delante (el corte de Kroko puede caer justo al empezar a hablar).
                // Sin margen si la frase anterior se cortó hablando (regla de 20 s): repetiría su última palabra.
                val margen = if (finAnteriorConVoz) FloatArray(0) else cola
                val pcm = margen + unirFrase()
                val inicioRepaso = inicioMs - margen.size * 1000L / DetectorVoz.FRECUENCIA
                if (!pendientesRepaso.offer(Frase(id, pcm, inicioRepaso, finMs)) && BuildConfig.DEBUG) {
                    Log.d(TAG, "Repaso con retraso: la frase $id se queda como la dio el modelo en streaming")
                }
            }
        } else {
            acumulador.provisional(""); publicar()
        }
        ultimoParcial = ""
        // ¿Acabó la frase con voz (sin pausa de al menos el margen)? Entonces la siguiente no lleva margen.
        val ultimaFin = TextoParakeet.palabras(res.tokens, res.timestamps, FloatArray(0), inicioMs, finMs).lastOrNull()?.finMs
        finAnteriorConVoz = ultimaFin != null && finMs - ultimaFin < MARGEN * 1000L / DetectorVoz.FRECUENCIA
        if (repaso != null) unirFrase().let { x -> cola = x.copyOfRange((x.size - MARGEN).coerceAtLeast(0), x.size) }
        r.reset(s)
        inicioFrase = procesadas
        audioFrase.clear(); tamFrase = 0
    }

    private fun unirFrase(): FloatArray {
        val x = FloatArray(tamFrase)
        var k = 0
        for (b in audioFrase) { System.arraycopy(b, 0, x, k, b.size); k += b.size }
        return x
    }

    private fun bucleRepaso(rp: RepasoVivo) {
        val rec = try {
            val modelConfig = if (rp.motor == ModeloWhisper.MOTOR_NEMO_CTC) OfflineModelConfig(
                nemo = OfflineNemoEncDecCtcModelConfig(model = File(rp.carpeta, "model.int8.onnx").path),
                tokens = File(rp.carpeta, "tokens.txt").path, numThreads = 1,
            ) else OfflineModelConfig(
                transducer = OfflineTransducerModelConfig(
                    encoder = File(rp.carpeta, "encoder.int8.onnx").path,
                    decoder = File(rp.carpeta, "decoder.int8.onnx").path,
                    joiner = File(rp.carpeta, "joiner.int8.onnx").path,
                ),
                tokens = File(rp.carpeta, "tokens.txt").path, numThreads = 1, modelType = "nemo_transducer",
            )
            OfflineRecognizer(null, OfflineRecognizerConfig(modelConfig = modelConfig, decodingMethod = "greedy_search"))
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
                val palabras = TextoParakeet.palabras(res.tokens, res.timestamps, res.durations ?: FloatArray(0), f.inicioMs, f.finMs)
                acumulador.aplicar(EventoVivo.Final(t, palabras.firstOrNull()?.inicioMs ?: f.inicioMs, f.finMs, palabras, f.id), f.finMs)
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

    companion object {
        private const val TAG = "VozClaraVivo"
        const val ID = "sherpa_streaming"
        /** El modelo en streaming va de sobra con 2 hilos (PC: 26× tiempo real). */
        const val MAX_HILOS = 2
        /** Frases esperando repaso como mucho; si hay más, se quedan como las dio el modelo en streaming. */
        const val MAX_REPASO = 3
        /** Frases con menos de 1 s de voz y menos de 3 palabras no se repasan (Parakeet es multilingüe: con un «sí» suelto puede equivocarse de idioma). */
        const val MIN_REPASO_MS = 1_000L
        /** Bloques de 20 ms en la cola de entrada: ≈5 s. */
        const val MAX_ENTRADA = 250
        /** 0,2 s a 16 kHz. */
        const val BLOQUE = 3_200
        /** 0,3 s a 16 kHz. */
        const val MARGEN = 4_800
    }
}
