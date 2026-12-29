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

    /**
     * Una sola VozClara a la vez por usuario (DataStore y la base de datos no admiten dos procesos): bloqueo de archivo
     * en la carpeta de datos. false si otra ya lo tiene. El sistema lo suelta al terminar el proceso.
     */
    fun bloquearInstancia(): Boolean {
        datos.mkdirs()
        val canal = java.io.RandomAccessFile(File(datos, ".bloqueo"), "rw").channel
        bloqueo = runCatching { canal.tryLock() }.getOrNull()
        if (bloqueo == null) canal.close()
        return bloqueo != null
    }
}
