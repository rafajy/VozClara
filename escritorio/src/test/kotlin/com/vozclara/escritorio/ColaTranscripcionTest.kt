package com.vozclara.escritorio

import com.vozclara.app.datos.bd.OrigenAudio
import com.vozclara.app.datos.bd.TranscripcionDao
import com.vozclara.app.datos.bd.Trabajo
import com.vozclara.app.motores.asr.OpcionesAsr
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
 * Fase E4, de punta a punta: la cola de Android encola una transcripción local, el TranscripcionWorker de Android la
 * hace con whisper.cpp (x86_64) y quedan los segmentos en la base de datos. Usa el modelo base ya descargado en
 * build/modelos (pruebas en el PC de la versión Android); si no está, la prueba no hace nada.
 */
class ColaTranscripcionTest {
    @Test fun transcripcionLocalPorLaCola() = runBlocking {
        val modelo = File("../build/modelos/ggml-base-q5_1.bin")
        if (!modelo.isFile) { println("Sin ${modelo.path}: se omite"); return@runBlocking }
        val app = EstadoApp()
        try {
            val gestor = Inyector.obtener(GestorModelos::class.java)
            val destino = gestor.archivo("ggml-base-q5_1")
            if (!destino.exists()) runCatching { Files.createLink(destino.toPath(), modelo.toPath()) }.onFailure { modelo.copyTo(destino) }
            gestor.refrescar()
            val id = app.importador.importarUno(File("../pruebas/audios/monologo.mp3"), null, OrigenAudio.IMPORTADO)
            val cola = Inyector.obtener(ColaTrabajos::class.java)
            cola.encolarTranscripcion(id, OpcionesAsr(modelo = "ggml-base-q5_1", hilos = 4), null, null)
            val fin = withTimeout(600_000) {
                cola.ultimo(id, Trabajo.TIPO_TRANSCRIBIR).first { it != null && it.estado in setOf(Trabajo.HECHO, Trabajo.ERROR, Trabajo.CANCELADO) }
            }!!
            assertEquals(Trabajo.HECHO, fin.estado, "trabajo: ${fin.estado} ${fin.error}")
            val dao = Inyector.obtener(TranscripcionDao::class.java)
            val texto = dao.segmentos(fin.resultadoId!!).joinToString(" ") { it.texto }
            println("Transcripción: $texto")
            assertTrue(texto.length > 200, "texto corto: $texto")
        } finally {
            app.cerrar()
        }
    }
}
