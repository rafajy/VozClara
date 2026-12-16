package com.vozclara.app.comun

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Registro de errores local (Ajustes › Diagnóstico › ver/exportar). Solo en el móvil, nunca se envía solo.
 * Guarda cierres inesperados y fallos de los trabajos; tamaño acotado (se conserva la parte más reciente).
 * No se anotan claves ni contenidos: solo el tipo de error, su mensaje y la pila.
 */
object RegistroErrores {
    private const val MAX_BYTES = 256 * 1024
    private const val NOMBRE = "registro_errores.log"

    fun archivo(contexto: Context): File = File(contexto.filesDir, NOMBRE)

    /** Anota los cierres inesperados antes de que Android cierre la app. */
    fun instalar(contexto: Context) {
        val app = contexto.applicationContext
        val anterior = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { hilo, e ->
            runCatching { anotar(app, "Cierre inesperado (${hilo.name})", e) }
            anterior?.uncaughtException(hilo, e)
        }
    }

    @Synchronized
    fun anotar(contexto: Context, origen: String, e: Throwable?, detalle: String? = null) {
        runCatching {
            val f = archivo(contexto)
            val fecha = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).format(Date())
            val texto = buildString {
                append("[").append(fecha).append("] ").append(origen)
                detalle?.let { append(": ").append(it) }
                append('\n')
                if (e != null) {
                    append(e.javaClass.name).append(": ").append(e.message.orEmpty().take(500)).append('\n')
                    e.stackTrace.take(12).forEach { append("    at ").append(it).append('\n') }
                    e.cause?.let { c -> append("  causa: ").append(c.javaClass.name).append(": ").append(c.message.orEmpty().take(300)).append('\n') }
                }
                append('\n')
            }
            f.appendText(texto)
            if (f.length() > MAX_BYTES) {
                val resto = f.readText().takeLast(MAX_BYTES / 2)
                f.writeText(resto.substringAfter("\n[", resto).let { if (it === resto) it else "[$it" })
            }
        }
    }

    fun leer(contexto: Context): String = runCatching { archivo(contexto).takeIf { it.exists() }?.readText() }.getOrNull().orEmpty()

    fun borrar(contexto: Context) { archivo(contexto).delete() }
}
