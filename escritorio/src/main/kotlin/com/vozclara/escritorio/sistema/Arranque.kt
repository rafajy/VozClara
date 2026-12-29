package com.vozclara.escritorio.sistema

import com.vozclara.nativo.Nativo
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.toComposeImageBitmap
import java.io.File

/** Preparación del proceso antes de abrir la ventana. */
object Arranque {
    /**
     * Indica a [Nativo] dónde está libvozclara_nativo.so: en la app empaquetada (y en `./gradlew :escritorio:run`),
     * en la carpeta de recursos de Compose; si no, la variable de entorno VOZCLARA_NATIVO (pruebas).
     */
    fun prepararNativo() {
        if (System.getProperty(Nativo.PROPIEDAD_RUTA) != null) return
        val candidatos = listOfNotNull(
            System.getProperty("compose.application.resources.dir")?.let { File(it, "libvozclara_nativo.so") },
            System.getenv("VOZCLARA_NATIVO")?.let(::File),
        )
        candidatos.firstOrNull { it.isFile }?.let { System.setProperty(Nativo.PROPIEDAD_RUTA, it.absolutePath) }
    }

    /** Icono de la ventana (el mismo PNG que el del AppImage), desde los recursos del JAR. */
    fun icono(): Painter? = runCatching {
        Arranque::class.java.getResourceAsStream("/vozclara.png")?.use { BitmapPainter(org.jetbrains.skia.Image.makeFromEncoded(it.readBytes()).toComposeImageBitmap()) }
    }.getOrNull()
}
