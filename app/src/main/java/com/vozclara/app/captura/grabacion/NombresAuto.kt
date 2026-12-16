package com.vozclara.app.captura.grabacion

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Nombre automático de las grabaciones (Ajustes generales › «Plantilla de nombres»): `{fecha}` = 2026-12-16,
 * `{hora}` = 13:35, `{n}` = número de grabación del día (1, 2…). Un nombre vacío tras sustituir usa la fecha y hora.
 */
object NombresAuto {
    fun aplicar(plantilla: String, instante: Long, n: Int): String {
        val d = Date(instante)
        val r = plantilla
            .replace("{fecha}", SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(d))
            .replace("{hora}", SimpleDateFormat("HH:mm", Locale.ROOT).format(d))
            .replace("{n}", n.toString())
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(MAX)
        return r.ifBlank { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT).format(d) }
    }

    const val MAX = 120
}

/** Medianoche (hora local) del día de [instante]. */
fun inicioDelDia(instante: Long): Long = Calendar.getInstance().apply {
    timeInMillis = instante
    set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
}.timeInMillis
