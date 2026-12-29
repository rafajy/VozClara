package com.vozclara.escritorio.datos

import java.io.File

/**
 * Archivos de audio en el PC, con la misma organización que la app Android (ArchivosAudio): `audios/<id>/original.<ext>`,
 * `audios/<id>/onda_original.bin`…, y rutas guardadas relativas a [raiz]. Así una copia del móvil encaja tal cual.
 */
class ArchivosEscritorio(val raiz: File = Carpetas.datos) {
    private val carpetaAudios: File get() = File(raiz, "audios").apply { mkdirs() }

    fun carpeta(id: Long): File = File(carpetaAudios, id.toString())
    fun absoluta(relativa: String): File = File(raiz, relativa)
    fun relativa(archivo: File): String = archivo.relativeTo(raiz).path
    fun onda(id: Long): File = File(carpeta(id), NOMBRE_ONDA)

    /** Carpeta temporal oculta dentro de audios/ (mismo disco: se mueve con un simple renombrado). */
    fun carpetaTemporal(prefijo: String): File =
        File(carpetaAudios, ".$prefijo-${System.nanoTime()}").apply { mkdirs() }

    /** Mueve la carpeta temporal a `audios/<id>` y devuelve la ruta relativa del original. */
    fun consolidar(temporal: File, id: Long, nombreOriginal: String): String {
        val destino = carpeta(id)
        if (destino.exists()) destino.deleteRecursively()
        if (!temporal.renameTo(destino)) {
            temporal.copyRecursively(destino, overwrite = true)
            temporal.deleteRecursively()
        }
        return relativa(File(destino, nombreOriginal))
    }

    /** Borra temporales de importaciones o grabaciones cortadas por un cierre (anteriores al arranque). */
    fun limpiarTemporalesInterrumpidos(anterioresA: Long) {
        carpetaAudios.listFiles()
            ?.filter { it.isDirectory && it.name.startsWith(".") && it.lastModified() < anterioresA &&
                (it.name.startsWith(".$PREFIJO_IMPORTACION") || it.name.startsWith(".$PREFIJO_GRABACION")) }
            ?.forEach { it.deleteRecursively() }
    }

    companion object {
        const val NOMBRE_ONDA = "onda_original.bin"
        const val NOMBRE_PCM16K = "pcm16k.wav"
        const val PREFIJO_IMPORTACION = "importando"
        const val PREFIJO_GRABACION = "grabando"
    }
}
