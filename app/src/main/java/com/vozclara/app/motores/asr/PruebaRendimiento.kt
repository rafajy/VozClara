package com.vozclara.app.motores.asr

import android.content.Context
import com.vozclara.app.comun.EstadoGlobal
import com.vozclara.app.datos.ajustes.MedicionVoz
import com.vozclara.app.datos.archivos.ArchivosAudio
import com.vozclara.app.datos.bd.Audio
import com.vozclara.app.datos.bd.AudioDao
import com.vozclara.app.motores.audio.PreparadorAsr
import com.vozclara.app.motores.modelos.GestorModelos
import com.vozclara.app.motores.modelos.ModeloWhisper
import com.vozclara.app.trabajos.ColaTrabajos
import com.vozclara.nativo.Nativo
import com.vozclara.nativo.OyenteWhisper
import com.vozclara.nativo.Whisper
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.coroutineContext

/**
 * Ajustes › Rendimiento de voz: transcribe los primeros segundos de un audio con cada modelo Whisper instalado y mide
 * la velocidad (× tiempo real) en este móvil. Espera su turno con las transcripciones (un modelo grande a la vez).
 */
@Singleton
class PruebaRendimiento @Inject constructor(
    @ApplicationContext private val contexto: Context,
    private val modelos: GestorModelos,
    private val archivos: ArchivosAudio,
    private val audios: AudioDao,
    private val global: EstadoGlobal,
    private val cola: ColaTrabajos,
    private val parakeet: MotorParakeetLocal,
) {
    /** Audio de muestra: el activo o, si no hay, el más reciente. */
    private suspend fun muestra(): Audio? {
        global.ajustes.value?.audioActivoId?.let { id -> audios.obtener(id)?.takeIf { !it.enPapelera }?.let { return it } }
        return audios.todos().filter { !it.enPapelera && it.duracionMs >= 3_000 }.maxByOrNull { it.creadoEn }
    }

    /**
     * Mide cada modelo instalado. [alProgreso]: (modelo, fracción total). Devuelve las mediciones, o null si no hay
     * audio de muestra o modelos instalados.
     */
    suspend fun medir(alProgreso: (ModeloWhisper?, Float) -> Unit): List<MedicionVoz>? = withContext(Dispatchers.Default) {
        if (!Nativo.disponible()) return@withContext null
        val lista = modelos.catalogo.whisper.filter { modelos.instalado(it.id) }.sortedBy { it.bytes }
        val audio = muestra() ?: return@withContext null
        if (lista.isEmpty()) return@withContext null
        val completo = File(archivos.carpeta(audio.id), ArchivosAudio.NOMBRE_PCM16K)
        alProgreso(null, 0f)
        // Si el audio aún no está preparado, solo se decodifican los primeros segundos (antes, el audio entero: con uno
        // de 55 min, más de 90 s en «Preparando el audio de muestra…»).
        val wav = if (completo.isFile) completo else File(contexto.cacheDir, "muestra_medicion.wav").also {
            PreparadorAsr.preparar(contexto, archivos.absoluta(audio.rutaOriginal), it, {}, { false }, MUESTRA_MS)
        }
        val hastaMs = minOf(audio.duracionMs, MUESTRA_MS)
        val pcm = PreparadorAsr.leer(wav, 0, hastaMs)
        val segundosAudio = pcm.size / 16_000f
        val hilos = global.ajustes.value?.transcripcion?.hilos?.takeIf { it > 0 } ?: Cpu.nucleosGrandes()
        val oyente = object : OyenteWhisper {
            override fun progreso(porcentaje: Int) {}
            override fun segmento(
                inicioMs: Long, finMs: Long, texto: ByteArray, bytesFichas: ByteArray, finesFichas: IntArray,
                iniciosFichaMs: LongArray, finesFichaMs: LongArray, probFichas: FloatArray,
            ) {}
        }
        val resultado = ArrayList<MedicionVoz>()
        lista.forEachIndexed { i, m ->
            coroutineContext.ensureActive()
            alProgreso(m, i.toFloat() / lista.size)
            cola.turnoAsr.withLock {
                if (!m.esWhisper) {
                    parakeet.medir(m.id, pcm, hilos)?.let { v ->
                        val med = MedicionVoz(m.id, System.currentTimeMillis(), v, hilos)
                        resultado += med
                        global.anadirMedicion(med)
                    }
                    return@withLock
                }
                val ctx = com.vozclara.app.motores.asr.cargarWhisper(modelos.archivo(m.id).path)
                if (ctx != 0L) try {
                    val t = System.nanoTime()
                    // Haz 3: lo mismo que «Equilibrado», para que la medida se parezca a una transcripción normal.
                    val r = Cpu.enNucleosRapidos(hilos, "medir ${m.id}") { h -> Whisper.transcribir(ctx, pcm, h, 3, 0f, 0.6f, "", 0, 0, true, oyente) }
                    val seg = (System.nanoTime() - t) / 1e9f
                    if (r == 0 && seg > 0f) {
                        val med = MedicionVoz(m.id, System.currentTimeMillis(), segundosAudio / seg, hilos)
                        resultado += med
                        global.anadirMedicion(med)
                    }
                } finally {
                    Whisper.liberar(ctx)
                }
            }
        }
        alProgreso(null, 1f)
        resultado
    }

    companion object {
        const val MUESTRA_MS = 20_000L
        /** Velocidad mínima para recomendar un modelo: 1 h de audio en menos de 40 min. */
        const val VELOCIDAD_MINIMA = 1.5f

        /** El más preciso que vaya al menos a [VELOCIDAD_MINIMA]; si ninguno, el más rápido. */
        fun recomendar(mediciones: List<MedicionVoz>, catalogo: List<ModeloWhisper>): ModeloWhisper? {
            // Corrección 8: con la velocidad que se espera en un trabajo largo (las reales si las hay), no la de la prueba.
            val v = catalogo.associate { it.id to EstimacionTiempo.velocidadMedida(it.id, mediciones) }
            val medidos = catalogo.filter { v[it.id] != null }
            if (medidos.isEmpty()) return null
            return medidos.filter { v.getValue(it.id)!! >= VELOCIDAD_MINIMA }
                .maxWithOrNull(compareBy<ModeloWhisper> { it.precision }.thenBy { v.getValue(it.id)!! })
                ?: medidos.maxBy { v.getValue(it.id)!! }
        }
    }
}
