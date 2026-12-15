package com.vozclara.app

import com.vozclara.app.captura.AjustesGrabacion
import com.vozclara.app.captura.CalidadGrabacion
import com.vozclara.app.captura.FormatoGrabacion
import com.vozclara.app.captura.efectiva
import com.vozclara.app.comun.Formato
import com.vozclara.app.comun.ModoUso
import com.vozclara.app.datos.ajustes.RepositorioAjustes
import com.vozclara.app.motores.audio.EscritorCodificado
import com.vozclara.app.motores.audio.EscritorWav
import com.vozclara.app.motores.audio.GeneradorOnda
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class GrabacionTest {
    @Test
    fun ondaCalculaNivelesYSeLeeIgual() {
        val g = GeneradorOnda(16_000)
        val n = 64 * 4096 + 10 // más de un pico en el nivel más grueso, con resto
        val muestras = FloatArray(n) { i -> if (i == 5000) 1f else if (i == 7000) -1f else 0.1f }
        g.anadir(muestras, n, 1)
        val tmp = File.createTempFile("onda", ".bin")
        try {
            val onda = g.escribir(tmp)
            assertEquals(n.toLong(), onda.muestrasTotales)
            assertEquals(listOf(64, 256, 1024, 4096), onda.niveles.map { it.muestrasPorPico })
            assertEquals(4097, onda.niveles[0].cantidad)
            assertEquals(65, onda.niveles[3].cantidad)
            // El pico +1 (muestra 5000) y el valle −1 (7000) caen en el segundo bloque de 4096 y se conservan.
            assertEquals((-32767).toShort(), onda.niveles[3].picos[2])
            assertEquals(32767.toShort(), onda.niveles[3].picos[3])
            val leida = GeneradorOnda.leer(tmp)
            assertNotNull(leida)
            assertEquals(onda.frecuencia, leida!!.frecuencia)
            onda.niveles.indices.forEach { assertArrayEquals(onda.niveles[it].picos, leida.niveles[it].picos) }
        } finally { tmp.delete() }
    }

    @Test
    fun ondaMezclaCanales() {
        val g = GeneradorOnda(48_000)
        g.anadir(floatArrayOf(1f, -1f, 0.5f, 0.5f), 4, 2)
        assertEquals(2L, g.muestrasTotales)
        val o = g.terminar()
        assertEquals(0.toShort(), o.niveles[0].picos[0])
    }

    @Test
    fun cabeceraWav() {
        val c = ByteBuffer.wrap(EscritorWav.cabeceraWav(48_000, 2, 24, 600)).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals("RIFF", String(c.array(), 0, 4))
        assertEquals(636, c.getInt(4))
        assertEquals(2.toShort(), c.getShort(22))
        assertEquals(48_000, c.getInt(24))
        assertEquals(48_000 * 6, c.getInt(28))
        assertEquals(24.toShort(), c.getShort(34))
        assertEquals(600, c.getInt(40))
    }

    @Test
    fun flacSeParcheaConElTotalDeMuestras() {
        val tmp = File.createTempFile("flac", ".flac")
        try {
            val datos = ByteArray(60); "fLaC".toByteArray().copyInto(datos); datos[4] = 0x80.toByte(); datos[21] = 0x30
            tmp.writeBytes(datos)
            EscritorCodificado.parchearFlac(tmp, 0x1_2345_6789L)
            val r = tmp.readBytes()
            assertEquals(0x31, r[21].toInt() and 0xFF)
            assertEquals(listOf(0x23, 0x45, 0x67, 0x89), (22..25).map { r[it].toInt() and 0xFF })
        } finally { tmp.delete() }
    }

    @Test
    fun opcionesSegunModo() {
        val a = AjustesGrabacion(calidad = CalidadGrabacion.MAXIMA, formato = FormatoGrabacion.OPUS, frecuencia = 44_100, gananciaDb = 6f)
        val simple = a.efectiva(ModoUso.SIMPLE)
        assertEquals(FormatoGrabacion.M4A_AAC, simple.formato)
        assertEquals(0f, simple.gananciaDb)
        val medio = a.efectiva(ModoUso.MEDIO)
        assertEquals(FormatoGrabacion.WAV, medio.formato)
        assertEquals(24, medio.bits)
        assertEquals(0f, medio.gananciaDb) // ganancia automática en Medio salvo que se elija «Manual»
        val avanzado = a.efectiva(ModoUso.AVANZADO)
        assertEquals(FormatoGrabacion.OPUS, avanzado.formato)
        assertEquals(48_000, avanzado.frecuencia) // Opus no admite 44,1 kHz
        assertEquals(6f, avanzado.gananciaDb)
    }

    @Test
    fun ajustesDeGrabacionDanadosUsanValoresPorDefecto() {
        assertEquals(AjustesGrabacion(), RepositorioAjustes.leerGrabacion("{no es json"))
        assertEquals(AjustesGrabacion(), RepositorioAjustes.leerGrabacion(null))
        assertEquals(CalidadGrabacion.ALTA, RepositorioAjustes.leerGrabacion("""{"calidad":"ALTA","futuro":1}""").calidad)
    }

    @Test
    fun formatos() {
        assertEquals("0:30", Formato.duracion(30_400))
        assertEquals("1:02:03", Formato.duracion(3_723_000))
        assertEquals("00:30,4", Formato.cronometro(30_400))
    }
}
