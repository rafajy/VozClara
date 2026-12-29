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
    /** Enlaza (o copia) los archivos de un modelo ya descargado a la carpeta de modelos de la app de prueba. */
    private fun instalar(gestor: GestorModelos, id: String, origen: File) {
        val destino = gestor.archivo(id)
        val pares = if (origen.isDirectory) origen.listFiles()!!.map { it to File(destino, it.name) } else listOf(origen to destino)
        pares.forEach { (o, d) ->
            d.parentFile.mkdirs()
            if (!d.exists()) runCatching { Files.createLink(d.toPath(), o.toPath()) }.onFailure { o.copyTo(d) }
        }
        gestor.refrescar()
    }

    private fun transcribir(id: String, origen: File, fusion: Map<String, File> = emptyMap()) = runBlocking {
        if (!origen.exists() || fusion.values.any { !it.exists() }) { println("Sin modelos: se omite"); return@runBlocking }
        val app = EstadoApp()
        try {
            instalar(Inyector.obtener(GestorModelos::class.java), id, origen)
            fusion.forEach { (f, o) -> instalar(Inyector.obtener(GestorModelos::class.java), f, o) }
            val audio = app.importador.importarUno(File("../pruebas/audios/monologo.mp3"), null, OrigenAudio.IMPORTADO)
            val cola = Inyector.obtener(ColaTrabajos::class.java)
            cola.encolarTranscripcion(audio, OpcionesAsr(modelo = id, hilos = 4, fusion = fusion.keys.toList()), null, null)
            val fin = withTimeout(600_000) {
                cola.ultimo(audio, Trabajo.TIPO_TRANSCRIBIR).first { it != null && it.estado in setOf(Trabajo.HECHO, Trabajo.ERROR, Trabajo.CANCELADO) }
            }!!
            assertEquals(Trabajo.HECHO, fin.estado, "trabajo: ${fin.estado} ${fin.error}")
            val texto = Inyector.obtener(TranscripcionDao::class.java).segmentos(fin.resultadoId!!).joinToString(" ") { it.texto }
            println("Transcripción ($id): $texto")
            assertTrue(texto.length > 200, "texto corto: $texto")
            assertTrue("presupuesto" in texto.lowercase(), "falta «presupuesto»: $texto")
        } finally {
            app.cerrar()
        }
    }

    @Test fun whisperPorLaCola() = transcribir("ggml-base-q5_1", File("../build/modelos/ggml-base-q5_1.bin"))
    /** Transcripción fusionada (corrección 16): Parakeet de base y whisper base. */
    @Test fun fusionPorLaCola() = transcribir("parakeet-tdt-0.6b-v3-int8", File("../build/pc_parakeet"),
        mapOf("ggml-base-q5_1" to File("../build/modelos/ggml-base-q5_1.bin")))
    @Test fun parakeetPorLaCola() = transcribir("parakeet-tdt-0.6b-v3-int8", File("../build/pc_parakeet"))
}
