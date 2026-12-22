package com.vozclara.app.motores.asr.vivo

import android.content.res.AssetManager
import android.util.Log
import com.vozclara.app.BuildConfig
import com.vozclara.app.motores.asr.MotorWhisperLocal
import com.vozclara.app.motores.asr.OpcionesAsr
import com.vozclara.app.motores.asr.Prompt
import com.vozclara.app.motores.asr.SegmentoAsr
import com.vozclara.nativo.OyenteWhisper
import com.vozclara.nativo.Whisper
import java.io.File
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Transcripción en vivo local: VAD (Silero de sherpa-onnx; si no carga, por energía) corta el audio en tramos de voz
 * y whisper.cpp transcribe cada tramo al cerrarse (texto confirmado). Mientras alguien habla, cada 1–2 s se
 * transcribe lo que va del tramo (texto provisional). Un hilo propio hace la ASR para no frenar la grabación;
 * los provisionales se descartan si llega trabajo más nuevo.
 */
class MotorVivoLocal(
    private val assets: AssetManager,
    private val archivoModelo: File,
    private val config: ConfigVivo,
) : MotorTranscripcionVivo {
    private val acumulador = AcumuladorVivo()
    private val segmentador = when (config.latencia) {
        // Tramos cortos (fase 11): aunque no haya pausa, se corta a los 6–12 s para que cada frase llegue pronto.
        LatenciaVivo.BAJA -> SegmentadorVoz(silencioFinMs = 400, maxTramoMs = 6_000, busquedaCorteMs = 2_000)
        LatenciaVivo.NORMAL -> SegmentadorVoz(silencioFinMs = 500, maxTramoMs = 8_000, busquedaCorteMs = 2_500)
        LatenciaVivo.ESTABLE -> SegmentadorVoz(silencioFinMs = 700, maxTramoMs = 12_000)
    }
    private val intervaloProvisionalMs = when (config.latencia) { LatenciaVivo.BAJA -> 1_000L; LatenciaVivo.NORMAL -> 2_000L; LatenciaVivo.ESTABLE -> 0L }
    private var detector: DetectorVoz? = null
    private var oyente: OyenteVivo? = null
    @Volatile private var ctx = 0L
    /** Con tope: si whisper va más lento que el habla, se saltan frases y se avisa (en vez de acumular retraso sin fin). */
    private val finales = LinkedBlockingQueue<TramoVoz>(MAX_PENDIENTES)
    /** Protege [ctx]: lo libera el hilo ASR al salir y lo usa [cancelar] desde el hilo de alimentación. */
    private val cerrojo = Any()
    private val provisional = AtomicReference<TramoVoz?>(null)
    @Volatile private var terminando = false
    @Volatile private var cancelado = false
    @Volatile private var hiloAsr: Thread? = null
    private val ventana = FloatArray(DetectorVoz.VENTANA)
    private var llenas = 0
    private var muestras = 0L
    private var ultimoProvisionalMs = 0L
    /**
     * Un solo hilo: ggml espera activamente en cada barrera y, mientras se graba, el planificador desplaza algún hilo y
     * cada barrera se alarga. Medido en el móvil (fase 13) **durante una grabación**, Whisper Base con 2 s de audio:
     * 1 hilo 0,6 s; 2 hilos 6,3 s; 4 hilos 16,6 s (sin grabar, 4 hilos 0,3 s). Con 1 hilo el vivo va en tiempo real.
     */
    private val hilos = config.hilos.coerceIn(1, MAX_HILOS)
    private val opciones = OpcionesAsr(modelo = config.modelo, vocabulario = config.vocabulario, hilos = hilos)
    /** Serie del último tramo confirmado: un provisional de un tramo ya cerrado se publica hasta que llega el suyo. */
    @Volatile private var ultimaConfirmada = -1L
    private val promptBase = Prompt.inicial(config.vocabulario)

    override val audioEnviadoMs: Long get() = muestras * 1000 / DetectorVoz.FRECUENCIA

    override fun iniciar(oyente: OyenteVivo) {
        this.oyente = oyente
        detector = try { VadSilero(assets) } catch (e: Throwable) {
            Log.w(TAG, "Silero VAD no disponible; se usa VAD por energía", e); VadEnergia()
        }
        val c = com.vozclara.app.motores.asr.cargarWhisper(archivoModelo.path)
        if (c == 0L) { detector?.liberar(); detector = null; throw IllegalStateException(MotorWhisperLocal.MODELO_NO_CARGA) }
        ctx = c
        hiloAsr = Thread({ bucleAsr() }, "VozClara-vivo-asr").apply { start() }
    }

    /** Hilo de alimentación: VAD y segmentación (rápidos); la ASR va en [hiloAsr]. */
    override fun enviar(pcm: FloatArray, n: Int) {
        var d = detector ?: return
        if (terminando) return
        var i = 0
        while (i < n) {
            val k = minOf(n - i, ventana.size - llenas)
            System.arraycopy(pcm, i, ventana, llenas, k)
            llenas += k; i += k; muestras += k
            if (llenas == ventana.size) {
                llenas = 0
                val v = ventana.copyOf()
                val p = try {
                    d.probabilidad(v)
                } catch (e: Exception) {
                    // Si Silero falla (p. ej. el modelo no acepta la entrada), se sigue con el VAD por energía.
                    if (d is VadEnergia) throw e
                    Log.w(TAG, "Silero VAD falló; se cambia al VAD por energía", e)
                    runCatching { d.liberar() }
                    d = VadEnergia().also { detector = it }
                    d.probabilidad(v)
                }
                if (p > maxProb) maxProb = p
                // Diagnóstico (solo depuración): probabilidad máxima de voz cada 10 s.
                if (BuildConfig.DEBUG && muestras - ultimoDiagnostico >= DetectorVoz.FRECUENCIA * 10L) {
                    ultimoDiagnostico = muestras
                    Log.d(TAG, "VAD ${d.javaClass.simpleName}: prob. máx. %.2f en los últimos 10 s".format(java.util.Locale.ROOT, maxProb))
                    maxProb = 0f
                }
                segmentador.procesar(v, p)?.let { encolar(it) }
            }
        }
        val ahora = audioEnviadoMs
        if (intervaloProvisionalMs > 0 && segmentador.enVoz && ahora - ultimoProvisionalMs >= intervaloProvisionalMs) {
            ultimoProvisionalMs = ahora
            segmentador.instantanea()?.takeIf { it.duracionMs >= MIN_PROVISIONAL_MS }?.let { provisional.set(it) }
        }
    }

    private var maxProb = 0f
    private var ultimoDiagnostico = 0L

    private fun encolar(t: TramoVoz) {
        if (BuildConfig.DEBUG) Log.d(TAG, "Tramo de voz cerrado: ${t.duracionMs} ms")
        provisional.set(null)
        if (!finales.offer(t)) {
            Log.w(TAG, "El vivo va con retraso: se salta un tramo de ${t.duracionMs} ms")
            oyente?.error(RETRASO)
        }
    }

    /** Hilo ASR: dueño del contexto de whisper, que libera al salir. */
    private fun bucleAsr() {
        // Prioridad alta (sin llegar a la de audio de la grabación): los hilos de ggml la heredan y así no quedan
        // relegados a los núcleos pequeños mientras se graba.
        runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_DISPLAY) }
        try { bucleAsrInterno() } finally {
            synchronized(cerrojo) { if (ctx != 0L) { Whisper.liberar(ctx); ctx = 0L } }
        }
    }

    private fun bucleAsrInterno() {
        while (!cancelado) {
            val f = finales.poll(40, TimeUnit.MILLISECONDS)
            if (f != null) {
                val segs = transcribir(f, "definitivo")
                ultimaConfirmada = maxOf(ultimaConfirmada, f.serie)
                if (segs == null) { acumulador.provisional(""); publicar(); continue }
                for (s in segs) acumulador.confirmar(s)
                // Si el provisional era de este tramo, ya no vale.
                acumulador.provisional("")
                publicar()
                continue
            }
            if (terminando) break
            val p = provisional.getAndSet(null) ?: continue
            if (p.serie <= ultimaConfirmada || finales.isNotEmpty()) continue
            val segs = transcribir(p, "provisional") ?: continue
            // Aunque el tramo ya se haya cerrado, el provisional se ve hasta que llega su texto definitivo.
            if (p.serie > ultimaConfirmada) {
                acumulador.provisional(segs.joinToString(" ") { it.texto })
                publicar()
            } else if (BuildConfig.DEBUG) Log.d(TAG, "Provisional descartado: ya llegó el definitivo")
        }
    }

    /** Transcribe un tramo; null si falla. Prompt = estilo y vocabulario + el final del texto ya confirmado. */
    private fun transcribir(t: TramoVoz, tipo: String): List<SegmentoAsr>? {
        val c = ctx
        if (c == 0L || cancelado) return null
        // Un poco de silencio al final evita que whisper corte o repita la última palabra.
        val pcm = t.pcm.copyOf(t.pcm.size + DetectorVoz.FRECUENCIA * RELLENO_MS / 1000)
        val audioCtx = if (config.latencia == LatenciaVivo.ESTABLE) 0 else audioCtx(pcm.size)
        val anterior = acumulador.segmentos().takeLast(3).joinToString(" ") { it.texto }.takeLast(CONTEXTO_CARACTERES)
        val prompt = if (anterior.isBlank()) promptBase else "$promptBase $anterior"
        val salida = ArrayList<SegmentoAsr>()
        val oyenteW = object : OyenteWhisper {
            override fun progreso(porcentaje: Int) {}
            override fun segmento(
                inicioMs: Long, finMs: Long, texto: ByteArray, bytesFichas: ByteArray, finesFichas: IntArray,
                iniciosFichaMs: LongArray, finesFichaMs: LongArray, probFichas: FloatArray,
            ) {
                MotorWhisperLocal.construirSegmento(
                    t.inicioMs, inicioMs, finMs.coerceAtMost(t.duracionMs), texto, bytesFichas, finesFichas,
                    iniciosFichaMs, finesFichaMs, probFichas, opciones,
                )?.let { seg ->
                    // Si se quitó una repetición, las palabras con tiempos ya no corresponden al texto: se descartan.
                    TextoVivoLocal.limpiar(seg.texto)?.let { salida += if (it == seg.texto) seg else seg.copy(texto = it, palabras = emptyList()) }
                }
            }
        }
        val t0 = System.currentTimeMillis()
        if (BuildConfig.DEBUG) Log.d(TAG, "whisper ($tipo): empieza con ${t.duracionMs} ms de audio, audio_ctx $audioCtx, $hilos hilos")
        val r = try {
            Whisper.transcribir(c, pcm, hilos, 1, 0f, 0.6f, prompt, 0, audioCtx, true, oyenteW)
        } catch (e: Throwable) {
            Log.w(TAG, "Fallo de whisper en vivo", e); -5
        }
        // Un fallo en un tramo no detiene el vivo: se registra y se sigue con el siguiente.
        if (r < 0) { Log.w(TAG, "whisper falló en un tramo ($r)"); return null }
        if (BuildConfig.DEBUG) Log.d(TAG, "whisper ($tipo): r=$r en ${System.currentTimeMillis() - t0} ms, ${salida.size} segmentos, ${salida.sumOf { it.texto.length }} caracteres: ${salida.joinToString(" ") { it.texto }.take(80)}")
        return if (r == 1) null else salida
    }

    private fun publicar() { oyente?.texto(acumulador.texto()) }

    /** Desde el hilo de alimentación (dueño del VAD), cuando ya no llama a [enviar]. */
    override fun terminar(maxEsperaMs: Long): List<SegmentoAsr> {
        if (!terminando) {
            terminando = true
            segmentador.vaciar()?.let { encolar(it) }
            provisional.set(null)
        }
        hiloAsr?.join(maxEsperaMs)
        if (hiloAsr?.isAlive == true) pararAsr()
        liberarDetector()
        return acumulador.segmentos()
    }

    override fun cancelar() {
        terminando = true
        pararAsr()
        liberarDetector()
    }

    /** Pide a whisper que pare; el hilo ASR libera el contexto al salir (aunque tarde unos segundos). */
    private fun pararAsr() {
        cancelado = true
        synchronized(cerrojo) { if (ctx != 0L) Whisper.cancelar(ctx) }
        hiloAsr?.join(5_000)
        if (hiloAsr == null) synchronized(cerrojo) { if (ctx != 0L) { Whisper.liberar(ctx); ctx = 0L } }
    }

    private fun liberarDetector() { detector?.liberar(); detector = null }

    companion object {
        private const val TAG = "VozClaraVivo"
        const val MIN_PROVISIONAL_MS = 1_500L
        const val MAX_HILOS = 1
        /** Tramos cerrados pendientes de transcribir como máximo (≈1–2 min de habla). */
        const val MAX_PENDIENTES = 8
        /** Clave de aviso: el vivo va con retraso y se ha saltado alguna frase (no se detiene). */
        const val RETRASO = "RETRASO"
        const val RELLENO_MS = 300
        const val CONTEXTO_CARACTERES = 160

        /** Tramas del codificador para [muestras] a 16 kHz (50 por segundo) con margen, entre 128 y 1500. */
        fun audioCtx(muestras: Int): Int = (muestras / 320 + 64).coerceIn(128, 1500)
    }
}

/** Limpieza del texto de whisper en vivo (lógica pura, con tests). */
object TextoVivoLocal {
    private val ETIQUETA = Regex("""^[\[(][^\])]*[\])]$""")

    /** Quita etiquetas tipo «[Música]» y frases repetidas en bucle. null si no queda nada. */
    fun limpiar(t: String): String? {
        val sinEtiqueta = t.trim().takeUnless { ETIQUETA.matches(it) } ?: return null
        val r = quitarBucles(quitarRepeticiones(sinEtiqueta)).trim()
        return r.ifEmpty { null }
    }

    /**
     * Bucles dentro de una frase («la nera, la nera, la nera, la n») → «la nera»: un grupo de 1–8 palabras que se repite
     * seguido 3 veces o más se deja una sola vez, y se quita el trozo incompleto del grupo que suele cerrar el bucle.
     */
    fun quitarBucles(t: String): String {
        val palabras = t.split(Regex("""\s+""")).filter { it.isNotEmpty() }
        if (palabras.size < 3) return t
        val clave = palabras.map { w -> w.lowercase().filter { it.isLetterOrDigit() } }
        val salida = ArrayList<String>()
        var i = 0
        while (i < palabras.size) {
            var saltado = false
            for (n in 1..8) {
                if (i + 3 * n > palabras.size) break
                if ((0 until n).any { clave[i + it].isEmpty() }) continue
                var veces = 1
                while (i + (veces + 1) * n <= palabras.size && (0 until n).all { clave[i + veces * n + it] == clave[i + it] }) veces++
                if (veces < 3) continue
                for (k in 0 until n) salida += palabras[i + k]
                var j = i + veces * n
                // Resto incompleto del grupo al final del bucle: «la n» (repite el principio del grupo y acaba en una
                // palabra cortada de una letra o al final del texto) o «la» al final del texto. Una palabra real que
                // empieza igual («eso, eso, eso es…», «es decir… es de Madrid») no se toca.
                var k = 0
                while (k < n - 1 && j + k < palabras.size && clave[j + k] == clave[i + k]) k++
                val trozo = clave.getOrNull(j + k).orEmpty()
                val cortada = k >= 1 && trozo.isNotEmpty() && trozo != clave[i + k] && clave[i + k].startsWith(trozo) &&
                    (trozo.length == 1 || j + k == palabras.size - 1)
                // La puntuación final es la de la última repetición; si el bucle acaba en un trozo cortado, sin coma.
                salida[salida.size - 1] = palabras[j - 1].let { if (cortada) it.trimEnd(',', ';', ':') else it }
                if (cortada) j += k + 1 else if (k > 0 && j + k == palabras.size) j += k
                i = j; saltado = true; break
            }
            if (!saltado) { salida += palabras[i]; i++ }
        }
        return salida.joinToString(" ")
    }

    /** «A. A. A. B» → «A. B»: una frase igual a la anterior (sin contar mayúsculas ni signos) se omite. */
    fun quitarRepeticiones(t: String): String {
        val frases = Regex("""[^.!?…]+[.!?…]*""").findAll(t).map { it.value.trim() }.filter { it.isNotEmpty() }.toList()
        val clave = { f: String -> f.lowercase().filter { it.isLetterOrDigit() } }
        val salida = ArrayList<String>()
        for (f in frases) if (salida.isEmpty() || clave(salida.last()) != clave(f)) salida += f
        return salida.joinToString(" ")
    }
}
