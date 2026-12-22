package com.vozclara.app.motores.asr.vivo

import ai.moonshine.voice.JNI
import com.vozclara.app.motores.asr.MotorWhisperLocal
import com.vozclara.app.motores.asr.TextoParakeet
import java.io.File

/**
 * Transcripción en vivo con Moonshine en streaming (tiny o small en español, corrección 11), con la librería nativa de
 * Moonshine AI (AAR recortada, scripts/preparar_moonshine.sh). Como la librería de Python: el audio se añade al flujo y
 * cada [intervalo] (o lo que tardó el último pase, si es más) se pide la transcripción; cada línea completa es una frase.
 * Las palabras se reparten en la línea (sin tiempos por palabra).
 */
class MotorVivoMoonshine(
    private val carpeta: File,
    /** `JNI.MOONSHINE_MODEL_ARCH_TINY_STREAMING` o `..._SMALL_STREAMING`. */
    private val arquitectura: Int,
    config: ConfigVivo,
    repaso: RepasoVivo?,
) : MotorVivoFrases(config, repaso, "moonshine") {
    private var transcriptor = -1
    private var flujo = -1
    private var tiempoFlujo = 0.0
    private var ultimaActualizacion = 0.0
    private var ultimoPase = 0.0
    private val emitidas = HashSet<Long>()

    override val maxHilos: Int = 4

    /** Segundos de audio entre pases, según la latencia. */
    private val intervalo: Double get() = when (config.latencia) {
        LatenciaVivo.BAJA -> 0.5
        LatenciaVivo.NORMAL -> 1.0
        LatenciaVivo.ESTABLE -> 1.5
    }

    override fun cargar(hilos: Int) {
        // La carga de libmoonshine-jni la hacía la clase Transcriber del AAR, que no incluimos (c27: UnsatisfiedLinkError).
        JNI.ensureLibraryLoaded()
        val h = JNI.moonshineLoadTranscriberFromFiles(carpeta.path, arquitectura, emptyArray<Any>())
        if (h < 0) throw IllegalStateException(MotorWhisperLocal.MODELO_NO_CARGA)
        transcriptor = h
        val f = JNI.moonshineCreateStream(h, 0)
        if (f < 0) throw IllegalStateException(MotorWhisperLocal.MODELO_NO_CARGA)
        flujo = f
        JNI.moonshineStartStream(h, f)
    }

    override fun alimentar(b: FloatArray) {
        if (transcriptor < 0 || flujo < 0) return
        val e = JNI.moonshineAddAudioToStream(transcriptor, flujo, b, DetectorVoz.FRECUENCIA, 0)
        if (e < 0) throw IllegalStateException(MotorWhisperLocal.FALLO_MOTOR)
        tiempoFlujo += b.size.toDouble() / DetectorVoz.FRECUENCIA
        // Cada pase debe cubrir al menos lo que tardó el anterior (si no, el retraso crece), con un tope de 4 intervalos.
        val necesario = minOf(maxOf(intervalo, ultimoPase), intervalo * 4)
        if (tiempoFlujo - ultimaActualizacion >= necesario) {
            pase()
            ultimaActualizacion = tiempoFlujo
        }
    }

    override fun acabar() {
        if (transcriptor < 0 || flujo < 0) return
        JNI.moonshineStopStream(transcriptor, flujo)
        pase(final = true)
    }

    override fun liberarModelo() {
        if (transcriptor >= 0 && flujo >= 0) runCatching { JNI.moonshineFreeStream(transcriptor, flujo) }
        if (transcriptor >= 0) runCatching { JNI.moonshineFreeTranscriber(transcriptor) }
        flujo = -1; transcriptor = -1
    }

    private fun pase(final: Boolean = false) {
        val t0 = System.nanoTime()
        val tr = JNI.moonshineTranscribeStream(transcriptor, flujo, 0) ?: return
        ultimoPase = (System.nanoTime() - t0) / 1e9
        var provisional = ""
        for (l in tr.lines.orEmpty()) {
            val texto = l.text?.trim().orEmpty()
            if (l.isComplete || final) {
                if (!emitidas.add(l.id)) continue
                val ini = (l.startTime * 1000).toLong()
                val fin = ((l.startTime + l.duration) * 1000).toLong()
                frase(texto, TextoParakeet.palabrasRepartidas(texto, ini, fin), ini, fin)
            } else provisional = texto
        }
        parcial(provisional)
    }

    companion object {
        /** Arquitectura según el id del modelo del catálogo («…small…» o «…tiny…»). */
        fun arquitectura(id: String): Int =
            if ("small" in id) JNI.MOONSHINE_MODEL_ARCH_SMALL_STREAMING else JNI.MOONSHINE_MODEL_ARCH_TINY_STREAMING
    }
}
