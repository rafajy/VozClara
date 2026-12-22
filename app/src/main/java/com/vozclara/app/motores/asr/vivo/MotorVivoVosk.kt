package com.vozclara.app.motores.asr.vivo

import com.vozclara.app.motores.asr.PalabraAsr
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.vosk.Model
import org.vosk.Recognizer
import java.io.File

/**
 * Transcripción en vivo con Vosk (Kaldi, corrección 11): `vosk-model-small-es-0.42` (40 MB) o `vosk-model-es-0.42`
 * (1,4 GB, con reevaluación). Vosk da el texto en minúsculas y sin puntuación: se pone la mayúscula inicial; el repaso
 * con Parakeet (si está) lo deja puntuado.
 */
class MotorVivoVosk(
    private val carpeta: File,
    config: ConfigVivo,
    repaso: RepasoVivo?,
) : MotorVivoFrases(config, repaso, "vosk") {
    private var modelo: Model? = null
    private var reconocedor: Recognizer? = null
    private var corto = ShortArray(0)

    override val maxHilos: Int = 1

    override fun cargar(hilos: Int) {
        val m = Model(carpeta.path)
        modelo = m
        reconocedor = Recognizer(m, DetectorVoz.FRECUENCIA.toFloat()).apply {
            setWords(true)
            // Inicio sin voz, pausa que cierra la frase y frase máxima (s), como las reglas del modelo de sherpa.
            runCatching { setEndpointerDelays(5f, silencioFin(), 20f) }
        }
    }

    override fun alimentar(b: FloatArray) {
        val r = reconocedor ?: return
        if (corto.size < b.size) corto = ShortArray(b.size)
        for (i in b.indices) corto[i] = (b[i].coerceIn(-1f, 1f) * 32767f).toInt().toShort()
        if (r.acceptWaveForm(corto, b.size)) resultado(r.result)
        else parcial(texto(r.partialResult, "partial"))
    }

    override fun acabar() {
        reconocedor?.let { resultado(it.finalResult) }
    }

    override fun liberarModelo() {
        reconocedor?.close(); reconocedor = null
        modelo?.close(); modelo = null
    }

    private fun resultado(json: String) {
        val o = runCatching { Json.parseToJsonElement(json).jsonObject }.getOrNull() ?: return
        val palabras = palabras(o)
        val t = texto(json, "text")
        val finMs = procesadas * 1000 / DetectorVoz.FRECUENCIA
        frase(mayuscula(t), palabras, palabras.firstOrNull()?.inicioMs ?: finMs, maxOf(palabras.lastOrNull()?.finMs ?: finMs, finMs))
    }

    companion object {
        fun texto(json: String, clave: String): String =
            runCatching { Json.parseToJsonElement(json).jsonObject[clave]?.jsonPrimitive?.content }.getOrNull().orEmpty()

        /** Palabras con tiempos (s desde el inicio del reconocedor) del resultado de Vosk. */
        fun palabras(o: JsonObject): List<PalabraAsr> {
            val lista = runCatching { o["result"]?.jsonArray }.getOrNull() ?: return emptyList()
            val res = ArrayList<PalabraAsr>()
            for ((k, e) in lista.withIndex()) {
                val p = e.jsonObject
                val w = p["word"]?.jsonPrimitive?.content ?: continue
                val ini = ((p["start"]?.jsonPrimitive?.doubleOrNull ?: 0.0) * 1000).toLong()
                val fin = ((p["end"]?.jsonPrimitive?.doubleOrNull ?: 0.0) * 1000).toLong()
                val conf = p["conf"]?.jsonPrimitive?.floatOrNull ?: 1f
                res += PalabraAsr(if (k == 0) " ${mayuscula(w)}" else " $w", ini, fin, conf)
            }
            return res
        }

        fun mayuscula(t: String): String = t.trim().replaceFirstChar { it.titlecase() }
    }
}
