package com.vozclara.app.captura.importacion

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import com.vozclara.app.comun.EstadoGlobal
import com.vozclara.app.datos.archivos.ArchivosAudio
import com.vozclara.app.datos.bd.Audio
import com.vozclara.app.datos.bd.AudioDao
import com.vozclara.app.datos.bd.OrigenAudio
import com.vozclara.app.motores.audio.AnalizadorAudio
import com.vozclara.app.motores.audio.DecodificadorAudio
import com.vozclara.app.motores.audio.FuenteMedia
import com.vozclara.app.motores.audio.Recorte
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

data class EstadoImportacion(
    val activa: Boolean = false,
    val total: Int = 0,
    val hechos: Int = 0,
    val actual: String = "",
    val importados: Int = 0,
    /** Nombres de los archivos que no se pudieron importar. */
    val errores: List<String> = emptyList(),
    val terminada: Boolean = false,
)

/**
 * Importa audios y vídeos (selector del sistema o «Compartir con VozClara»): copia al almacenamiento interno,
 * extrae el audio de los vídeos, recorta si se pide, calcula duración exacta y onda, y lo añade a Gestión.
 * Va en un ámbito de aplicación para que siga aunque se cambie de pantalla.
 */
@Singleton
class ImportadorAudios @Inject constructor(
    @ApplicationContext private val contexto: Context,
    private val archivos: ArchivosAudio,
    private val audioDao: AudioDao,
    private val global: EstadoGlobal,
    private val flujo: dagger.Lazy<com.vozclara.app.trabajos.FlujoAutomatico>,
) {
    private val ambito = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val cerrojo = Mutex()
    private val _estado = MutableStateFlow(EstadoImportacion())
    val estado: StateFlow<EstadoImportacion> = _estado.asStateFlow()

    fun importar(uris: List<Uri>, origen: OrigenAudio, recorte: Recorte?) {
        ambito.launch {
            cerrojo.withLock {
                _estado.value = EstadoImportacion(activa = true, total = uris.size)
                var ultimo: Long? = null
                uris.forEachIndexed { i, uri ->
                    val (nombre, extension) = nombreYExtension(uri)
                    _estado.update { it.copy(hechos = i, actual = nombre) }
                    val id = try {
                        importarUno(uri, nombre, extension, origen, recorte)
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        null
                    }
                    if (id != null) {
                        ultimo = id; _estado.update { it.copy(importados = it.importados + 1) }
                        // Ajustes generales › «Acción tras grabar o importar».
                        runCatching { flujo.get().trasNuevoAudio(id) }
                    }
                    else _estado.update { it.copy(errores = it.errores + "$nombre.$extension") }
                }
                ultimo?.let { global.cambiarAudioActivo(it) }
                _estado.update { it.copy(activa = false, hechos = uris.size, actual = "", terminada = true) }
            }
        }
    }

    fun limpiarResultado() { if (!_estado.value.activa) _estado.value = EstadoImportacion() }

    private suspend fun importarUno(uri: Uri, nombre: String, extension: String, origen: OrigenAudio, recorte: Recorte?): Long {
        val tmp = archivos.carpetaTemporal(ArchivosAudio.PREFIJO_IMPORTACION)
        try {
            val entrada = File(tmp, "entrada.$extension")
            contexto.contentResolver.openInputStream(uri)?.use { i -> entrada.outputStream().use { o -> i.copyTo(o, 1 shl 16) } }
                ?: error("No se puede abrir")
            val esVideo = DecodificadorAudio.abrir(contexto, FuenteMedia.Archivo(entrada)).let { p -> p.tieneVideo.also { p.extractor.release() } }
            var original = when {
                esVideo -> AnalizadorAudio.extraerDeVideo(contexto, entrada, tmp)
                else -> File(tmp, "original.$extension").also { entrada.renameTo(it) }
            }
            if (esVideo) entrada.delete()
            if (recorte != null && !recorte.vacio) {
                val recortado = File(tmp, "recortado.wav")
                AnalizadorAudio.aWav(contexto, original, recortado, recorte)
                original.delete()
                original = File(tmp, "original.wav").also { recortado.renameTo(it) }
            }
            val info = AnalizadorAudio.analizar(contexto, original, File(tmp, ArchivosAudio.NOMBRE_ONDA))
            val id = audioDao.insertar(
                Audio(
                    nombre = nombre, rutaOriginal = "", duracionMs = info.duracionMs, formato = info.formato,
                    frecuencia = info.frecuencia, canales = info.canales, tamanoBytes = original.length(), origen = origen,
                ),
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

    /** Nombre visible sin extensión y extensión (del nombre o, si no tiene, del tipo MIME). */
    private fun nombreYExtension(uri: Uri): Pair<String, String> {
        val visible = runCatching {
            contexto.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/') ?: "audio"
        val ext = visible.substringAfterLast('.', "").lowercase().takeIf { it.isNotEmpty() && it.length <= 5 }
            ?: contexto.contentResolver.getType(uri)?.let { MimeTypeMap.getSingleton().getExtensionFromMimeType(it) }
            ?: "bin"
        val base = if (visible.contains('.')) visible.substringBeforeLast('.') else visible
        return base.ifBlank { "audio" } to ext
    }
}
