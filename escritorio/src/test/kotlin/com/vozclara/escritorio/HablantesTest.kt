package com.vozclara.escritorio

import com.vozclara.app.datos.bd.OrigenAudio
import com.vozclara.app.datos.bd.TranscripcionDao
import com.vozclara.app.datos.bd.Trabajo
import com.vozclara.app.motores.asr.OpcionesAsr
import com.vozclara.app.motores.hablantes.OpcionesHablantes
import com.vozclara.app.motores.modelos.GestorModelos
import com.vozclara.app.trabajos.ColaTrabajos
import com.vozclara.escritorio.di.Inyector
import com.vozclara.escritorio.ui.EstadoApp
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Fase E5: transcribir con reconocimiento de hablantes en el PC (sherpa-onnx: segmentación pyannote de la app + huella
 * CAM++), por la cola de Android, con la conversación de prueba de 3 voces.
 */
class HablantesTest {
    private fun enlazar(o: File, d: File) { d.parentFile.mkdirs(); if (!d.exists()) runCatching { Files.createLink(d.toPath(), o.toPath()) }.onFailure { o.copyTo(d) } }

    @Test fun tresVocesPorLaCola() = runBlocking {
        val huella = File("../build/pc_hablantes/3dspeaker_speech_campplus_sv_zh_en_16k-common_advanced.onnx")
        val asr = File("../build/modelos/ggml-base-q5_1.bin")
        if (!huella.isFile || !asr.isFile) { println("Sin modelos: se omite"); return@runBlocking }
        val app = EstadoApp()
        try {
            val gestor = Inyector.obtener(GestorModelos::class.java)
            enlazar(huella, gestor.archivo("campplus-sv-zh-en-advanced"))
            enlazar(asr, gestor.archivo("ggml-base-q5_1"))
            gestor.refrescar()
            val audio = app.importador.importarUno(File("../pruebas/audios/conversacion_3voces.wav"), null, OrigenAudio.IMPORTADO)
            val cola = Inyector.obtener(ColaTrabajos::class.java)
            cola.encolarTranscripcion(audio, OpcionesAsr(modelo = "ggml-base-q5_1", hilos = 4, conHablantes = true), null, null, hablantes = OpcionesHablantes())
            val fin = withTimeout(900_000) {
                cola.ultimo(audio, Trabajo.TIPO_TRANSCRIBIR).first { it != null && it.estado in setOf(Trabajo.HECHO, Trabajo.ERROR, Trabajo.CANCELADO) }
            }!!
            assertEquals(Trabajo.HECHO, fin.estado, "trabajo: ${fin.estado} ${fin.error}")
            val segs = Inyector.obtener(TranscripcionDao::class.java).segmentos(fin.resultadoId!!)
            val voces = segs.mapNotNull { it.hablanteId }.toSet()
            println("Hablantes: ${voces.size}; ${segs.joinToString(" | ") { "${it.hablanteId}: ${it.texto.take(40)}" }.take(600)}")
            assertTrue(voces.size in 2..4, "voces: ${voces.size}")
        } finally {
            app.cerrar()
        }
    }
}
