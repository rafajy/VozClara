package com.vozclara.escritorio

import com.vozclara.app.datos.bd.Transcripcion
import com.vozclara.app.datos.bd.TranscripcionDao
import com.vozclara.app.motores.asr.MotorWhisperLocal
import com.vozclara.app.motores.asr.vivo.ConfigVivo
import com.vozclara.app.motores.asr.vivo.MotorVivoSherpa
import com.vozclara.app.motores.modelos.GestorModelos
import com.vozclara.escritorio.audio.Ffmpeg
import com.vozclara.escritorio.captura.ConfigGrabacion
import com.vozclara.escritorio.captura.FormatoGrabacion
import com.vozclara.escritorio.captura.FuenteCaptura
import com.vozclara.escritorio.captura.GrabadorEscritorio
import com.vozclara.escritorio.captura.VivoEscritorio
import com.vozclara.escritorio.di.Inyector
import com.vozclara.escritorio.ui.EstadoApp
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

/**
 * Fase E4: «Transcribir mientras grabo» en el PC. Se graba (sin micrófono: una fuente que lee un audio de prueba a ritmo
 * real) con el texto en vivo de Moonshine y de whisper.cpp, y queda la transcripción VIVO del audio guardado.
 */
class VivoTest {
    private fun fuente(archivo: File, segundos: Int, fr: Int, ch: Int): FuenteCaptura {
        val p = ProcessBuilder(Ffmpeg.ffmpeg!!.path, "-v", "error", "-i", archivo.path, "-t", segundos.toString(),
            "-ac", ch.toString(), "-ar", fr.toString(), "-f", "s16le", "-").start()
        val datos = ByteArrayInputStream(p.inputStream.readBytes())
        return object : FuenteCaptura {
            override val formato = AudioFormat(fr.toFloat(), 16, ch, true, false)
            override fun empezar() {}
            // Bloques de 20 ms a ritmo real (más rápido, el motor en vivo saltaría frases).
            override fun leer(destino: ByteArray): Int { Thread.sleep(20); return datos.read(destino, 0, destino.size) }
            override fun cerrar() {}
        }
    }

    private fun instalar(gestor: GestorModelos, id: String, origen: File) {
        val destino = gestor.archivo(id)
        // Paquete (Vosk): la carpeta entera y la marca de paquete instalado.
        if (gestor.modelo(id)?.paquete != null) {
            if (!destino.exists()) { origen.copyRecursively(destino); File(destino, GestorModelos.MARCA_PAQUETE).writeText(gestor.modelo(id)!!.paquete!!.sha256) }
            gestor.refrescar(); return
        }
        val pares = if (origen.isDirectory) origen.listFiles()!!.filter { it.isFile }.map { it to File(destino, it.name) } else listOf(origen to destino)
        pares.forEach { (o, d) -> d.parentFile.mkdirs(); if (!d.exists()) runCatching { Files.createLink(d.toPath(), o.toPath()) }.onFailure { o.copyTo(d) } }
        gestor.refrescar()
    }

    private fun grabarConVivo(id: String, origen: File, motor: String) = runBlocking {
        if (!origen.exists()) { println("Sin ${origen.path}: se omite"); return@runBlocking }
        val app = EstadoApp()
        try {
            instalar(Inyector.obtener(GestorModelos::class.java), id, origen)
            val vivo = Inyector.obtener(VivoEscritorio::class.java)
            val g = GrabadorEscritorio(app.bd.audioDao(), app.bd.marcadorDao(), app.archivos, vivo) { c ->
                fuente(File("../pruebas/audios/monologo.mp3"), 15, c.frecuencia, c.canales)
            }
            val c = ConfigGrabacion(FormatoGrabacion.WAV, 16_000, 1, vivo = ConfigVivo(motor = motor, modelo = id, hilos = 4, etiqueta = id))
            g.iniciar(c, "Prueba {hora}")
            g.esperar()
            val audio = assertNotNull(g.estado.value.guardado, "no se guardó")
            val t = Inyector.obtener(TranscripcionDao::class.java)
            val activa = assertNotNull(t.observarActiva(audio).first(), "sin transcripción en vivo")
            assertEquals(Transcripcion.TIPO_VIVO, activa.tipo)
            val texto = t.segmentos(activa.id).joinToString(" ") { it.texto }
            println("Vivo ($id): $texto")
            assertTrue(texto.length > 60, "texto corto: $texto")
        } finally {
            app.cerrar()
        }
    }

    @Test fun moonshineEnVivo() = grabarConVivo("moonshine-tiny-streaming-es",
        File("../build/descargas/moonshine/download.moonshine.ai/model/tiny-streaming-es/quantized_26_08_24"), MotorVivoSherpa.ID)

    @Test fun voskEnVivo() = grabarConVivo("vosk-small-es-0.42", File("../build/descargas/vosk/vosk-model-small-es-0.42"), MotorVivoSherpa.ID)

    @Test fun whisperEnVivo() = grabarConVivo("ggml-base-q5_1", File("../build/modelos/ggml-base-q5_1.bin"), MotorWhisperLocal.ID)
}
