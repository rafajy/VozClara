package com.vozclara.app.motores.modelos

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.workDataOf
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/** Estado de un modelo local en este móvil. */
sealed interface EstadoModelo {
    data object NoDescargado : EstadoModelo
    data class EnCola(val parcialBytes: Long) : EstadoModelo
    data class Descargando(val leidos: Long, val total: Long) : EstadoModelo {
        val fraccion: Float get() = if (total > 0) (leidos.toFloat() / total).coerceIn(0f, 1f) else 0f
    }
    data object Verificando : EstadoModelo
    data object Descargado : EstadoModelo
    data class Error(val mensaje: String) : EstadoModelo
}

/**
 * Catálogo, descarga (WorkManager, con reanudación y SHA-256) y borrado de modelos Whisper y de huella de voz.
 * Los modelos viven en `files/modelos/whisper/<id>.bin`; la descarga parcial en `<id>.bin.parcial`.
 */
@Singleton
class GestorModelos @Inject constructor(
    @ApplicationContext private val contexto: Context,
    private val global: com.vozclara.app.comun.EstadoGlobal,
) {
    val catalogo: Catalogo by lazy { CatalogoModelos.leer(contexto) }
    private val alcance = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val trabajo by lazy { WorkManager.getInstance(contexto) }

    /**
     * Modelo Silero (ggml, 0,9 MB, en assets) para el VAD de whisper.cpp: se copia una vez fuera del APK porque whisper
     * lo abre por ruta. null si no se puede copiar (entonces se transcribe sin VAD).
     */
    fun vadWhisper(): File? = synchronized(this) {
        runCatching {
            val destino = File(contexto.noBackupFilesDir, VAD_WHISPER)
            // El nombre lleva la versión del modelo y la copia es atómica (tmp + renombrar): si existe, está completo.
            if (!destino.exists()) {
                destino.parentFile?.mkdirs()
                val tmp = File(destino.path + ".tmp")
                contexto.assets.open(VAD_WHISPER).use { i -> tmp.outputStream().use { o -> i.copyTo(o) } }
                if (!tmp.renameTo(destino)) { tmp.delete(); return@runCatching null }
            }
            destino
        }.getOrNull()
    }

    /** Cambia cada vez que se añade o borra un archivo de modelo. */
    private val versionArchivos = MutableStateFlow(0)

    val estados: StateFlow<Map<String, EstadoModelo>> by lazy {
        combine(versionArchivos, trabajo.getWorkInfosByTagFlow(ETIQUETA)) { _, infos -> calcular(infos) }
            .stateIn(alcance, SharingStarted.Eagerly, calcular(emptyList()))
    }

    fun carpeta(): File = File(contexto.filesDir, "modelos/whisper").apply { mkdirs() }
    /** Los modelos de lenguaje llevan la extensión `.litertlm` (LiteRT-LM la usa para reconocer el formato). */
    private fun extension(id: String) = if (catalogo.llm.any { it.id == id }) "litertlm" else "bin"
    /** Archivo del modelo; en los de varios archivos (Parakeet), su carpeta. */
    fun archivo(id: String): File = if (modelo(id)?.multiarchivo == true) File(carpeta(), id) else File(carpeta(), "$id.${extension(id)}")
    fun parcial(id: String): File = File(carpeta(), "$id.${extension(id)}.parcial")
    /** Carpeta temporal donde se descomprime un paquete antes de darlo por instalado. */
    fun descomprimiendo(id: String): File = File(carpeta(), "$id.tmp")
    /** Un archivo de un modelo de varios archivos y su descarga parcial. */
    fun archivoDe(id: String, nombre: String): File = File(archivo(id), nombre)
    fun parcialDe(id: String, nombre: String): File = File(archivo(id), "$nombre.parcial")

    /** Bytes ya descargados (también los parciales), para reanudar y mostrar el progreso. */
    fun bytesDescargados(id: String): Long {
        val m = modelo(id) ?: return 0L
        if (m.paquete != null) return if (instalado(id)) m.bytes else parcial(id).length()
        if (!m.multiarchivo) return parcial(id).length()
        return m.archivos.sumOf { a -> archivoDe(id, a.nombre).takeIf { it.isFile && it.length() == a.bytes }?.length() ?: parcialDe(id, a.nombre).length() }
    }
    fun modelo(id: String): ModeloWhisper? = catalogo.todos.firstOrNull { it.id == id }

    /** Huella de voz para hablantes (null si el catálogo no trae ninguna). */
    val huella: ModeloWhisper? get() =
        global.ajustes.value?.transcripcion?.hablantes?.huella?.let { modelo(it) }
            ?.takeIf { it in catalogo.hablantes && !it.esSegmentacion && instalado(it.id) }
            ?: CatalogoModelos.huellaPredeterminada(catalogo)

    /** Corrección 14: segmentación de hablantes elegida y descargada (null = la pyannote 3.0 incluida en la app). */
    val segmentacion: ModeloWhisper? get() =
        global.ajustes.value?.transcripcion?.hablantes?.segmentacion?.let { modelo(it) }?.takeIf { it.esSegmentacion && instalado(it.id) }

    /** Archivo ONNX de un modelo de paquete (segmentación Reverb): [ModeloWhisper.archivoPrincipal] dentro de su carpeta. */
    fun archivoPrincipal(m: ModeloWhisper): File = if (m.archivoPrincipal.isBlank()) archivo(m.id) else File(archivo(m.id), m.archivoPrincipal)

    /** Un modelo está instalado si su archivo existe y mide lo que dice el catálogo. */
    fun instalado(id: String): Boolean {
        val m = modelo(id) ?: return false
        if (m.paquete != null) return File(archivo(id), MARCA_PAQUETE).isFile
        if (m.multiarchivo) return m.archivos.all { a -> archivoDe(id, a.nombre).let { it.isFile && it.length() == a.bytes } }
        val f = archivo(id)
        return f.isFile && f.length() == m.bytes
    }

    fun instalados(): List<ModeloWhisper> = catalogo.whisper.filter { instalado(it.id) }

    /** Modelos Whisper instalados (el texto en vivo y la medición del vivo solo usan whisper.cpp). */
    fun instaladosWhisper(): List<ModeloWhisper> = instalados().filter { it.esWhisper }

    /** Modelos locales que sirven para el vivo: los de streaming (Kroko, corrección 10) y los de whisper. */
    fun instaladosVivo(): List<ModeloWhisper> = catalogo.vivo.filter { instalado(it.id) } + instaladosWhisper()

    /** Ocupación en disco de los modelos instalados y parciales. */
    fun bytesOcupados(): Long = carpeta().walkTopDown().filter { it.isFile }.sumOf { it.length() }

    fun refrescar() { versionArchivos.value++ }

    fun descargar(id: String) {
        val m = modelo(id) ?: return
        val peticion = OneTimeWorkRequestBuilder<DescargaModeloWorker>()
            .setInputData(workDataOf(DescargaModeloWorker.CLAVE_ID to m.id))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(com.vozclara.app.trabajos.Condiciones.redDescargas()).setRequiresStorageNotLow(true).build())
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .addTag(ETIQUETA).addTag(etiquetaDe(m.id))
            .build()
        trabajo.enqueueUniqueWork(nombreTrabajo(m.id), ExistingWorkPolicy.KEEP, peticion)
    }

    /** Cancela la descarga; la parte ya descargada se conserva para reanudar. */
    fun cancelar(id: String) { trabajo.cancelUniqueWork(nombreTrabajo(id)) }

    suspend fun borrar(id: String) = withContext(Dispatchers.IO) {
        cancelar(id)
        archivo(id).deleteRecursively(); parcial(id).delete(); descomprimiendo(id).deleteRecursively()
        refrescar()
    }

    private fun calcular(infos: List<WorkInfo>): Map<String, EstadoModelo> = catalogo.todos.associate { m ->
        val info = infos.filter { etiquetaDe(m.id) in it.tags }.maxByOrNull { if (it.state.isFinished) 0 else 1 }
        val estado: EstadoModelo = when {
            info != null && info.state == WorkInfo.State.RUNNING -> {
                val p = info.progress
                if (p.getBoolean(DescargaModeloWorker.CLAVE_VERIFICANDO, false)) EstadoModelo.Verificando
                else EstadoModelo.Descargando(p.getLong(DescargaModeloWorker.CLAVE_LEIDOS, bytesDescargados(m.id)), m.bytes)
            }
            info != null && (info.state == WorkInfo.State.ENQUEUED || info.state == WorkInfo.State.BLOCKED) ->
                EstadoModelo.EnCola(bytesDescargados(m.id))
            instalado(m.id) -> EstadoModelo.Descargado
            info != null && info.state == WorkInfo.State.FAILED ->
                EstadoModelo.Error(info.outputData.getString(DescargaModeloWorker.CLAVE_ERROR).orEmpty())
            else -> EstadoModelo.NoDescargado
        }
        m.id to estado
    }

    companion object {
        const val ETIQUETA = "descarga_modelo"
        const val VAD_WHISPER = "vad/ggml-silero-v6.2.0.bin"
        /** Archivo que marca un paquete descomprimido entero (corrección 11). */
        const val MARCA_PAQUETE = ".instalado"
        fun etiquetaDe(id: String) = "modelo:$id"
        fun nombreTrabajo(id: String) = "descarga_$id"
    }
}
