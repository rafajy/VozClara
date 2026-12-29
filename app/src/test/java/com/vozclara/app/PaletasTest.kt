package com.vozclara.app

import androidx.compose.ui.graphics.toArgb
import com.vozclara.app.comun.tema.tono
import com.vozclara.app.datos.ajustes.AjustesApariencia
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Escritorio E1: el tono HSL propio (compartido con Linux, sustituye a androidx.core ColorUtils, que en las pruebas
 * JVM no funciona). Con la luminosidad de la propia semilla devuelve la semilla; y respeta la luminosidad pedida.
 */
class PaletasTest {
    private fun canales(c: Int) = listOf(c shr 16 and 0xFF, c shr 8 and 0xFF, c and 0xFF)

    @Test fun conSuLuminosidadDevuelveLaSemilla() {
        for (semilla in AjustesApariencia.ACENTOS.map { it.toInt() }) {
            val c = canales(semilla).map { it / 255f }
            val l = (c.max() + c.min()) / 2f
            canales(tono(semilla, l).toArgb()).zip(canales(semilla)).forEach { (a, b) -> assertTrue("$a ≠ $b", kotlin.math.abs(a - b) <= 1) }
        }
    }

    @Test fun respetaLaLuminosidad() {
        for (semilla in AjustesApariencia.ACENTOS.map { it.toInt() }) for (l in listOf(0.12f, 0.36f, 0.8f, 0.92f)) {
            val c = canales(tono(semilla, l).toArgb()).map { it / 255f }
            assertEquals(l, (c.max() + c.min()) / 2f, 0.01f)
        }
        assertEquals(0xFFFFFFFF.toInt(), tono(0xFF5B5BD6.toInt(), 1f).toArgb())
        assertEquals(0xFF000000.toInt(), tono(0xFF5B5BD6.toInt(), 0f).toArgb())
    }
}
