package com.vozclara.escritorio

import com.vozclara.app.datos.bd.OrigenAudio
import com.vozclara.escritorio.audio.Ffmpeg
import com.vozclara.escritorio.captura.*
import com.vozclara.escritorio.datos.ArchivosEscritorio
import com.vozclara.escritorio.datos.BaseDatosEscritorio
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files
import javax.sound.sampled.AudioFormat
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Grabación con una fuente simulada (el micrófono del usuario nunca se usa en las pruebas). */
class GrabacionTest {
    /** «Graba» los primeros [segundos] de un audio de prueba, decodificado con ffmpeg a PCM 16 bits. */
    private fun fuenteDeArchivo(archivo: File, segundos: Int, fr: Int, ch: Int): FuenteCaptura {
        val p = ProcessBuilder(Ffmpeg.ffmpeg!!.path, "-v", "error", "-i", archivo.path, "-t", segundos.toString(),
            "-ac", ch.toString(), "-ar", fr.toString(), "-f", "s16le", "-").start()
        val datos = ByteArrayInputStream(p.inputStream.readBytes())
        return object : FuenteCaptura {
            override val formato = AudioFormat(fr.toFloat(), 16, ch, true, false)
            override fun empezar() {}
            override fun leer(destino: ByteArray): Int { Thread.sleep(2); return datos.read(destino, 0, destino.size) }
            override fun cerrar() {}
        }
    }

    private fun grabar(formato: FormatoGrabacion, segundos: Int, marcar: Boolean = false): Pair<BaseDatosEscritorio, Long?> {
        val dir = Files.createTempDirectory("vozclara-grabar").toFile()
        val bd = BaseDatosEscritorio.abrir(File(dir, "v.db"))
        val c = ConfigGrabacion(formato, 48_000, 1, bitrate = bitrateDe(formato, 1))
        val g = GrabadorEscritorio(bd.audioDao(), bd.marcadorDao(), ArchivosEscritorio(dir)) {
            fuenteDeArchivo(File("../pruebas/audios/monologo.mp3"), segundos, it.frecuencia, it.canales)
        }
        g.iniciar(c, "Grabación {fecha} {hora}")
        if (marcar) { Thread.sleep(40); g.marcar("nota") }
        g.esperar()
        return bd to g.estado.value.guardado
    }

    @Test fun guardaEnCadaFormatoConNombreYOnda() = runBlocking {
        for (f in FormatoGrabacion.entries) {
            val (bd, id) = grabar(f, 3, marcar = true)
            assertNotNull(id, "no se guardó en $f")
            val a = bd.audioDao().observar(id).first()!!
            assertEquals(OrigenAudio.GRABADO, a.origen)
            assertTrue(a.nombre.startsWith("Grabación "), a.nombre)
            assertTrue(a.duracionMs in 2_900..3_100, "$f: ${a.duracionMs} ms")
            assertTrue(a.rutaOriginal.endsWith(".${f.extension}"), a.rutaOriginal)
            assertEquals(1, bd.marcadorDao().observar(id).first().size)
            bd.close()
        }
    }

    @Test fun lasMuyCortasNoSeGuardan() {
        val (bd, id) = grabar(FormatoGrabacion.WAV, 0)
        assertEquals(null, id)
        bd.close()
    }
}
