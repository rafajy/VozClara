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

    /** Última carpeta donde se guardó (exportar): la siguiente vez el diálogo empieza ahí. */
    @Volatile private var ultimaCarpeta: File? = null

    /**
     * Elegir dónde guardar un archivo (exportar). null si se cancela. El diálogo filtra por la extensión de [nombre] y,
     * si el usuario la borra, se vuelve a poner.
     */
    fun guardarComo(titulo: String, nombre: String, carpeta: File = ultimaCarpeta?.takeIf { it.isDirectory } ?: File(System.getProperty("user.home"))): File? {
        val inicial = File(carpeta, nombre)
        val ext = nombre.substringAfterLast('.', "").takeIf { it.isNotEmpty() && it.length <= 5 && it.all(Char::isLetterOrDigit) }
        val elegido = when {
            existe("kdialog") -> ejecutar(listOfNotNull("kdialog", "--title", titulo, "--getsavefilename", inicial.path,
                ext?.let { "*.$it|${it.uppercase()}" }), existentes = false).firstOrNull()
            existe("zenity") -> ejecutar(listOfNotNull("zenity", "--file-selection", "--save", "--confirm-overwrite", "--modal", "--title=$titulo",
                "--filename=${inicial.path}", ext?.let { "--file-filter=${it.uppercase()} | *.$it" }), existentes = false).firstOrNull()
            else -> FileDialog(null as Frame?, titulo, FileDialog.SAVE).run {
                directory = carpeta.path; file = nombre; isVisible = true
                if (file == null) null else File(directory, file)
            }
        } ?: return null
        val final = if (ext != null && !elegido.name.endsWith(".$ext", ignoreCase = true)) File(elegido.path + ".$ext") else elegido
        ultimaCarpeta = final.parentFile
        return final
    }

    /** Elegir una carpeta. null si se cancela. */
    fun elegirCarpeta(titulo: String, carpeta: File = File(System.getProperty("user.home"))): File? = when {
        existe("kdialog") -> ejecutar(listOf("kdialog", "--title", titulo, "--getexistingdirectory", carpeta.path), carpetas = true).firstOrNull()
        existe("zenity") -> ejecutar(listOf("zenity", "--file-selection", "--directory", "--title=$titulo", "--filename=${carpeta.path}/"), carpetas = true).firstOrNull()
        else -> javax.swing.JFileChooser(carpeta).run {
            dialogTitle = titulo; fileSelectionMode = javax.swing.JFileChooser.DIRECTORIES_ONLY
            if (showOpenDialog(null) == javax.swing.JFileChooser.APPROVE_OPTION) selectedFile else null
        }
    }

    /** Elegir un archivo (sin [extensiones]: cualquiera). */
    fun elegirUno(titulo: String, extensiones: Set<String>, carpeta: File = File(System.getProperty("user.home"))): File? {
        val patrones = if (extensiones.isEmpty()) "*" else extensiones.sorted().joinToString(" ") { "*.$it *.${it.uppercase()}" }
        return when {
            existe("kdialog") -> ejecutar(listOf("kdialog", "--title", titulo, "--getopenfilename", carpeta.path, "$patrones|$titulo")).firstOrNull()
            existe("zenity") -> ejecutar(listOf("zenity", "--file-selection", "--title=$titulo", "--filename=${carpeta.path}/", "--file-filter=$titulo | $patrones")).firstOrNull()
            else -> awt(titulo, extensiones, carpeta, multiple = false).firstOrNull()
        }
    }

    /**
     * [existentes]: solo archivos que existen (abrir); al guardar el archivo aún no existe. [carpetas]: el resultado
     * es una carpeta.
     */
    /** Diálogos de archivo abiertos (kdialog/zenity quitan el foco a la ventana: el bloqueo no cuenta ese tiempo). */
    val abiertos = java.util.concurrent.atomic.AtomicInteger(0)

    private fun ejecutar(cmd: List<String>, existentes: Boolean = true, carpetas: Boolean = false): List<File> = try {
        abiertos.incrementAndGet()
        ejecutarYa(cmd, existentes, carpetas)
    } finally { abiertos.decrementAndGet() }

    private fun ejecutarYa(cmd: List<String>, existentes: Boolean, carpetas: Boolean): List<File> = runCatching {
        val p = ProcessBuilder(cmd).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        val salida = p.inputStream.bufferedReader().readText()
        p.waitFor(1, TimeUnit.HOURS)
        if (p.exitValue() != 0) emptyList() else salida.lines().filter { it.isNotBlank() }.map(::File)
            .filter { when { carpetas -> it.isDirectory; existentes -> it.isFile; else -> it.parentFile?.isDirectory == true } }
    }.getOrDefault(emptyList())

    private fun awt(titulo: String, extensiones: Set<String>, carpeta: File, multiple: Boolean): List<File> =
        try { abiertos.incrementAndGet(); awtYa(titulo, extensiones, carpeta, multiple) } finally { abiertos.decrementAndGet() }

    private fun awtYa(titulo: String, extensiones: Set<String>, carpeta: File, multiple: Boolean): List<File> =
        FileDialog(null as Frame?, titulo, FileDialog.LOAD).run {
            directory = carpeta.path
            isMultipleMode = multiple
            if (extensiones.isNotEmpty()) setFilenameFilter { _, n -> n.substringAfterLast('.', "").lowercase() in extensiones }
            isVisible = true
            files.toList()
        }
}
