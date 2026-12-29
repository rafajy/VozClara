package com.vozclara.escritorio.sistema

import android.content.Intent
import android.net.Uri
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.io.File

/**
 * Lo que en Android abriría otra app (Context.startActivity), hecho a la manera del PC:
 * - Ver un enlace o archivo: con la app predeterminada del escritorio (xdg-open).
 * - Compartir archivos: se abre su carpeta en el gestor de archivos (y se avisa); compartir texto: se copia al portapapeles.
 * - Ajustes del sistema Android: no aplican en el PC (no se hace nada).
 */
object AccionesEscritorio {
    /** Aviso breve en la ventana (lo fija la interfaz). */
    @Volatile var avisar: (String) -> Unit = {}

    /** Borrar todos los datos de la app y cerrarla (lo fija Main). */
    @Volatile var borrarTodo: () -> Unit = {}

    fun abrir(intent: Intent) {
        val i = if (intent.action == Intent.ACTION_CHOOSER) (intent.extra(Intent.EXTRA_INTENT) as? Intent ?: return) else intent
        when (i.action) {
            Intent.ACTION_VIEW -> i.data?.let { abrirUri(it) }
            Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE -> compartir(i)
            else -> Unit
        }
    }

    fun abrirUri(uri: Uri) { xdgOpen(uri.archivo()?.path ?: uri.toString()) }

    private fun compartir(i: Intent) {
        @Suppress("UNCHECKED_CAST")
        val uris: List<Uri> = buildList {
            (i.extra(Intent.EXTRA_STREAM) as? Uri)?.let(::add)
            (i.extra(Intent.EXTRA_STREAM) as? List<Uri>)?.let(::addAll)
            i.clipData?.let { c -> for (k in 0 until c.itemCount) c.getItemAt(k).uri?.let { if (it !in this) add(it) } }
        }
        val archivos = uris.mapNotNull { it.archivo() }.filter { it.exists() }
        if (archivos.isNotEmpty()) {
            xdgOpen(archivos.first().parentFile.path)
            return
        }
        val texto = i.getStringExtra(Intent.EXTRA_TEXT) ?: return
        runCatching { Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(texto), null) }
    }

    fun xdgOpen(destino: String) {
        runCatching {
            ProcessBuilder("xdg-open", destino).redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD).start()
        }
    }

    /** Carpeta de un archivo, para mostrarlo. */
    fun mostrarEnCarpeta(f: File) = xdgOpen((if (f.isDirectory) f else f.parentFile).path)
}
