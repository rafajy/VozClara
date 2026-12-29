package com.vozclara.escritorio

import com.vozclara.app.datos.archivos.ArchivosAudio
import com.vozclara.app.datos.bd.HablanteDao
import com.vozclara.app.datos.bd.OrigenAudio
import com.vozclara.app.datos.bd.VozConocida
import com.vozclara.app.motores.hablantes.MotorHablantesLocal
import com.vozclara.app.motores.hablantes.VocesConocidas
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
        org.junit.Assume.assumeTrue("Sin modelos de prueba", huella.isFile && asr.isFile)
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

    /** Hasta que termina el último trabajo de [tipo] del audio; devuelve la transcripción hecha. */
    private suspend fun esperar(cola: ColaTrabajos, audio: Long, tipo: String): Long {
        val fin = withTimeout(900_000) {
            cola.ultimo(audio, tipo).first { it != null && it.estado in setOf(Trabajo.HECHO, Trabajo.ERROR, Trabajo.CANCELADO) }
        }!!
        assertEquals(Trabajo.HECHO, fin.estado, "trabajo $tipo: ${fin.estado} ${fin.error}")
        return fin.resultadoId!!
    }

    /**
     * Reconocer hablantes sobre una transcripción ya hecha (sin volver a transcribir) y voces conocidas: se guarda la
     * huella del hablante con más voz y, al reconocer otra vez, ese hablante sale con su nombre.
     */
    @Test fun reconocerDespuesYVozConocida() = runBlocking {
        val huella = File("../build/pc_hablantes/3dspeaker_speech_campplus_sv_zh_en_16k-common_advanced.onnx")
        val asr = File("../build/modelos/ggml-base-q5_1.bin")
        org.junit.Assume.assumeTrue("Sin modelos de prueba", huella.isFile && asr.isFile)
        val app = EstadoApp()
        try {
            val gestor = Inyector.obtener(GestorModelos::class.java)
            enlazar(huella, gestor.archivo("campplus-sv-zh-en-advanced"))
            enlazar(asr, gestor.archivo("ggml-base-q5_1"))
            gestor.refrescar()
            val audio = app.importador.importarUno(File("../pruebas/audios/conversacion_3voces.wav"), null, OrigenAudio.IMPORTADO)
            val cola = Inyector.obtener(ColaTrabajos::class.java)
            val dao = Inyector.obtener(TranscripcionDao::class.java)
            val hablantesDao = Inyector.obtener(HablanteDao::class.java)
            // Restos de ejecuciones anteriores (las voces conocidas se reconocerían en esta).
            hablantesDao.voces().filter { it.nombre.startsWith("Persona de prueba") }.forEach { hablantesDao.olvidarVoz(it.id); hablantesDao.borrarVozSolo(it.id) }
            val opciones = OpcionesAsr(modelo = "ggml-base-q5_1", hilos = 4)
            cola.encolarTranscripcion(audio, opciones, null, null)
            val base = esperar(cola, audio, Trabajo.TIPO_TRANSCRIBIR)
            assertTrue(dao.segmentos(base).all { it.hablanteId == null }, "sin hablantes al principio")

            cola.encolarTranscripcion(audio, opciones.copy(conHablantes = true), null, null, hablantes = OpcionesHablantes(), baseId = base)
            val conHablantes = esperar(cola, audio, Trabajo.TIPO_HABLANTES)
            val segs = dao.segmentos(conHablantes)
            assertEquals(dao.segmentos(base).joinToString(" ") { it.texto }, segs.joinToString(" ") { it.texto }, "el texto no cambia")
            val voces = segs.mapNotNull { it.hablanteId }.toSet()
            assertTrue(voces.size in 2..4, "voces: ${voces.size}")

            // Voz conocida: la huella del hablante con más voz.
            val (hId, suyos) = segs.filter { it.hablanteId != null }.groupBy { it.hablanteId!! }.maxBy { (_, l) -> l.sumOf { it.finMs - it.inicioMs } }
            val wav = File(Inyector.obtener(ArchivosAudio::class.java).carpeta(audio), ArchivosAudio.NOMBRE_PCM16K)
            assertTrue(wav.isFile, "audio de 16 kHz preparado")
            val h = Inyector.obtener(MotorHablantesLocal::class.java).huellaDeTramos(wav, suyos.map { it.inicioMs to it.finMs })
            // Nombre único en cada ejecución (los datos de prueba se conservan): no puede salir antes de guardar la voz.
            val nombre = "Persona de prueba ${System.nanoTime()}"
            assertTrue(hablantesDao.deTranscripcion(conHablantes).none { it.nombre == nombre })
            val vozId = hablantesDao.insertarVoz(VozConocida(nombre = nombre, huella = VocesConocidas.codificar(h), modelo = gestor.huella?.id.orEmpty(), muestraRuta = "prueba", muestraMs = 10_000))

            cola.encolarTranscripcion(audio, opciones.copy(conHablantes = true), null, null, hablantes = OpcionesHablantes(), baseId = base)
            val reconocida = esperar(cola, audio, Trabajo.TIPO_HABLANTES)
            val nombres = hablantesDao.deTranscripcion(reconocida).map { it.nombre }
            println("Hablantes con voz conocida: $nombres (antes, el ${hId})")
            hablantesDao.olvidarVoz(vozId); hablantesDao.borrarVozSolo(vozId)
            assertTrue(nombre in nombres, "la voz conocida se reconoce: $nombres")
        } finally {
            app.cerrar()
        }
    }
}
