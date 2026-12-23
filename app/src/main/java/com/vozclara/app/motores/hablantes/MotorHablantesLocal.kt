package com.vozclara.app.motores.hablantes

import android.content.Context
import com.k2fsa.sherpa.onnx.FastClusteringConfig
import com.k2fsa.sherpa.onnx.OfflineSpeakerDiarization
import com.k2fsa.sherpa.onnx.OfflineSpeakerDiarizationConfig
import com.k2fsa.sherpa.onnx.OfflineSpeakerSegmentationModelConfig
import com.k2fsa.sherpa.onnx.OfflineSpeakerSegmentationPyannoteModelConfig
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig
import com.vozclara.app.motores.asr.AudioPcm
import com.vozclara.app.motores.asr.ErrorTranscripcion
import com.vozclara.app.motores.audio.PreparadorAsr
import com.vozclara.app.motores.modelos.GestorModelos
import com.vozclara.nativo.SegmentadorHablantes
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.coroutineContext

/**
 * Hablantes en el móvil con sherpa-onnx (05_MODELOS_IA.md §2):
 * 1. Segmentación pyannote 3.0 (dentro del APK) por bloques de 5 min: tramos de voz con cambios de hablante. Desde el
 *    bloque 3 solo el modelo de segmentación, en C++ ([SegmentadorHablantes]); si no carga, el diarizador de
 *    sherpa-onnx (su agrupamiento interno muy fino para no unir voces distintas en un mismo tramo).
 * 2. Huella de voz (CAM++, descargable) de cada tramo, en ventanas de como mucho [OpcionesHablantes.ventanaMaxMs].
 * 3. Agrupamiento propio de todas las ventanas del audio ([Agrupador]) y reconocimiento de voces conocidas.
 */
@Singleton
class MotorHablantesLocal @Inject constructor(
    @ApplicationContext private val contexto: Context,
    private val modelos: GestorModelos,
) : MotorHablantes {

    /** true si la huella de voz está descargada. */
    fun disponible(): Boolean = modelos.huella?.let { modelos.instalado(it.id) } == true

    /** Id del modelo de huella actual (las voces conocidas guardan con cuál se calcularon). */
    fun modeloHuella(): String = modelos.huella?.id.orEmpty()

    override suspend fun diarizar(
        audio: AudioPcm, opciones: OpcionesHablantes, conocidas: List<HuellaConocida>, progreso: (Float) -> Unit,
    ): ResultadoHablantes = withContext(Dispatchers.Default) {
        val huella = (opciones.huella?.let { modelos.modelo(it) } ?: modelos.huella)?.takeIf { modelos.instalado(it.id) }
            ?: throw ErrorTranscripcion(HUELLA_NO_INSTALADA)
        // Corrección 14: segmentación elegida (Reverb descargada) o la pyannote 3.0 de la app.
        val archivoSeg = when (opciones.segmentacion) {
            SEGMENTACION_INCLUIDA -> segmentacion()
            null -> modelos.segmentacion?.let { modelos.archivoPrincipal(it) } ?: segmentacion()
            else -> modelos.modelo(opciones.segmentacion)?.takeIf { it.esSegmentacion && modelos.instalado(it.id) }
                ?.let { modelos.archivoPrincipal(it) } ?: throw ErrorTranscripcion(SEGMENTACION_NO_INSTALADA)
        }
        // Bloque 4: las sesiones de ONNX Runtime se crean en núcleos rápidos y con tantos hilos como núcleos permitidos
        // (sus hilos heredan la afinidad del que las crea).
        val (hilos, extractor, segInicial) = com.vozclara.app.motores.asr.Cpu.enNucleosRapidos(opciones.hilos, "hablantes") { h ->
            val config = SpeakerEmbeddingExtractorConfig(modelos.archivo(huella.id).path, h, false, "cpu")
            // La huella primero: carga sherpa-onnx y con ella libonnxruntime.so, que usa también la segmentación en C++.
            val ex = runCatching { SpeakerEmbeddingExtractor(null, config) }.getOrElse { throw ErrorTranscripcion(MODELO_NO_CARGA) }
            // Bloque 3 (H1): solo el modelo de segmentación, en C++. El diarizador de sherpa-onnx calculaba además una
            // huella por ventana de 10 s y hablante local cada segundo (en el PC, el 85 % del tiempo) que aquí no se usa.
            Triple(h, ex, runCatching { SegmentadorHablantes.crear(archivoSeg.path, h) }.getOrDefault(0L))
        }
        val configHuella = SpeakerEmbeddingExtractorConfig(modelos.archivo(huella.id).path, hilos, false, "cpu")
        var segmentador = segInicial
        var diarizador: OfflineSpeakerDiarization? = null
        fun diarizador(): OfflineSpeakerDiarization = diarizador ?: runCatching {
            OfflineSpeakerDiarization(
                null,
                OfflineSpeakerDiarizationConfig(
                    OfflineSpeakerSegmentationModelConfig(
                        OfflineSpeakerSegmentationPyannoteModelConfig(archivoSeg.path, 0.1f), hilos, false, "cpu",
                    ),
                    configHuella, FastClusteringConfig(-1, UMBRAL_SEGMENTACION, false), 0.3f, 0.5f,
                ),
            )
        }.getOrElse { throw ErrorTranscripcion(MODELO_NO_CARGA) }.also { diarizador = it }
        val trabajo = coroutineContext[kotlinx.coroutines.Job]
        val paralelos = hilos.coerceIn(1, 4)
        val configUnHilo = SpeakerEmbeddingExtractorConfig(modelos.archivo(huella.id).path, 1, false, "cpu")
        val libres = java.util.concurrent.LinkedBlockingQueue<SpeakerEmbeddingExtractor>()
        val extra = ArrayList<SpeakerEmbeddingExtractor>()
        var ejecutor: java.util.concurrent.ExecutorService? = null
        try {
            val total = (audio.hastaMs - audio.desdeMs).coerceAtLeast(1)
            val ventanas = ArrayList<Pair<Long, Long>>()
            val vectores = ArrayList<FloatArray?>()
            var bloque = audio.desdeMs
            var nsSegmentar = 0L; var nsHuellas = 0L
            // Bloque 5: todo el cálculo en núcleos rápidos (el hilo que llama también calcula con ONNX Runtime).
            com.vozclara.app.motores.asr.Cpu.enNucleosRapidos(hilos, "hablantes bloques") { _ ->
            while (bloque < audio.hastaMs) {
                trabajo?.ensureActive()
                val tSeg = System.nanoTime()
                val fin = minOf(audio.hastaMs, bloque + BLOQUE_MS)
                val muestras = PreparadorAsr.leer(audio.wav16k, bloque, fin)
                val base = (bloque - audio.desdeMs).toFloat() / total
                val peso = (fin - bloque).toFloat() / total
                // Tramos [inicio, fin) en ms dentro del bloque.
                val propios = if (segmentador != 0L) {
                    // Un fallo del oyente no debe parecer un fallo de la segmentación (el JNI lo borraría y se usaría el respaldo).
                    SegmentadorHablantes.segmentar(segmentador, muestras) { f ->
                        runCatching { progreso(base + peso * 0.4f * f) }; trabajo?.isActive != false
                    }
                        ?.let { p -> (0 until p.size / 2).map { p[2 * it] * 1000 / PreparadorAsr.FRECUENCIA to p[2 * it + 1] * 1000 / PreparadorAsr.FRECUENCIA } }
                } else null
                trabajo?.ensureActive()
                if (segmentador != 0L && propios == null) {
                    // Un solo método por audio: tras un fallo, el diarizador también en los bloques siguientes.
                    android.util.Log.w("VozClaraHablantes", "Segmentación en C++ fallida: se usa el diarizador")
                    SegmentadorHablantes.liberar(segmentador)
                    segmentador = 0L
                }
                val tramos = propios ?: diarizador().process(muestras).sortedBy { it.start }
                    .map { (it.start * 1000).toLong() to (it.end * 1000).toLong() }
                progreso(base + peso * 0.4f)
                val tHuellas = System.nanoTime()
                nsSegmentar += tHuellas - tSeg
                // Ventanas del bloque (ms dentro del bloque) y el tramo al que pertenecen (para el progreso).
                val propiasVentanas = ArrayList<Triple<Long, Long, Int>>()
                for ((n, t) in tramos.withIndex()) {
                    val ini = t.first
                    val dura = t.second - ini
                    if (dura <= 0) continue
                    val partes = ((dura + opciones.ventanaMaxMs - 1) / opciones.ventanaMaxMs).toInt().coerceAtLeast(1)
                    for (k in 0 until partes) propiasVentanas += Triple(ini + dura * k / partes, ini + dura * (k + 1) / partes, n)
                }
                // Bloque 6: las huellas con varios extractores de 1 hilo a la vez (en el PC, CAM++: 4 × 1 hilo 13,6 ms
                // por ventana frente a 23,2 con uno de 4 hilos: los modelos pequeños no aprovechan bien los hilos). Se
                // crean la primera vez que hacen falta; el de `hilos` hilos queda para si no se pudieran crear (juntos
                // serían más hilos que núcleos).
                if (ejecutor == null && extra.isEmpty() && propiasVentanas.size > 1 && paralelos > 1) {
                    for (i in 0 until paralelos) runCatching { SpeakerEmbeddingExtractor(null, configUnHilo) }.getOrNull()?.let { extra += it }
                    libres.addAll(extra)
                    if (extra.size >= 2) ejecutor = java.util.concurrent.Executors.newFixedThreadPool(extra.size) { r ->
                        Thread(r, "VozClaraHuellas").apply { isDaemon = true }
                    }
                }
                val ej = ejecutor
                // Sin ejecutor, cada huella se calcula en el bucle de abajo (con cancelación y progreso entre ventanas).
                val calculos = propiasVentanas.map { (a, b, _) ->
                    if (b - a < VENTANA_MINIMA_MS || ej == null) null
                    else ej.submit<FloatArray?> {
                        if (trabajo?.isActive == false) return@submit null
                        val e = libres.take()
                        try { huellaDe(e, muestras, a, b) } finally { libres.put(e) }
                    }
                }
                for ((i, w) in propiasVentanas.withIndex()) {
                    if (trabajo?.isActive == false) { calculos.forEach { it?.cancel(false) }; trabajo.ensureActive() }
                    ventanas += (bloque + w.first) to (bloque + w.second)
                    vectores += when {
                        w.second - w.first < VENTANA_MINIMA_MS -> null
                        ej == null -> huellaDe(extractor, muestras, w.first, w.second)
                        else -> calculos[i]?.get()
                    }
                    if (i == propiasVentanas.lastIndex || propiasVentanas[i + 1].third != w.third) {
                        progreso(base + peso * (0.4f + 0.6f * (w.third + 1) / tramos.size))
                    }
                }
                nsHuellas += System.nanoTime() - tHuellas
                bloque = fin
            }
            }
            android.util.Log.i(
                "VozClaraHablantes",
                "${(audio.hastaMs - audio.desdeMs) / 1000} s de audio: segmentación ${nsSegmentar / 1_000_000} ms · huellas ${nsHuellas / 1_000_000} ms (${ventanas.size} ventanas)",
            )
            // Corrección 14: cada huella tiene su escala de distancias (los preajustes se ajustaron con CAM++).
            agrupar(ventanas, vectores, opciones.copy(umbral = (opciones.umbral + huella.ajusteUmbral).coerceIn(0.05f, 0.95f)), conocidas)
        } finally {
            // Los extractores se sueltan cuando ningún hilo los usa.
            ejecutor?.let { it.shutdownNow(); it.awaitTermination(30, java.util.concurrent.TimeUnit.SECONDS) }
            extra.forEach { runCatching { it.release() } }
            extractor.release()
            diarizador?.release()
            if (segmentador != 0L) SegmentadorHablantes.liberar(segmentador)
        }
    }

    /** Huella de voz (normalizada) de varios tramos del audio, juntando como mucho [maxMs] de voz. Para registrar voces. */
    suspend fun huellaDeTramos(wav: File, tramos: List<Pair<Long, Long>>, maxMs: Long = 30_000): FloatArray = withContext(Dispatchers.Default) {
        val huella = modelos.huella?.takeIf { modelos.instalado(it.id) } ?: throw ErrorTranscripcion(HUELLA_NO_INSTALADA)
        val extractor = runCatching {
            SpeakerEmbeddingExtractor(null, SpeakerEmbeddingExtractorConfig(modelos.archivo(huella.id).path, 4, false, "cpu"))
        }.getOrElse { throw ErrorTranscripcion(MODELO_NO_CARGA) }
        try {
            val stream = extractor.createStream()
            try {
                var acumulado = 0L
                for ((a, b) in tramos) {
                    if (acumulado >= maxMs) break
                    val hasta = minOf(b, a + (maxMs - acumulado))
                    if (hasta <= a) continue
                    stream.acceptWaveform(PreparadorAsr.leer(wav, a, hasta), PreparadorAsr.FRECUENCIA)
                    acumulado += hasta - a
                }
                stream.inputFinished()
                val v = if (extractor.isReady(stream)) extractor.compute(stream) else null
                Agrupador.normalizar(v ?: throw ErrorTranscripcion(MUESTRA_CORTA))
            } finally {
                stream.release()
            }
        } finally {
            extractor.release()
        }
    }

    private fun huellaDe(extractor: SpeakerEmbeddingExtractor, muestras: FloatArray, desdeMs: Long, hastaMs: Long): FloatArray? {
        val a = (desdeMs * PreparadorAsr.FRECUENCIA / 1000).toInt().coerceIn(0, muestras.size)
        val b = (hastaMs * PreparadorAsr.FRECUENCIA / 1000).toInt().coerceIn(a, muestras.size)
        if (b - a < PreparadorAsr.FRECUENCIA / 4) return null
        val stream = extractor.createStream()
        return try {
            stream.acceptWaveform(muestras.copyOfRange(a, b), PreparadorAsr.FRECUENCIA)
            stream.inputFinished()
            if (extractor.isReady(stream)) Agrupador.normalizar(extractor.compute(stream)) else null
        } finally {
            stream.release()
        }
    }

    /** Copia la segmentación del APK a archivos (sherpa-onnx lee el modelo desde una ruta). */
    @Synchronized
    private fun segmentacion(): File {
        val destino = File(contexto.filesDir, "modelos/hablantes/$SEGMENTACION")
        val tam = runCatching { contexto.assets.openFd("hablantes/$SEGMENTACION").use { it.length } }.getOrDefault(-1L)
        if (destino.isFile && (tam < 0 || destino.length() == tam)) return destino
        destino.parentFile?.mkdirs()
        val temporal = File(destino.path + ".tmp")
        contexto.assets.open("hablantes/$SEGMENTACION").use { e -> temporal.outputStream().use { e.copyTo(it) } }
        destino.delete()
        temporal.renameTo(destino)
        return destino
    }

    companion object {
        const val HUELLA_NO_INSTALADA = "huella_no_instalada"
        const val MODELO_NO_CARGA = "hablantes_no_carga"
        const val MUESTRA_CORTA = "muestra_corta"
        const val SEGMENTACION_NO_INSTALADA = "segmentacion_no_instalada"
        /** Corrección 14: id de la segmentación pyannote 3.0 incluida en la app (para el laboratorio y las listas). */
        const val SEGMENTACION_INCLUIDA = "pyannote-3.0"
        const val SEGMENTACION = "segmentacion_pyannote3_int8.onnx"
        private const val BLOQUE_MS = 5 * 60_000L
        private const val UMBRAL_SEGMENTACION = 0.2f
        private const val VENTANA_MINIMA_MS = 400L

        /**
         * Agrupa las ventanas (lógica pura, con tests): las que tienen huella se agrupan; las demás toman el grupo de la
         * ventana con huella más cercana en el tiempo. Después, voces conocidas.
         */
        fun agrupar(
            ventanas: List<Pair<Long, Long>>, vectores: List<FloatArray?>, opciones: OpcionesHablantes, conocidas: List<HuellaConocida>,
        ): ResultadoHablantes {
            val conHuella = vectores.indices.filter { vectores[it] != null }
            if (conHuella.isEmpty()) {
                return ResultadoHablantes(
                    ventanas.map { TurnoHablante(it.first, it.second, 0) },
                    if (ventanas.isEmpty()) emptyList() else listOf(HablanteDetectado(0, FloatArray(0), null)),
                )
            }
            val etiquetas = Agrupador.agrupar(conHuella.map { vectores[it]!! }, opciones.umbral, opciones.numFijo, opciones.minimo, opciones.maximo)
            val grupo = IntArray(ventanas.size) { -1 }
            for ((k, i) in conHuella.withIndex()) grupo[i] = etiquetas[k]
            for (i in ventanas.indices) if (grupo[i] < 0) {
                val centro = (ventanas[i].first + ventanas[i].second) / 2
                val cerca = conHuella.minBy { j -> kotlin.math.abs((ventanas[j].first + ventanas[j].second) / 2 - centro) }
                grupo[i] = grupo[cerca]
            }
            var numGrupos = (etiquetas.maxOrNull() ?: 0) + 1
            fun centroides() = (0 until numGrupos).map { g -> Agrupador.centroide(conHuella.filter { grupo[it] == g }.map { vectores[it]!! }) }
            // Grupos «fantasma» (muy poca voz en total): se unen al grupo más parecido, de menor a mayor.
            while (opciones.grupoMinimoMs > 0 && numGrupos > maxOf(1, opciones.minimo ?: 1)) {
                val voz = LongArray(numGrupos)
                for (i in ventanas.indices) voz[grupo[i]] += ventanas[i].second - ventanas[i].first
                val menor = voz.indices.minBy { voz[it] }
                if (voz[menor] >= opciones.grupoMinimoMs) break
                val c = centroides()
                val destino = c.indices.filter { it != menor }.maxBy { Agrupador.similitud(c[menor], c[it]) }
                for (i in grupo.indices) grupo[i] = when {
                    grupo[i] == menor -> if (destino > menor) destino - 1 else destino
                    grupo[i] > menor -> grupo[i] - 1
                    else -> grupo[i]
                }
                numGrupos--
            }
            val centroides = centroides()
            val emparejadas = if (opciones.reconocerConocidas) Agrupador.emparejar(centroides, conocidas.map { it.id to it.huella }) else emptyMap()
            return ResultadoHablantes(
                turnos = ventanas.indices.map { TurnoHablante(ventanas[it].first, ventanas[it].second, grupo[it]) },
                hablantes = centroides.mapIndexed { g, c -> HablanteDetectado(g, c, emparejadas[g]) },
            )
        }
    }
}
