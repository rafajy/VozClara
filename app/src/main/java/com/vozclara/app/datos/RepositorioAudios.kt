package com.vozclara.app.datos

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import androidx.room.withTransaction
import com.vozclara.app.datos.archivos.ArchivosAudio
import com.vozclara.app.datos.bd.Audio
import com.vozclara.app.datos.bd.AudioDao
import com.vozclara.app.datos.bd.AudioEtiqueta
import com.vozclara.app.datos.bd.BaseDatos
import com.vozclara.app.datos.bd.Etiqueta
import com.vozclara.app.datos.bd.GestionDao
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/** Espacio ocupado por los audios (carpetas completas: original, onda y, más adelante, versiones tratadas). */
data class EspacioOcupado(val totalBytes: Long, val papeleraBytes: Long)

/**
 * Operaciones de Gestión de audios sobre base de datos y archivos: papelera, borrado definitivo,
 * duplicar, renombrar, favoritos, etiquetas, espacio ocupado, exportar y compartir.
 */
@Singleton
class RepositorioAudios @Inject constructor(
    @ApplicationContext private val contexto: Context,
    private val bd: BaseDatos,
    private val audios: AudioDao,
    private val gestion: GestionDao,
    private val marcadores: com.vozclara.app.datos.bd.MarcadorDao,
    private val archivos: ArchivosAudio,
) {
    suspend fun aPapelera(ids: Collection<Long>) = gestion.moverAPapelera(ids.toList(), System.currentTimeMillis())

    suspend fun restaurar(ids: Collection<Long>) = gestion.restaurar(ids.toList())

    suspend fun cambiarFavorito(ids: Collection<Long>, valor: Boolean) = gestion.cambiarFavorito(ids.toList(), valor)

    suspend fun renombrar(id: Long, nombre: String) {
        val limpio = nombre.trim()
        if (limpio.isNotEmpty()) audios.renombrar(id, limpio)
    }

    /** Borra para siempre: filas (y por cascada marcadores, etiquetas…) y la carpeta del audio. */
    suspend fun borrarDefinitivo(ids: Collection<Long>) = withContext(Dispatchers.IO) {
        if (ids.isEmpty()) return@withContext
        val transcripciones = runCatching { bd.transcripcionDao().idsDeAudios(ids.toList()) }.getOrDefault(emptyList())
        gestion.borrarDefinitivo(ids.toList())
        // Las notas parciales de sus resúmenes (contenido del audio: no se dejan hasta que caduquen).
        transcripciones.forEach { com.vozclara.app.resumen.ParcialesGuardados.deTranscripcion(contexto.filesDir, it).borrar() }
        val cacheTratamiento = File(contexto.cacheDir, "tratamiento")
        ids.forEach {
            archivos.carpeta(it).deleteRecursively()
            // Su punto de control del tratamiento (puede ocupar varios GB).
            com.vozclara.app.tratamiento.MotorTratamiento.borrarRender(cacheTratamiento, it)
        }
    }

    suspend fun vaciarPapelera() = borrarDefinitivo(gestion.enPapelera().map { it.id })

    /** Borra los audios que llevan en la papelera más de [dias] días. Devuelve cuántos se borraron. */
    suspend fun purgarPapelera(dias: Int): Int {
        val limite = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(dias.toLong())
        val caducados = gestion.caducadosEnPapelera(limite).map { it.id }
        borrarDefinitivo(caducados)
        return caducados.size
    }

    /** Duplica el audio (copia su carpeta) con el nombre [nombreCopia]. Devuelve el id nuevo. */
    suspend fun duplicar(id: Long, nombreCopia: String): Long? = withContext(Dispatchers.IO) {
        val a = audios.obtener(id) ?: return@withContext null
        val nuevoId = audios.insertar(a.copy(id = 0, nombre = nombreCopia, creadoEn = System.currentTimeMillis(), favorito = false, enPapelera = false, borradoEn = null))
        val destino = archivos.carpeta(nuevoId)
        runCatching {
            archivos.carpeta(id).copyRecursively(destino, overwrite = true)
            val original = File(destino, File(a.rutaOriginal).name)
            audios.cambiarRuta(nuevoId, archivos.relativa(original))
            val etiquetas = gestion.etiquetasDe(id)
            if (etiquetas.isNotEmpty()) gestion.asignar(etiquetas.map { AudioEtiqueta(nuevoId, it) })
            val marcas = gestion.marcadoresDe(id)
            if (marcas.isNotEmpty()) marcadores.insertar(marcas.map { it.copy(id = 0, audioId = nuevoId) })
        }.onFailure {
            gestion.borrarDefinitivo(listOf(nuevoId))
            destino.deleteRecursively()
            throw it
        }
        nuevoId
    }

    // ── Etiquetas ──

    /** Crea la etiqueta (o reutiliza una con el mismo nombre) y se la pone a [ids]. */
    suspend fun crearYAsignar(nombre: String, ids: Collection<Long>): Long? {
        val limpio = nombre.trim()
        if (limpio.isEmpty()) return null
        val id = bd.withTransaction {
            gestion.etiquetaPorNombre(limpio)?.id ?: gestion.insertarEtiqueta(Etiqueta(nombre = limpio))
        }
        asignar(id, ids)
        return id
    }

    suspend fun asignar(etiquetaId: Long, ids: Collection<Long>) = gestion.asignar(ids.map { AudioEtiqueta(it, etiquetaId) })

    suspend fun quitar(etiquetaId: Long, ids: Collection<Long>) = gestion.quitar(etiquetaId, ids.toList())

    suspend fun borrarEtiqueta(id: Long) = gestion.borrarEtiqueta(id)

    // ── Espacio, exportar y compartir ──

    suspend fun espacio(enPapelera: Collection<Long>): EspacioOcupado = withContext(Dispatchers.IO) {
        val raiz = File(archivos.raiz, "audios")
        // Sin las carpetas temporales (grabaciones e importaciones en curso, que empiezan por punto).
        val total = raiz.listFiles().orEmpty().filter { it.isDirectory && !it.name.startsWith(".") }
            .sumOf { d -> d.walkTopDown().filter { it.isFile }.sumOf { it.length() } }
        val papelera = enPapelera.sumOf { id -> archivos.carpeta(id).walkTopDown().filter { it.isFile }.sumOf { it.length() } }
        EspacioOcupado(total, papelera)
    }

    fun archivoOriginal(a: Audio): File = archivos.absoluta(a.rutaOriginal)

    /** URI de FileProvider para compartir el audio original con otras apps. */
    fun uriCompartir(a: Audio): Uri = FileProvider.getUriForFile(contexto, "${contexto.packageName}.archivos", archivoOriginal(a))

    fun mime(a: Audio): String =
        MimeTypeMap.getSingleton().getMimeTypeFromExtension(archivoOriginal(a).extension.lowercase()) ?: "audio/*"

    /** Copia los audios originales a la carpeta [arbol] elegida con el selector del sistema. Devuelve cuántos se copiaron. */
    suspend fun exportar(ids: Collection<Long>, arbol: Uri): Int = withContext(Dispatchers.IO) {
        val resolver = contexto.contentResolver
        val carpeta = DocumentsContract.buildDocumentUriUsingTree(arbol, DocumentsContract.getTreeDocumentId(arbol))
        var hechos = 0
        gestion.obtenerVarios(ids.toList()).forEach { a ->
            val origen = archivoOriginal(a)
            var destino: Uri? = null
            try {
                destino = DocumentsContract.createDocument(resolver, carpeta, mime(a), nombreArchivo(a.nombre, origen.extension)) ?: error("sin destino")
                (resolver.openOutputStream(destino) ?: error("sin salida")).use { salida -> origen.inputStream().use { it.copyTo(salida) } }
                hechos++
            } catch (e: Exception) {
                // No deja archivos vacíos o a medias en la carpeta de destino.
                destino?.let { d -> runCatching { DocumentsContract.deleteDocument(resolver, d) } }
            }
        }
        hechos
    }

    // ── Laboratorio (solo depuración) ──

    /**
     * Crea 12 copias del audio más reciente, una por cada combinación coherente de estados simulados
     * (con hablantes implica transcrito), con favoritos y etiquetas alternos. Devuelve false si no hay audio.
     */
    suspend fun crearDatosPrueba(): Boolean {
        val base = gestion.recientes(1).firstOrNull() ?: return false
        val combinaciones = (0 until 16).filter { m -> !(m and 4 != 0 && m and 2 == 0) }
        val trabajo = crearYAsignar("Trabajo", emptyList()) ?: return false
        val clase = crearYAsignar("Clase", emptyList()) ?: return false
        val estados = mutableListOf<com.vozclara.app.datos.bd.EstadoSimulado>()
        combinaciones.forEachIndexed { i, m ->
            val letras = buildString {
                append(if (m and 1 != 0) "Tr" else "--"); append(' ')
                append(if (m and 2 != 0) "Tx" else "--"); append(' ')
                append(if (m and 4 != 0) "Hb" else "--"); append(' ')
                append(if (m and 8 != 0) "Rs" else "--")
            }
            val id = duplicar(base.id, "Prueba %02d · %s".format(i + 1, letras)) ?: return false
            estados += com.vozclara.app.datos.bd.EstadoSimulado(id, m and 1 != 0, m and 2 != 0, m and 4 != 0, m and 8 != 0)
            if (i % 3 == 0) gestion.cambiarFavorito(listOf(id), true)
            gestion.asignar(listOf(AudioEtiqueta(id, if (i % 2 == 0) trabajo else clase)))
        }
        gestion.guardarSimulado(estados)
        return true
    }

    suspend fun quitarEstadosSimulados() = gestion.borrarSimulados()

    companion object {
        /** Nombre de archivo seguro a partir del nombre del audio. */
        fun nombreArchivo(nombre: String, extension: String): String {
            val base = nombre.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").trim().take(100).ifEmpty { "audio" }
            return if (extension.isEmpty()) base else "$base.$extension"
        }
    }
}
