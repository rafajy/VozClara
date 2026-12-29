package com.vozclara.escritorio.datos

import java.io.File

/**
 * Carpetas de VozClara en Linux, según XDG: datos (base de datos, audios, modelos) en ~/.local/share/VozClara;
 * ajustes en ~/.config/VozClara; cachés en ~/.cache/VozClara. VOZCLARA_DATOS cambia la raíz (pruebas).
 */
object Carpetas {
    private fun xdg(variable: String, porDefecto: String): File =
        System.getenv(variable)?.takeIf { it.isNotBlank() }?.let(::File) ?: File(System.getProperty("user.home"), porDefecto)

    private val raizPruebas: File? = System.getenv("VOZCLARA_DATOS")?.takeIf { it.isNotBlank() }?.let(::File)

    val datos: File get() = raizPruebas?.let { File(it, "datos") } ?: File(xdg("XDG_DATA_HOME", ".local/share"), "VozClara")
    val ajustes: File get() = raizPruebas?.let { File(it, "ajustes") } ?: File(xdg("XDG_CONFIG_HOME", ".config"), "VozClara")
    val cache: File get() = raizPruebas?.let { File(it, "cache") } ?: File(xdg("XDG_CACHE_HOME", ".cache"), "VozClara")

    val baseDatos: File get() = File(datos, BaseDatosEscritorio.NOMBRE)
    val audios: File get() = File(datos, "audios")
    val modelos: File get() = File(datos, "modelos")

    private var bloqueo: java.nio.channels.FileLock? = null

    /** Las tres carpetas, solo para el usuario (0700): audios, textos y ajustes son privados. */
    fun crearPrivadas() {
        for (d in listOf(datos, ajustes, cache)) {
            d.mkdirs()
            runCatching { java.nio.file.Files.setPosixFilePermissions(d.toPath(), java.nio.file.attribute.PosixFilePermissions.fromString("rwx------")) }
        }
    }

    /**
     * «Borrar todos los datos» (Ajustes › Privacidad): borra las tres carpetas de VozClara. Solo si se llaman VozClara
     * (o están dentro de la carpeta de pruebas), por si una variable XDG apuntara a otro sitio.
     */
    fun borrarTodo() {
        for (d in listOf(datos, ajustes, cache)) {
            val c = d.canonicalFile
            val propia = c.name == "VozClara" || (raizPruebas != null && c.path.startsWith(raizPruebas.canonicalPath + File.separator))
            if (propia && c.path.count { it == File.separatorChar } >= 3) c.deleteRecursively()
        }
    }

    /**
     * Una sola VozClara a la vez por usuario (DataStore y la base de datos no admiten dos procesos): bloqueo de archivo
     * en la carpeta de datos. false si otra ya lo tiene. El sistema lo suelta al terminar el proceso.
     */
    fun bloquearInstancia(): Boolean {
        crearPrivadas()
        val canal = java.io.RandomAccessFile(File(datos, ".bloqueo"), "rw").channel
        bloqueo = runCatching { canal.tryLock() }.getOrNull()
        if (bloqueo == null) canal.close()
        return bloqueo != null
    }
}
