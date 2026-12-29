package com.vozclara.escritorio

import com.vozclara.app.motores.audio.GeneradorOnda
import com.vozclara.app.motores.audio.LectorWav
import com.vozclara.app.motores.audio.AnalizadorAudio
import com.vozclara.app.motores.audio.Recorte
import com.vozclara.escritorio.audio.Ffmpeg
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Motor de audio del PC con ffmpeg y los audios de prueba del proyecto (pruebas/audios). */
class AudioTest {
    private val audios = File("../pruebas/audios")

    @Test fun analizaFormatosYOnda() {
        assertTrue(Ffmpeg.disponible(), "ffmpeg no está instalado")
        val dir = Files.createTempDirectory("vozclara-audio").toFile()
        try {
            for ((nombre, formato) in listOf("monologo.mp3" to "MP3", "conversacion_3voces.m4a" to "M4A-AAC",
                "conversacion_3voces.wav" to "WAV", "conversacion_ruido.ogg" to "Opus")) {
                val onda = File(dir, "$nombre.onda")
                val info = AnalizadorAudio.analizar(null, File(audios, nombre), onda)
                assertEquals(formato, info.formato, nombre)
                assertTrue(info.duracionMs > 5_000, "$nombre: ${info.duracionMs} ms")
                val o = assertNotNull(GeneradorOnda.leer(onda), nombre)
                assertEquals(GeneradorOnda.RESOLUCIONES.size, o.niveles.size)
            }
        } finally { dir.deleteRecursively() }
    }

    @Test fun recortaAWav() {
        val dir = Files.createTempDirectory("vozclara-recorte").toFile()
        try {
            val origen = File(audios, "conversacion_3voces.wav")
            val total = Ffmpeg.probar(origen).duracionMs
            val salida = File(dir, "r.wav")
            AnalizadorAudio.aWav(null, origen, salida, Recorte(2_000, 3_000))
            val wav = assertNotNull(LectorWav.abrir(salida))
            val ms = wav.tramas * 1000 / wav.frecuencia
            assertTrue(kotlin.math.abs(ms - (total - 5_000)) < 60, "duración recortada $ms (total $total)")
        } finally { dir.deleteRecursively() }
    }

    /** Lo que recibe el reproductor (sin sonar): desde la posición pedida y a 1,5× dura lo esperado. */
    @Test fun decodificacionDelReproductor() {
        val f = File(audios, "conversacion_3voces.wav")
        val total = Ffmpeg.probar(f).duracionMs
        val p = Ffmpeg.proceso(f, 48_000, 2, desdeMs = 4_000, hastaMs = null, velocidad = 1.5f)
        val bytes = p.inputStream.readBytes().size
        p.waitFor()
        val ms = bytes / (4 * 2) * 1000L / 48_000
        val esperado = ((total - 4_000) / 1.5).toLong()
        assertTrue(kotlin.math.abs(ms - esperado) < 100, "reproductor: $ms ms, esperado $esperado")
    }

    @Test fun filtroDeVelocidad() {
        assertEquals("atempo=1.5000", Ffmpeg.filtroTempo(1.5f))
        assertEquals("atempo=2.0000,atempo=1.5000", Ffmpeg.filtroTempo(3f))
        assertEquals("atempo=0.5000,atempo=0.8000", Ffmpeg.filtroTempo(0.4f))
    }
}
