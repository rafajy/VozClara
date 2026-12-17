package com.vozclara.app.motores.asr

import android.content.Context
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import com.vozclara.app.motores.asr.vivo.DetectorVoz
import com.vozclara.app.motores.asr.vivo.VadEnergia
import com.vozclara.app.motores.asr.vivo.VadSilero
import com.vozclara.app.motores.audio.PreparadorAsr
import com.vozclara.app.motores.modelos.GestorModelos
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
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
    private fun crear(modelo: String, hilosPedidos: Int): OfflineRecognizer {
        val dir = modelos.archivo(modelo)
        return Cpu.enNucleosRapidos(hilosPedidos, "parakeet") { hilos ->
            OfflineRecognizer(
                null,
                OfflineRecognizerConfig(
                    modelConfig = OfflineModelConfig(
                        transducer = OfflineTransducerModelConfig(
                            encoder = File(dir, "encoder.int8.onnx").path,
                            decoder = File(dir, "decoder.int8.onnx").path,
                            joiner = File(dir, "joiner.int8.onnx").path,
                        ),
                        tokens = File(dir, "tokens.txt").path,
                        numThreads = hilos,
                        modelType = "nemo_transducer",
                    ),
                    decodingMethod = "greedy_search",
                ),
            )
        }
    }

    suspend fun transcribir(
        audio: AudioPcm, opciones: OpcionesAsr, progreso: (Float, String?) -> Unit, alSegmento: (SegmentoAsr) -> Unit,
        alTramo: (Long) -> Unit,
    ): ResultadoAsr {
        if (!modelos.instalado(opciones.modelo)) throw ErrorTranscripcion(MotorWhisperLocal.MODELO_NO_INSTALADO)
        val rec = withContext(NonCancellable + Dispatchers.Default) { runCatching { crear(opciones.modelo, opciones.hilos) }.getOrNull() }
            ?: throw ErrorTranscripcion(MotorWhisperLocal.MODELO_NO_CARGA)
        val trabajo = coroutineContext[Job]
        try {
            val trozos = Troceado.trozos(audio.desdeMs, audio.hastaMs) { a, b ->
                a + Troceado.posicionMasSilenciosa(PreparadorAsr.leer(audio.wav16k, a, b), PreparadorAsr.FRECUENCIA)
            }
            val total = (audio.hastaMs - audio.desdeMs).coerceAtLeast(1)
            val segmentos = ArrayList<SegmentoAsr>()
            for ((inicio, fin) in trozos) {
                coroutineContext.ensureActive()
                val pcm = withContext(Dispatchers.IO) { PreparadorAsr.leer(audio.wav16k, inicio, fin) }
                val tramos = withContext(Dispatchers.Default) { tramosDeVoz(pcm, opciones.vad) }
                val completo = withContext(Dispatchers.Default) {
                    // Las llamadas a decode también desde núcleos rápidos (el hilo que llama trabaja con los del motor).
                    Cpu.enNucleosRapidos(opciones.hilos, "parakeet tramo") { _ ->
                        for ((k, t) in tramos.withIndex()) {
                            if (trabajo?.isActive == false) return@enNucleosRapidos false
                            val desdeMs = inicio + t.first * 1000L / PreparadorAsr.FRECUENCIA
                            val hastaMs = inicio + t.second * 1000L / PreparadorAsr.FRECUENCIA
                            for (s in transcribirTrozo(rec, pcm.copyOfRange(t.first, t.second), desdeMs, hastaMs, opciones)) {
                                segmentos += s
                                alSegmento(s)
                                progreso(((s.finMs - audio.desdeMs).toFloat() / total).coerceIn(0f, 1f), s.texto)
                            }
                            progreso(((hastaMs - audio.desdeMs).toFloat() / total).coerceIn(0f, 1f), null)
                            if (k == tramos.lastIndex) progreso(((fin - audio.desdeMs).toFloat() / total).coerceIn(0f, 1f), null)
                        }
                        true
                    }
                }
                if (!completo) return ResultadoAsr(MotorWhisperLocal.ID, opciones.modelo, segmentos, cancelado = true)
                coroutineContext.ensureActive()
                alTramo(fin)
            }
            progreso(1f, null)
            return ResultadoAsr(MotorWhisperLocal.ID, opciones.modelo, segmentos)
        } finally {
            withContext(NonCancellable) { runCatching { rec.release() } }
        }
    }

    /** Segundos de audio por segundo de cálculo con [pcm] (para «Rendimiento de voz › Medir ahora»); null si falla. */
    fun medir(modelo: String, pcm: FloatArray, hilos: Int): Float? {
        val rec = runCatching { crear(modelo, hilos) }.getOrNull() ?: return null
        return try {
            Cpu.enNucleosRapidos(hilos, "parakeet medir") { _ ->
                val t = System.nanoTime()
                val tramos = tramosDeVoz(pcm, true)
                for (tr in tramos) transcribirTrozo(rec, pcm.copyOfRange(tr.first, tr.second), 0, 0, OpcionesAsr(modelo))
                val seg = (System.nanoTime() - t) / 1e9f
                if (seg > 0f) pcm.size / PreparadorAsr.FRECUENCIA.toFloat() / seg else null
            }
        } finally {
            rec.release()
        }
    }

    private fun transcribirTrozo(rec: OfflineRecognizer, x: FloatArray, desdeMs: Long, hastaMs: Long, o: OpcionesAsr): List<SegmentoAsr> {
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
}
