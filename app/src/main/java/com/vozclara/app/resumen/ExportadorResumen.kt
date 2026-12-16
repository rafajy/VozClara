package com.vozclara.app.resumen

import android.content.Context
import android.net.Uri
import com.vozclara.app.datos.bd.Segmento
import com.vozclara.app.exportar.ContenidoExport
import com.vozclara.app.exportar.ExportadorTexto
import com.vozclara.app.exportar.FormatoExport
import com.vozclara.app.exportar.OpcionesExport
import com.vozclara.app.texto.Documento
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Exporta un resumen: MD tal cual; TXT, DOCX y PDF con los exportadores del texto (fase 09), un párrafo por bloque
 * de Markdown y sin la sintaxis de Markdown.
 */
@Singleton
class ExportadorResumen @Inject constructor(
    @ApplicationContext private val contexto: Context,
    private val texto: ExportadorTexto,
) {
    suspend fun aCache(titulo: String, md: String, f: FormatoExport): File = withContext(Dispatchers.IO) {
        val carpeta = File(contexto.cacheDir, ExportadorTexto.CARPETA).apply { mkdirs() }
        val archivo = File(carpeta, ExportadorTexto.nombreArchivo(titulo, f))
        try { archivo.outputStream().use { escribir(titulo, md, f, it) } } catch (e: Exception) { archivo.delete(); throw e }
        archivo
    }

    suspend fun escribir(titulo: String, md: String, f: FormatoExport, uri: Uri) = withContext(Dispatchers.IO) {
        val r = contexto.contentResolver
        val s = (runCatching { r.openOutputStream(uri, "wt") }.getOrNull() ?: r.openOutputStream(uri, "w")) ?: throw IOException("sin salida")
        s.use { escribir(titulo, md, f, it) }
    }

    private fun escribir(titulo: String, md: String, f: FormatoExport, salida: java.io.OutputStream) {
        if (f == FormatoExport.MD) { salida.write("# $titulo\n\n$md\n".toByteArray()); salida.flush(); return }
        texto.escribir(contenido(titulo, md), f, OpcionesExport(conHablantes = false, conTiempos = false), salida)
    }

    companion object {
        val FORMATOS = listOf(FormatoExport.TXT, FormatoExport.MD, FormatoExport.DOCX, FormatoExport.PDF)

        /** Cada bloque del Markdown es un «segmento» separado 10 s del anterior (así cada uno es su propio párrafo). */
        fun contenido(titulo: String, md: String): ContenidoExport {
            val segs = MarkdownResumen.bloques(md).mapIndexed { i, b ->
                Segmento(id = i + 1L, transcripcionId = 0, inicioMs = i * 10_000L, finMs = i * 10_000L + 1, texto = b.textoPlano())
            }
            return ContenidoExport(titulo, "", Documento(segs, emptyList()), "")
        }
    }
}
