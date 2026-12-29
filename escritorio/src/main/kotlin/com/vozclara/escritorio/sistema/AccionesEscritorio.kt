package com.vozclara.escritorio.sistema

import com.vozclara.escritorio.recursos.Res
import com.vozclara.escritorio.recursos.esc_compartir_carpeta
import com.vozclara.escritorio.recursos.esc_compartir_copiado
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
        // En el PC «Compartir» abre la carpeta del archivo (para arrastrarlo al correo, a un chat…) o copia el texto.
        if (archivos.isNotEmpty()) {
            if (mostrarSeleccionados(archivos) || xdgOpen(archivos.first().parentFile.path)) avisar(texto(Res.string.esc_compartir_carpeta))
            return
        }
        val texto = i.getStringExtra(Intent.EXTRA_TEXT) ?: return
        runCatching { Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(texto), null) }
            .onSuccess { avisar(texto(Res.string.esc_compartir_copiado)) }
    }

    private fun texto(r: org.jetbrains.compose.resources.StringResource): String =
        kotlinx.coroutines.runBlocking { org.jetbrains.compose.resources.getString(r) }

    /** Abre [destino] con la aplicación del sistema; false si no se pudo lanzar xdg-open. */
    fun xdgOpen(destino: String): Boolean = runCatching {
        ProcessBuilder("xdg-open", destino).redirectOutput(ProcessBuilder.Redirect.DISCARD)
            .redirectError(ProcessBuilder.Redirect.DISCARD).start()
    }.isSuccess

    /**
     * Abre el gestor de archivos con [archivos] seleccionados (interfaz org.freedesktop.FileManager1, que entienden
     * Dolphin, Nautilus, Nemo y Thunar). false si no hay gestor que la atienda en 5 s.
     */
    fun mostrarSeleccionados(archivos: List<File>): Boolean = runCatching {
        val uris = archivos.joinToString(",") { "file://" + it.absoluteFile.toURI().rawPath }
        val p = ProcessBuilder(
            "dbus-send", "--session", "--print-reply", "--dest=org.freedesktop.FileManager1", "--type=method_call",
            "/org/freedesktop/FileManager1", "org.freedesktop.FileManager1.ShowItems", "array:string:$uris", "string:",
        ).redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        p.waitFor(5, java.util.concurrent.TimeUnit.SECONDS) && p.exitValue() == 0
    }.getOrDefault(false)

    /** Carpeta de un archivo, para mostrarlo. */
    fun mostrarEnCarpeta(f: File) { if (f.isDirectory || !mostrarSeleccionados(listOf(f))) xdgOpen((if (f.isDirectory) f else f.parentFile).path) }
}
