package com.vozclara.app.comun

import android.content.Context
import android.text.format.Formatter
import java.text.DateFormat
import java.util.Date
import java.util.Locale

/** Formatos de presentación comunes (duración, tamaño, fecha). */
object Formato {
    /** «4:05» o «1:02:03». */
    /** 200.000 (separador de miles español). */
    fun miles(n: Long): String = java.text.NumberFormat.getIntegerInstance(java.util.Locale.forLanguageTag("es-ES")).format(n)

    /** Número con [decimales] decimales y coma española («1,5»). */
    fun decimal(n: Double, decimales: Int): String =
        java.text.NumberFormat.getNumberInstance(java.util.Locale.forLanguageTag("es-ES")).apply {
            minimumFractionDigits = decimales; maximumFractionDigits = decimales
        }.format(n)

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

    fun tamano(contexto: Context, bytes: Long): String = Formatter.formatShortFileSize(contexto, bytes)

    fun fecha(instante: Long): String =
        DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(instante))
}
