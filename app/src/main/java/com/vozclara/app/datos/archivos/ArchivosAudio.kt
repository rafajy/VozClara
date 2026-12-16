package com.vozclara.app.datos.archivos

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Rutas de los archivos de cada audio (docs/02_ARQUITECTURA.md › Archivos):
 * `files/audios/<id>/original.<ext>` y `files/audios/<id>/onda_original.bin`.
 * En la base de datos se guardan rutas relativas a `files/` para que la copia de seguridad sea portable.
 */
@Singleton
class ArchivosAudio @Inject constructor(@ApplicationContext private val contexto: Context) {
    val raiz: File get() = contexto.filesDir

    private val carpetaAudios: File get() = File(raiz, "audios").apply { mkdirs() }

    fun carpeta(id: Long): File = File(carpetaAudios, id.toString())

    /** Carpeta temporal (empieza por punto) para grabar o importar antes de conocer el id. */
    fun carpetaTemporal(prefijo: String): File =
        File(carpetaAudios, ".${prefijo}_${UUID.randomUUID()}").apply { mkdirs() }

    fun absoluta(relativa: String): File = File(raiz, relativa)

    fun relativa(archivo: File): String = archivo.relativeTo(raiz).path

    fun onda(id: Long): File = File(carpeta(id), NOMBRE_ONDA)

    /**
     * Mueve la carpeta temporal a `audios/<id>` y devuelve la ruta relativa del original.
     * Si no se puede renombrar (no debería pasar en el mismo volumen), copia y borra.
     */
    fun consolidar(temporal: File, id: Long, nombreOriginal: String): String {
        val destino = carpeta(id)
        if (destino.exists()) destino.deleteRecursively()
        if (!temporal.renameTo(destino)) {
            temporal.copyRecursively(destino, overwrite = true)
            temporal.deleteRecursively()
        }
        return relativa(File(destino, nombreOriginal))
    }

    /**
     * Borra carpetas temporales de importaciones y grabaciones interrumpidas por el cierre del proceso.
     * Se llama al arrancar el proceso, en segundo plano: [anterioresA] limita a las carpetas anteriores al arranque
     * para no tocar una grabación o importación recién empezada.
     */
    fun limpiarTemporalesInterrumpidos(anterioresA: Long = Long.MAX_VALUE) {
        carpetaAudios.listFiles()
            ?.filter { it.isDirectory && it.lastModified() < anterioresA && (it.name.startsWith(".$PREFIJO_IMPORTACION") || it.name.startsWith(".$PREFIJO_GRABACION") || it.name.startsWith(".$PREFIJO_COPIA")) }
            ?.forEach { it.deleteRecursively() }
    }

    companion object {
        const val NOMBRE_ONDA = "onda_original.bin"
        /** Caché del audio a 16 kHz mono para ASR (borrable: se regenera). */
        const val NOMBRE_PCM16K = "pcm16k.wav"
        /** Caché de 16 kHz de la versión tratada vigente: `pcm16k_tratado_<firma>.wav` (solo se guarda la última). */
        const val PREFIJO_PCM16K_TRATADO = "pcm16k_tratado_"
        const val PREFIJO_IMPORTACION = "importando"
        const val PREFIJO_GRABACION = "grabando"
        /** Copia de seguridad que se está importando. */
        const val PREFIJO_COPIA = "importando_copia"
    }
}
