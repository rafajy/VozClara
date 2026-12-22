package com.vozclara.app.motores.modelos

import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipInputStream

/** Descompresión de los paquetes de modelos (corrección 11): `.zip` (Vosk) y `.tar.bz2` (sherpa-onnx). */
object Paquetes {
    /**
     * Descomprime [paquete] en [destino] quitando la carpeta raíz [raiz] de cada ruta. Solo archivos normales; una ruta
     * que saldría de [destino] lanza [IOException]. [comprobar] se llama a menudo (para cancelar).
     */
    fun descomprimir(paquete: File, formato: String, raiz: String, destino: File, comprobar: () -> Unit) {
        val base = destino.canonicalFile
        fun escribir(nombre: String, entrada: InputStream) {
            val relativa = quitarRaiz(nombre, raiz) ?: return
            val f = File(base, relativa).canonicalFile
            if (!f.path.startsWith(base.path + File.separator)) throw IOException("ruta fuera del modelo: $nombre")
            f.parentFile?.mkdirs()
            f.outputStream().use { salida ->
                val buf = ByteArray(256 * 1024)
                while (true) {
                    comprobar()
                    val n = entrada.read(buf)
                    if (n < 0) break
                    salida.write(buf, 0, n)
                }
            }
        }
        when (formato) {
            PaqueteModelo.ZIP -> ZipInputStream(BufferedInputStream(paquete.inputStream(), 1 shl 16)).use { z ->
                while (true) {
                    val e = z.nextEntry ?: break
                    if (!e.isDirectory) escribir(e.name, z)
                }
            }
            PaqueteModelo.TAR_BZ2 -> TarArchiveInputStream(BZip2CompressorInputStream(BufferedInputStream(paquete.inputStream(), 1 shl 16))).use { t ->
                while (true) {
                    val e = t.nextEntry ?: break
                    if (e.isFile) escribir(e.name, t)
                }
            }
            else -> throw IOException("formato desconocido: $formato")
        }
    }

    /** Ruta sin la carpeta raíz [raiz]; null si queda vacía (la propia raíz) o si es un archivo de sistema (`__MACOSX`). */
    fun quitarRaiz(nombre: String, raiz: String): String? {
        var n = nombre.replace('\\', '/').trimStart('/')
        if (n.startsWith("./")) n = n.removePrefix("./")
        if (raiz.isNotEmpty() && n.startsWith("${raiz.trimEnd('/')}/")) n = n.removePrefix("${raiz.trimEnd('/')}/")
        if (n.isEmpty() || n.startsWith("__MACOSX/")) return null
        return n
    }
}
