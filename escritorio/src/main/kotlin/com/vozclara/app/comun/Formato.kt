package com.vozclara.app.comun

import java.text.DateFormat
import java.util.Date
import java.util.Locale

/**
 * Versión de escritorio de `Formato` (la de Android usa android.text.format.Formatter para el tamaño). Mismo paquete y
 * API, para que el código compartido que la llama compile igual en el PC.
 */
object Formato {
    private val es = Locale.forLanguageTag("es-ES")

    fun miles(n: Long): String = java.text.NumberFormat.getIntegerInstance(es).format(n)

    fun decimal(n: Double, decimales: Int): String =
        java.text.NumberFormat.getNumberInstance(es).apply { minimumFractionDigits = decimales; maximumFractionDigits = decimales }.format(n)

    /** «4:05» o «1:02:03». */
    fun duracion(ms: Long): String {
        val s = (ms / 1000).coerceAtLeast(0)
        val h = s / 3600; val m = (s % 3600) / 60; val seg = s % 60
        return if (h > 0) String.format(Locale.ROOT, "%d:%02d:%02d", h, m, seg) else String.format(Locale.ROOT, "%d:%02d", m, seg)
    }

    /** Cronómetro de grabación con décimas: «04:05,3» o «1:02:03,4». */
    fun cronometro(ms: Long): String {
        val d = (ms / 100) % 10
        val s = ms / 1000
        val h = s / 3600; val m = (s % 3600) / 60; val seg = s % 60
        return if (h > 0) String.format(Locale.ROOT, "%d:%02d:%02d,%d", h, m, seg, d) else String.format(Locale.ROOT, "%02d:%02d,%d", m, seg, d)
    }

    /** «7,6 MB» (base 1000, como Android). */
    /** Como en Android (el contexto no hace falta en el PC). */
    fun tamano(contexto: android.content.Context, bytes: Long): String = tamano(bytes)

    fun tamano(bytes: Long): String {
        val unidades = listOf("B", "kB", "MB", "GB", "TB")
        var v = bytes.toDouble(); var i = 0
        while (v >= 1000 && i < unidades.lastIndex) { v /= 1000; i++ }
        return if (i == 0) "${bytes} B" else "${decimal(v, if (v < 10) 1 else 0)} ${unidades[i]}"
    }

    fun fecha(instante: Long): String = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, es).format(Date(instante))
}
