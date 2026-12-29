package com.vozclara.escritorio.captura

import com.vozclara.app.datos.bd.Audio
import com.vozclara.app.datos.bd.AudioDao
import com.vozclara.app.datos.bd.OrigenAudio
import com.vozclara.app.motores.audio.AnalizadorAudio
import com.vozclara.app.motores.audio.Recorte
import com.vozclara.escritorio.audio.Ffmpeg
import com.vozclara.escritorio.datos.ArchivosEscritorio
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

data class EstadoImportacion(
    val activa: Boolean = false, val total: Int = 0, val hechos: Int = 0, val actual: String = "",
    val importados: Int = 0, val errores: List<String> = emptyList(), val terminada: Boolean = false,
)

/**
 * Importa audios y vídeos (como ImportadorAudios de Android): copia a una carpeta temporal, extrae el audio de los
 * vídeos, recorta si se pide, analiza (duración exacta y onda), crea el registro y mueve todo a `audios/<id>`.
 * Las importaciones van en cola (una tanda detrás de otra).
 */
class ImportadorEscritorio(
    private val audioDao: AudioDao,
    private val archivos: ArchivosEscritorio,
    private val ambito: CoroutineScope,
    private val alImportar: suspend (ultimoId: Long) -> Unit,
    /** Acción automática con cada audio importado (Ajustes › Generales: mejorar, transcribir o «Hacerlo todo»). */
    private val trasImportar: suspend (id: Long) -> Unit = {},
) {
    private val _estado = MutableStateFlow(EstadoImportacion())
    val estado: StateFlow<EstadoImportacion> = _estado
    private val cerrojo = Mutex()

    fun importar(ficheros: List<File>, recorte: Recorte? = null, origen: OrigenAudio = OrigenAudio.IMPORTADO) {
        if (ficheros.isEmpty()) return
        ambito.launch(Dispatchers.IO) {
            cerrojo.withLock {
                _estado.value = EstadoImportacion(activa = true, total = ficheros.size)
                var ultimo: Long? = null
                ficheros.forEachIndexed { i, f ->
                    _estado.update { it.copy(hechos = i, actual = f.name) }
                    val id = try {
                        importarUno(f, recorte, origen)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        System.err.println("VozClara: no se pudo importar ${f.name}: ${e.message}")
                        null
                    }
                    if (id != null) {
                        ultimo = id; _estado.update { it.copy(importados = it.importados + 1) }
                        runCatching { trasImportar(id) }
                    }
                    else _estado.update { it.copy(errores = it.errores + f.name) }
                }
                ultimo?.let { alImportar(it) }
                _estado.update { it.copy(activa = false, hechos = ficheros.size, actual = "", terminada = true) }
            }
        }
    }

    fun limpiarResultado() { if (!_estado.value.activa) _estado.value = EstadoImportacion() }

    suspend fun importarUno(origenArchivo: File, recorte: Recorte?, origen: OrigenAudio): Long {
        val tmp = archivos.carpetaTemporal(ArchivosEscritorio.PREFIJO_IMPORTACION)
        try {
            val (nombre, extension) = nombreYExtension(origenArchivo)
            val entrada = File(tmp, "entrada.$extension")
            origenArchivo.inputStream().use { i -> entrada.outputStream().use { o -> i.copyTo(o, 1 shl 16) } }
            val esVideo = Ffmpeg.probar(entrada).tieneVideo
            var original = if (esVideo) AnalizadorAudio.extraerDeVideo(null, entrada, tmp) else File(tmp, "original.$extension").also { entrada.renameTo(it) }
            if (esVideo) entrada.delete()
            if (recorte != null && !recorte.vacio) {
                val recortado = File(tmp, "recortado.wav")
                AnalizadorAudio.aWav(null, original, recortado, recorte)
                original.delete()
                original = File(tmp, "original.wav").also { recortado.renameTo(it) }
            }
            val info = AnalizadorAudio.analizar(null, original, File(tmp, ArchivosEscritorio.NOMBRE_ONDA))
            val id = audioDao.insertar(
                Audio(nombre = nombre, rutaOriginal = "", duracionMs = info.duracionMs, formato = info.formato,
                    frecuencia = info.frecuencia, canales = info.canales, tamanoBytes = original.length(), origen = origen),
            )
            try {
                audioDao.cambiarRuta(id, archivos.consolidar(tmp, id, original.name))
            } catch (e: Exception) {
                audioDao.borrarDefinitivo(id); throw e
            }
            return id
        } finally {
            if (tmp.exists()) tmp.deleteRecursively()
        }
    }

    companion object {
        /** Extensiones que se ofrecen en el selector y se aceptan al arrastrar (ffmpeg lee muchas más). */
        val EXTENSIONES = setOf("mp3", "m4a", "aac", "wav", "flac", "ogg", "oga", "opus", "amr", "3gp", "3ga", "wma",
            "webm", "mp4", "mkv", "mov", "avi", "m4v", "aiff", "aif", "caf", "mka")

        fun nombreYExtension(f: File): Pair<String, String> {
            val ext = f.name.substringAfterLast('.', "").lowercase().takeIf { it.isNotEmpty() && it.length <= 5 } ?: "bin"
            val base = if (f.name.contains('.')) f.name.substringBeforeLast('.') else f.name
            return base.ifBlank { "audio" } to ext
        }
    }
}
