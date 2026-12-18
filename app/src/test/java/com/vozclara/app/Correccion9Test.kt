package com.vozclara.app

import com.vozclara.app.tratamiento.MotorTratamiento
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

/** Corrección 9: en estéreo, una pasada de la red sobre la mezcla solo si los canales siguen la misma voz. */
class Correccion9Test {
    private val fs = 16000

    /** «Voz» sintética: tono con envolvente de sílabas que se encienden y apagan según [semilla]. */
    private fun voz(n: Int, semilla: Int): FloatArray {
        val r = Random(semilla)
        val silabas = BooleanArray(n / (fs / 5) + 1) { r.nextFloat() < 0.5f }
        return FloatArray(n) { i -> if (silabas[i / (fs / 5)]) (0.5 * sin(2 * PI * 220 * i / fs)).toFloat() else 0f }
    }

    private fun estereo(a: FloatArray, b: FloatArray, ruido: Float, semilla: Int = 7): FloatArray {
        val r = Random(semilla)
        return FloatArray(a.size * 2) { k ->
            val i = k / 2
            (if (k % 2 == 0) a[i] else b[i]) + ruido * (r.nextFloat() * 2 - 1)
        }
    }

    @Test fun mismoHablanteConRuidoDistinto() {
        val a = voz(fs * 10, 1)
        val b = FloatArray(a.size) { i -> 0.7f * a.getOrElse(i - 32) { 0f } }
        assertTrue(MotorTratamiento.canalesCoherentes(estereo(a, b, 0.02f), 2, fs))
    }

    @Test fun unHablantePorCanal() {
        val a = voz(fs * 10, 1)
        val b = voz(fs * 10, 2)
        assertFalse(MotorTratamiento.canalesCoherentes(estereo(a, b, 0.02f), 2, fs))
    }

    @Test fun casosLimite() {
        assertTrue(MotorTratamiento.canalesCoherentes(FloatArray(fs * 2), 2, fs)) // silencio digital
        assertFalse(MotorTratamiento.canalesCoherentes(FloatArray(100), 2, fs)) // demasiado corto
        assertFalse(MotorTratamiento.canalesCoherentes(FloatArray(fs), 1, fs)) // mono
    }
}
