package android.content.res

import java.io.FileNotFoundException
import java.io.InputStream

/**
 * Sustituto de escritorio de AssetManager: los assets de la app Android (app/src/main/assets) van dentro del JAR en
 * /assets. También es el tipo que aparece en las firmas de la API Kotlin de sherpa-onnx (allí siempre se pasa null).
 */
class AssetManager {
    private fun url(nombre: String) = AssetManager::class.java.getResource("/assets/${nombre.trimStart('/')}")

    fun open(nombre: String): InputStream = url(nombre)?.openStream() ?: throw FileNotFoundException(nombre)

    /** Solo el tamaño (lo que consulta el código compartido para saber si la copia extraída está completa). */
    fun openFd(nombre: String): AssetFileDescriptor {
        val u = url(nombre) ?: throw FileNotFoundException(nombre)
        return AssetFileDescriptor(u.openConnection().contentLengthLong)
    }

    fun list(carpeta: String): Array<String> = emptyArray()
}
