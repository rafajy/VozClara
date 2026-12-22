package com.vozclara.app.motores.asr.vivo

import android.content.Context
import android.os.Process
import android.util.Log
import com.vozclara.app.datos.archivos.ArchivosAudio
import com.vozclara.app.datos.bd.Audio
import com.vozclara.app.motores.audio.PreparadorAsr
import com.vozclara.app.motores.modelos.GestorModelos
import com.vozclara.nativo.OyenteWhisper
import com.vozclara.nativo.Whisper
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Laboratorio (depuración): mide whisper **aislado** (sin grabar a la vez) con los mismos parámetros que el texto en
 * vivo, para separar si la lentitud del vivo es del propio whisper, del número de hilos o de la competencia con la
 * grabación y el VAD (corrección pendiente de las fases 07/11). Escribe cada medida en logcat (`VozClaraVivo`).
 */
@Singleton
class MedidorVivo @Inject constructor(
    @ApplicationContext private val contexto: Context,
    private val modelos: GestorModelos,
    private val archivos: ArchivosAudio,
) {
    /** Devuelve un informe de una línea por medida, o null si no hay modelo pequeño instalado. */
    suspend fun medir(audio: Audio): String? = withContext(Dispatchers.Default) {
        val modelo = modelos.catalogo.whisper.filter { it.esWhisper }.sortedBy { it.bytes }.firstOrNull { modelos.instalado(it.id) } ?: return@withContext null
        val wav = File(archivos.carpeta(audio.id), ArchivosAudio.NOMBRE_PCM16K)
        if (!wav.isFile) PreparadorAsr.preparar(contexto, archivos.absoluta(audio.rutaOriginal), wav, {}, { false })
        val lineas = ArrayList<String>()
        fun anotar(s: String) { Log.d(TAG, "Medida: $s"); lineas += s }
        Process.setThreadPriority(Process.THREAD_PRIORITY_DISPLAY)
        val t0 = System.currentTimeMillis()
        val ctx = com.vozclara.app.motores.asr.cargarWhisper(modelos.archivo(modelo.id).path)
        if (ctx == 0L) return@withContext "No se pudo cargar ${modelo.id}"
        anotar("${modelo.id}: carga ${System.currentTimeMillis() - t0} ms · ${Whisper.infoSistema().take(160)}")
        try {
            val oyente = object : OyenteWhisper {
                override fun progreso(porcentaje: Int) {}
                override fun segmento(
                    inicioMs: Long, finMs: Long, texto: ByteArray, bytesFichas: ByteArray, finesFichas: IntArray,
                    iniciosFichaMs: LongArray, finesFichaMs: LongArray, probFichas: FloatArray,
                ) {}
            }
            for (segundos in listOf(2, 6)) {
                val pcm = PreparadorAsr.leer(wav, 0, segundos * 1000L)
                    .let { it.copyOf(it.size + DetectorVoz.FRECUENCIA * MotorVivoLocal.RELLENO_MS / 1000) }
                for (hilos in listOf(1, 2, 4)) {
                    val audioCtx = MotorVivoLocal.audioCtx(pcm.size)
                    val t = System.currentTimeMillis()
                    val r = Whisper.transcribir(ctx, pcm, hilos, 1, 0f, 0.6f, "", 0, audioCtx, true, oyente)
                    anotar("$segundos s · $hilos hilos · audio_ctx $audioCtx → ${System.currentTimeMillis() - t} ms (r=$r)")
                }
            }
            // Fase 13: lo que el vivo hace distinto de la medida aislada. Prompt de estilo + texto anterior (como en el
            // vivo) y codificador completo (latencia «Estable»), con 4 hilos y 2 s de audio.
            val pcm2 = PreparadorAsr.leer(wav, 0, 2_000L).let { it.copyOf(it.size + DetectorVoz.FRECUENCIA * MotorVivoLocal.RELLENO_MS / 1000) }
            val prompt = com.vozclara.app.motores.asr.Prompt.inicial("") + " " + "y entonces dijimos que la reunión sería el martes por la mañana para revisar los presupuestos del próximo trimestre con todo el equipo".take(MotorVivoLocal.CONTEXTO_CARACTERES)
            for ((nombre, ctxAudio, p) in listOf(Triple("con prompt", MotorVivoLocal.audioCtx(pcm2.size), prompt), Triple("codificador completo", 0, ""))) {
                val t = System.currentTimeMillis()
                val r = Whisper.transcribir(ctx, pcm2, 4, 1, 0f, 0.6f, p, 0, ctxAudio, true, oyente)
                anotar("2 s · 4 hilos · $nombre → ${System.currentTimeMillis() - t} ms (r=$r)")
            }
        } finally {
            Whisper.liberar(ctx)
        }
        lineas.joinToString("\n")
    }

    private companion object { const val TAG = "VozClaraVivo" }
}
