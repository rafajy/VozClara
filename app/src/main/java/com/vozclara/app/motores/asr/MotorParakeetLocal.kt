package com.vozclara.app.motores.asr

import android.content.Context
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineNemoEncDecCtcModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import com.vozclara.app.motores.asr.vivo.DetectorVoz
import com.vozclara.app.motores.asr.vivo.VadEnergia
import com.vozclara.app.motores.asr.vivo.VadSilero
import com.vozclara.app.motores.audio.PreparadorAsr
import com.vozclara.app.motores.modelos.GestorModelos
import com.vozclara.app.motores.modelos.ModeloWhisper
import dagger.hilt.android.qualifiers.ApplicationContext
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.coroutineContext
import kotlin.math.sqrt

/**
 * Transcripción local con NVIDIA Parakeet TDT 0.6B v3 (sherpa-onnx, int8, 25 idiomas europeos con español; bloque 4).
 * Medido en el PC con los audios de prueba: ≈18× más rápido que whisper turbo q8_0 con una precisión parecida, con
 * puntuación y tiempos por palabra. No usa prompt (el vocabulario propio no se aplica).
 *
 * Igual que whisper: tramos de ≈10 min cortados en silencio (punto de control tras cada uno). Dentro de cada tramo, el
 * VAD Silero da los trozos con voz (≤ 25 s, los silencios no se transcriben) y cada trozo se transcribe por separado.
 * Lo llama [MotorWhisperLocal] (mismo turno exclusivo) cuando el modelo elegido es de este motor.
 */
@Singleton
class MotorParakeetLocal @Inject constructor(
    @ApplicationContext private val contexto: Context,
    private val modelos: GestorModelos,
) {
    /** [hilos]: los de [Cpu.hilosRecomendados] (el reconocedor no puede cambiarlos: con otros, se crea otro). */
    private fun crear(modelo: String, hilosPedidos: Int): OfflineRecognizer {
        val dir = modelos.archivo(modelo)
        return Cpu.enNucleosRapidos(hilosPedidos, "parakeet") { hilos ->
            // Corrección 10: también el FastConformer español (CTC de NeMo, un solo archivo).
            val modelConfig = if (modelos.modelo(modelo)?.motor == ModeloWhisper.MOTOR_NEMO_CTC) OfflineModelConfig(
                nemo = OfflineNemoEncDecCtcModelConfig(model = File(dir, "model.int8.onnx").path),
                tokens = File(dir, "tokens.txt").path,
                numThreads = hilos,
            ) else OfflineModelConfig(
                transducer = OfflineTransducerModelConfig(
                    encoder = File(dir, "encoder.int8.onnx").path,
                    decoder = File(dir, "decoder.int8.onnx").path,
                    joiner = File(dir, "joiner.int8.onnx").path,
                ),
                tokens = File(dir, "tokens.txt").path,
                numThreads = hilos,
                modelType = "nemo_transducer",
            )
            OfflineRecognizer(null, OfflineRecognizerConfig(modelConfig = modelConfig, decodingMethod = "greedy_search"))
        }
    }

    // Bloque 5: el reconocedor (≈4 s de carga en el móvil) se guarda [REPOSO_MS] tras usarlo, como Gemma: la siguiente
    // transcripción o medición empieza al momento. Los usos van por el turno de ASR (uno a la vez).
    private class Guardado(val modelo: String, val hilos: Int, val rec: OfflineRecognizer)
    private val bloqueo = Any()
    private var guardado: Guardado? = null
    private var ocupado = false
    private var liberador: Job? = null
    private val ambito = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private fun tomar(modelo: String, hilos: Int): OfflineRecognizer {
        synchronized(bloqueo) {
            liberador?.cancel(); liberador = null
            val g = guardado
            if (g != null && !ocupado && g.modelo == modelo && g.hilos == hilos) { ocupado = true; return g.rec }
            if (g != null && !ocupado) { runCatching { g.rec.release() }; guardado = null }
        }
        val r = crear(modelo, hilos)
        synchronized(bloqueo) { if (guardado == null) { guardado = Guardado(modelo, hilos, r); ocupado = true } }
        return r
    }

    private fun devolver(rec: OfflineRecognizer) {
        synchronized(bloqueo) {
            val g = guardado
            if (g == null || g.rec !== rec) { runCatching { rec.release() }; return }
            ocupado = false
            liberador?.cancel()
            liberador = ambito.launch {
                delay(REPOSO_MS)
                synchronized(bloqueo) {
                    if (!ocupado && guardado === g) { runCatching { g.rec.release() }; guardado = null; Log.i(TAG, "Parakeet descargado por reposo") }
                }
            }
        }
    }

    /** Suelta el reconocedor guardado si nadie lo usa (antes de cargar Gemma o al borrar el modelo). */
    fun liberar() {
        synchronized(bloqueo) {
            val g = guardado ?: return
            if (ocupado) return
            liberador?.cancel(); liberador = null
            runCatching { g.rec.release() }; guardado = null
        }
    }

    suspend fun transcribir(
        audio: AudioPcm, opciones: OpcionesAsr, progreso: (Float, String?) -> Unit, alSegmento: (SegmentoAsr) -> Unit,
        alTramo: (Long) -> Unit,
    ): ResultadoAsr {
        if (!modelos.instalado(opciones.modelo)) throw ErrorTranscripcion(MotorWhisperLocal.MODELO_NO_INSTALADO)
        val trabajo = coroutineContext[Job]
        val t0 = System.nanoTime()
        // La carga va a la vez que la lectura y el VAD del primer tramo; fuera del trabajo, para que una cancelación no
        // pierda el reconocedor a medio crear (se devuelve en el finally).
        // Corrección 8: los hilos se eligen con los núcleos que el sistema deja usar ahora (con la pantalla apagada pueden
        // ser menos) y se revisan antes de cada trozo con voz.
        var hilosRec = Cpu.hilosRecomendados(opciones.hilos)
        val cargando = ambito.async { runCatching { tomar(opciones.modelo, hilosRec) } }
        var rec: OfflineRecognizer? = null
        var ultimoCambio = System.nanoTime()
        // El de la carga ya se tomó: en el finally solo se devuelve [rec] (si un cambio de hilos falló, ninguno).
        var deCarga = false
        try {
            val trozos = withContext(Dispatchers.IO) {
                Troceado.trozos(audio.desdeMs, audio.hastaMs) { a, b ->
                    a + Troceado.posicionMasSilenciosa(PreparadorAsr.leer(audio.wav16k, a, b), PreparadorAsr.FRECUENCIA)
                }
            }
            val total = (audio.hastaMs - audio.desdeMs).coerceAtLeast(1)
            val segmentos = ArrayList<SegmentoAsr>()
            var cancelado = false
            coroutineScope {
                // Lectura + VAD del tramo siguiente mientras se transcribe el actual.
                fun preparar(k: Int) = trozos.getOrNull(k)?.let { (a, b) ->
                    async(Dispatchers.Default) {
                        val pcm = PreparadorAsr.leer(audio.wav16k, a, b)
                        pcm to tramosDeVoz(pcm, opciones.vad)
                    }
                }
                var siguiente = preparar(0)
                for ((k, tr) in trozos.withIndex()) {
                    val (inicio, fin) = tr
                    coroutineContext.ensureActive()
                    val (pcm, tramos) = siguiente!!.await()
                    siguiente = preparar(k + 1)
                    val r = rec ?: (cargando.await().getOrNull() ?: throw ErrorTranscripcion(MotorWhisperLocal.MODELO_NO_CARGA)).also {
                        rec = it
                        deCarga = true
                        Log.i(TAG, "Parakeet listo en ${(System.nanoTime() - t0) / 1_000_000} ms")
                    }
                    val tTramo = System.nanoTime()
                    val completo = withContext(Dispatchers.Default) {
                        var actual = r
                        for ((j, t) in tramos.withIndex()) {
                            if (trabajo?.isActive == false) return@withContext false
                            // Corrección 8: si el sistema cambió los núcleos permitidos (pantalla apagada o encendida), el
                            // reconocedor se rehace con los hilos que caben (como mucho una vez por minuto: cuesta ≈3 s).
                            val h = Cpu.hilosRecomendados(opciones.hilos)
                            if (h != hilosRec && System.nanoTime() - ultimoCambio > CAMBIO_MIN_NS) {
                                Log.i(TAG, "Núcleos permitidos ${Cpu.permitidosAhora()}: hilos $hilosRec → $h")
                                devolver(actual)
                                rec = null
                                actual = tomar(opciones.modelo, h)
                                rec = actual
                                hilosRec = h
                                ultimoCambio = System.nanoTime()
                            }
                            val desdeMs = inicio + t.first * 1000L / PreparadorAsr.FRECUENCIA
                            val hastaMs = inicio + t.second * 1000L / PreparadorAsr.FRECUENCIA
                            // Las llamadas a decode también desde núcleos rápidos (el hilo que llama trabaja con los del motor).
                            val trozo = Cpu.enNucleosRapidos(hilosRec, "parakeet trozo", registrar = false) { _ ->
                                transcribirTrozo(actual, pcm.copyOfRange(t.first, t.second), desdeMs, hastaMs, opciones)
                            }
                            for (s in trozo) {
                                segmentos += s
                                alSegmento(s)
                                progreso(((s.finMs - audio.desdeMs).toFloat() / total).coerceIn(0f, 1f), s.texto)
                            }
                            progreso(((hastaMs - audio.desdeMs).toFloat() / total).coerceIn(0f, 1f), null)
                            if (j == tramos.lastIndex) progreso(((fin - audio.desdeMs).toFloat() / total).coerceIn(0f, 1f), null)
                        }
                        true
                    }
                    Log.i(TAG, "Tramo de ${(fin - inicio) / 1000} s (${tramos.size} trozos con voz) en ${(System.nanoTime() - tTramo) / 1_000_000} ms con $hilosRec hilos")
                    if (!completo) { cancelado = true; siguiente?.cancel(); break }
                    coroutineContext.ensureActive()
                    alTramo(fin)
                }
            }
            if (cancelado) return ResultadoAsr(MotorWhisperLocal.ID, opciones.modelo, segmentos, cancelado = true)
            Log.i(TAG, "Parakeet: ${total / 1000} s de audio en ${(System.nanoTime() - t0) / 1_000_000} ms")
            progreso(1f, null)
            return ResultadoAsr(MotorWhisperLocal.ID, opciones.modelo, segmentos)
        } finally {
            withContext(NonCancellable) { (rec ?: if (deCarga) null else cargando.await().getOrNull())?.let { devolver(it) } }
        }
    }

    /** Segundos de audio por segundo de cálculo con [pcm] (para «Rendimiento de voz › Medir ahora»); null si falla. */
    fun medir(modelo: String, pcm: FloatArray, hilos: Int): Float? {
        val rec = runCatching { tomar(modelo, hilos) }.getOrNull() ?: return null
        return try {
            Cpu.enNucleosRapidos(hilos, "parakeet medir") { _ ->
                val t = System.nanoTime()
                val tramos = tramosDeVoz(pcm, true)
                for (tr in tramos) transcribirTrozo(rec, pcm.copyOfRange(tr.first, tr.second), 0, 0, OpcionesAsr(modelo))
                val seg = (System.nanoTime() - t) / 1e9f
                if (seg > 0f) pcm.size / PreparadorAsr.FRECUENCIA.toFloat() / seg else null
            }
        } finally {
            devolver(rec)
        }
    }

    private fun transcribirTrozo(rec: OfflineRecognizer, x: FloatArray, desdeMs: Long, hastaMs: Long, o: OpcionesAsr): List<SegmentoAsr> {
        val ctc = modelos.modelo(o.modelo)?.motor == ModeloWhisper.MOTOR_NEMO_CTC
        val s = rec.createStream()
        val r = try {
            s.acceptWaveform(x, PreparadorAsr.FRECUENCIA)
            rec.decode(s)
            rec.getResult(s)
        } finally {
            s.release()
        }
        var palabras = TextoParakeet.palabras(r.tokens, r.timestamps, r.durations ?: FloatArray(0), desdeMs, hastaMs)
        if (o.quitarMuletillas) palabras = TextoAsr.quitarMuletillas(palabras)
        return TextoParakeet.segmentos(palabras).mapNotNull { ps ->
            var t = TextoAsr.unir(ps)
            if (!o.numerosEnCifras) t = TextoAsr.numerosALetras(t)
            // El FastConformer (corrección 10) no pone mayúscula al empezar la frase (Parakeet sí: no se toca).
            if (ctc && t.firstOrNull()?.isLowerCase() == true) t = t.replaceFirstChar { it.titlecase() }
            if (t.isBlank()) null else SegmentoAsr(ps.first().inicioMs, ps.last().finMs, t, 1f, ps)
        }
    }

    /** Trozos con voz (muestras) del tramo; sin VAD (o si no carga), todo el tramo en trozos de ≤ 25 s. */
    private fun tramosDeVoz(pcm: FloatArray, conVad: Boolean): List<Pair<Int, Int>> {
        val v = DetectorVoz.VENTANA
        val n = pcm.size / v + if (pcm.size % v != 0) 1 else 0
        val rms = FloatArray(n) { k ->
            var s = 0.0; val a = k * v; val b = minOf(pcm.size, a + v)
            for (i in a until b) s += pcm[i] * pcm[i]
            sqrt(s / (b - a).coerceAtLeast(1)).toFloat()
        }
        val detector: DetectorVoz? = if (!conVad) null else runCatching { VadSilero(contexto.assets) }.getOrNull() ?: VadEnergia()
        val probs = try {
            FloatArray(n) { k ->
                if (detector == null) 1f
                else detector.probabilidad(pcm.copyOfRange(k * v, minOf(pcm.size, (k + 1) * v)).let { if (it.size == v) it else it.copyOf(v) })
            }
        } finally {
            detector?.liberar()
        }
        return TextoParakeet.tramos(probs, rms, pcm.size, v, PreparadorAsr.FRECUENCIA)
    }

    private companion object {
        const val TAG = "VozClaraParakeet"
        const val REPOSO_MS = 90_000L
        const val CAMBIO_MIN_NS = 60_000_000_000L
    }
}
