package com.vozclara.escritorio.sistema

import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Diálogo del sistema para elegir archivos: el de KDE (kdialog) o GNOME (zenity) si están, que se integran con el
 * escritorio (sitios, recientes, Drive montado…); si no, el de AWT. Bloquea: llamar fuera del hilo de la interfaz.
 */
object SelectorArchivos {
    private fun existe(cmd: String) = System.getenv("PATH").orEmpty().split(File.pathSeparator).any { File(it, cmd).canExecute() }

    fun elegirVarios(titulo: String, extensiones: Set<String>, carpeta: File = File(System.getProperty("user.home"))): List<File> {
        val patrones = extensiones.sorted().joinToString(" ") { "*.$it *.${it.uppercase()}" }
        return when {
            existe("kdialog") -> ejecutar(listOf("kdialog", "--title", titulo, "--getopenfilename", carpeta.path,
                "$patrones|$titulo", "--multiple", "--separate-output"))
            existe("zenity") -> ejecutar(listOf("zenity", "--file-selection", "--multiple", "--separator=\n", "--title=$titulo",
                "--filename=${carpeta.path}/", "--file-filter=$titulo | $patrones"))
            else -> awt(titulo, extensiones, carpeta, multiple = true)
        }
    }

    /** Elegir dónde guardar un archivo (exportar). null si se cancela. */
    fun guardarComo(titulo: String, nombre: String, carpeta: File = File(System.getProperty("user.home"))): File? {
        val inicial = File(carpeta, nombre)
        return when {
            existe("kdialog") -> ejecutar(listOf("kdialog", "--title", titulo, "--getsavefilename", inicial.path)).firstOrNull()
            existe("zenity") -> ejecutar(listOf("zenity", "--file-selection", "--save", "--confirm-overwrite", "--title=$titulo", "--filename=${inicial.path}")).firstOrNull()
            else -> FileDialog(null as Frame?, titulo, FileDialog.SAVE).run {
                directory = carpeta.path; file = nombre; isVisible = true
                if (file == null) null else File(directory, file)
            }
        }
    }

    private fun ejecutar(cmd: List<String>): List<File> = runCatching {
        val p = ProcessBuilder(cmd).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        val salida = p.inputStream.bufferedReader().readText()
        p.waitFor(1, TimeUnit.HOURS)
        if (p.exitValue() != 0) emptyList() else salida.lines().filter { it.isNotBlank() }.map(::File).filter { it.isFile }
    }.getOrDefault(emptyList())

    private fun awt(titulo: String, extensiones: Set<String>, carpeta: File, multiple: Boolean): List<File> =
        FileDialog(null as Frame?, titulo, FileDialog.LOAD).run {
            directory = carpeta.path
            isMultipleMode = multiple
            setFilenameFilter { _, n -> n.substringAfterLast('.', "").lowercase() in extensiones }
            isVisible = true
            files.toList()
        }
}
