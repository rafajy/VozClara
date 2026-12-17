package com.vozclara.app.tratamiento

import java.io.File

/** Punto de control leído: el audio tras las [hechas] primeras operaciones de la cadena, en float32. */
class PuntoLeido(val hechas: Int, val pcm: PcmCrudo)

/**
 * Punto de control del render (bloque 2, D2). En la carpeta de trabajo de un audio, `punto.txt` dice qué archivo
 * `.f32` contiene el audio tras un prefijo de la cadena (su firma, o [ORIGINAL] si es el original decodificado),
 * con su frecuencia, canales y tamaño. No ocupa espacio extra: es uno de los dos archivos con los que ya trabaja el render.
 */
object PuntoTratamiento {
    const val ORIGINAL = "-"
    private const val NOMBRE = "punto.txt"

    private class Datos(val firma: String, val archivo: String, val frecuencia: Int, val canales: Int, val bytes: Long)

    private fun datos(dir: File): Datos? {
        val l = runCatching { File(dir, NOMBRE).takeIf { it.isFile }?.readLines() }.getOrNull() ?: return null
        if (l.size < 5) return null
        val fr = l[2].toIntOrNull() ?: return null
        val ch = l[3].toIntOrNull() ?: return null
        val bytes = l[4].toLongOrNull() ?: return null
        if (fr <= 0 || ch <= 0 || bytes < 0 || l[1].contains('/') || l[1].isBlank()) return null
        val d = Datos(l[0], l[1], fr, ch, bytes)
        // El archivo debe estar entero (un render cortado a mitad de escribirlo no vale).
        return d.takeIf { File(dir, it.archivo).let { a -> a.isFile && a.length() == it.bytes } }
    }

    /** Punto válido para la cadena con estas [firmas] de prefijos (firmas[i] = operaciones 0..i), o null. */
    fun leer(dir: File, firmas: List<String>): PuntoLeido? {
        val d = datos(dir) ?: return null
        val hechas = if (d.firma == ORIGINAL) 0 else firmas.indexOf(d.firma).takeIf { it >= 0 }?.plus(1) ?: return null
        return PuntoLeido(hechas, PcmCrudo(File(dir, d.archivo), d.frecuencia, d.canales))
    }

    /** Anota [pcm] como el audio tras el prefijo [firma] (escritura atómica: temporal y renombrar). */
    fun guardar(dir: File, firma: String, pcm: PcmCrudo) {
        runCatching {
            val tmp = File(dir, "$NOMBRE.tmp")
            tmp.writeText(listOf(firma, pcm.archivo.name, pcm.frecuencia, pcm.canales, pcm.archivo.length()).joinToString("\n"))
            if (!tmp.renameTo(File(dir, NOMBRE))) { File(dir, NOMBRE).delete(); tmp.renameTo(File(dir, NOMBRE)) }
        }
    }

    /** Antes de escribir en [destino]: si es el archivo del punto de control, el punto deja de valer. */
    fun invalidarSiUsa(dir: File, destino: File) {
        val f = File(dir, NOMBRE)
        val archivo = runCatching { f.takeIf { it.isFile }?.readLines()?.getOrNull(1) }.getOrNull()
        if (archivo == destino.name) f.delete()
    }

    /** Momento en que se guardó el punto (0 si no hay). */
    fun guardadoEn(dir: File): Long = File(dir, NOMBRE).lastModified()

    /** Nombres que hay que conservar en la carpeta (el punto y su .f32), o ninguno si no hay punto válido. */
    fun archivosConservados(dir: File): Set<String> = datos(dir)?.let { setOf(NOMBRE, it.archivo) } ?: emptySet()

    /** Deja en la carpeta solo el punto de control (si es válido); si no hay, la vacía. */
    fun soloPunto(dir: File) {
        val conservar = archivosConservados(dir)
        dir.listFiles().orEmpty().filter { it.name !in conservar }.forEach { it.deleteRecursively() }
        if (conservar.isEmpty()) dir.delete()
    }
}
