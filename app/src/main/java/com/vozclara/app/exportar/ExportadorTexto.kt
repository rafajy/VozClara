package com.vozclara.app.exportar

import android.content.Context
import android.net.Uri
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.OutputStream
import javax.inject.Inject
import javax.inject.Singleton

/** Escribe el texto exportado en la caché (para compartir) o en un archivo elegido por el usuario. */
@Singleton
class ExportadorTexto @Inject constructor(@ApplicationContext private val contexto: Context) {
    fun escribir(c: ContenidoExport, formato: FormatoExport, o: OpcionesExport, salida: OutputStream) {
        when (formato) {
            FormatoExport.TXT -> salida.write(Exportadores.txt(c, o).toByteArray())
            FormatoExport.MD -> salida.write(Exportadores.md(c, o).toByteArray())
            FormatoExport.SRT -> salida.write(Exportadores.srt(c, o).toByteArray())
            FormatoExport.VTT -> salida.write(Exportadores.vtt(c, o).toByteArray())
            FormatoExport.DOCX -> Exportadores.docx(c, o, salida)
            FormatoExport.PDF -> EscritorPdf.escribir(c, o, salida)
        }
        salida.flush()
    }

    /** Escribe en `cache/exportes/` (se vacía cada vez) y devuelve el archivo, para compartirlo con FileProvider. */
    suspend fun aCache(c: ContenidoExport, formato: FormatoExport, o: OpcionesExport): File = withContext(Dispatchers.IO) {
        val carpeta = File(contexto.cacheDir, CARPETA).apply { mkdirs() }
        // Solo se borran los de hace más de un día: la app que recibió el último puede leerlo tarde.
        val limite = System.currentTimeMillis() - 24 * 3_600_000L
        carpeta.listFiles()?.filter { it.lastModified() < limite }?.forEach { it.delete() }
        val archivo = File(carpeta, nombreArchivo(c.titulo, formato))
        try {
            archivo.outputStream().use { escribir(c, formato, o, it) }
        } catch (e: Exception) {
            archivo.delete(); throw e
        }
        archivo
    }

    /** Escribe en [uri] (selector «Guardar como» del sistema). */
    suspend fun escribir(c: ContenidoExport, formato: FormatoExport, o: OpcionesExport, uri: Uri) = withContext(Dispatchers.IO) {
        // «wt» trunca el archivo; algunos proveedores (p. ej. Drive) solo aceptan «w».
        val r = contexto.contentResolver
        val s = (runCatching { r.openOutputStream(uri, "wt") }.getOrNull() ?: r.openOutputStream(uri, "w")) ?: throw IOException("sin salida")
        s.use { escribir(c, formato, o, it) }
    }

    /** Exporta los 6 formatos a [carpeta] (prueba de Laboratorio en depuración). */
    suspend fun todos(c: ContenidoExport, o: OpcionesExport, carpeta: File): List<File> = withContext(Dispatchers.IO) {
        carpeta.mkdirs()
        FormatoExport.entries.map { f -> File(carpeta, nombreArchivo(c.titulo, f)).also { a -> a.outputStream().use { escribir(c, f, o, it) } } }
    }

    companion object {
        const val CARPETA = "exportes"

        /** Nombre de archivo seguro a partir del nombre del audio. */
        fun nombreArchivo(titulo: String, formato: FormatoExport): String {
            val base = titulo.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").trim().trim('.').take(80).ifEmpty { "VozClara" }
            return "$base.${formato.extension}"
        }
    }
}
