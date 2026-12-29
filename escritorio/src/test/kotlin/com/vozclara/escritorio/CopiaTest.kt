package com.vozclara.escritorio

import com.vozclara.app.datos.archivos.ArchivosAudio
import com.vozclara.app.datos.bd.AudioDao
import com.vozclara.app.datos.bd.OrigenAudio
import com.vozclara.app.datos.bd.Segmento
import com.vozclara.app.datos.bd.Transcripcion
import com.vozclara.app.datos.bd.TranscripcionDao
import com.vozclara.app.datos.copia.CopiaSeguridad
import com.vozclara.escritorio.di.Inyector
import com.vozclara.escritorio.ui.EstadoApp
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Fase E8: copia de seguridad en el PC con el formato del móvil (ZIP con la base de datos y los audios): exportar,
 * volver a importarla «añadiendo» (los repetidos se saltan) y «reemplazando» (queda igual que en la copia).
 */
class CopiaTest {
    @Test fun exportarEImportar() = runBlocking {
        val app = EstadoApp()
        try {
            val audio = app.importador.importarUno(File("../pruebas/audios/monologo.mp3"), null, OrigenAudio.IMPORTADO)
            val tdao = Inyector.obtener(TranscripcionDao::class.java)
            val t = tdao.insertar(Transcripcion(audioId = audio, motor = "prueba", modelo = "prueba"))
            tdao.insertarSegmentos(listOf(Segmento(transcripcionId = t, inicioMs = 0, finMs = 2_000, texto = "Copia de seguridad con eñe")))
            tdao.activar(t, audio, 2_000)
            val copia = Inyector.obtener(CopiaSeguridad::class.java)
            val zip = File.createTempFile("vozclara", ".zip")
            val m = zip.outputStream().use { copia.exportar(it, incluirModelos = false) {} }
            assertTrue(zip.length() > 100_000, "la copia lleva los audios")
            println("Copia: ${zip.length() / 1024} KB, manifiesto $m")

            // Añadir: todo lo de la copia ya está, así que no se añade nada.
            val r1 = zip.inputStream().use { copia.importar(it, reemplazar = false, antesDeReemplazar = {}, progreso = {}) }
            assertEquals(0, r1.anadidos); assertTrue(r1.repetidos >= 1)

            // Reemplazar: el audio de la copia vuelve con su texto y su archivo.
            val audios = Inyector.obtener(AudioDao::class.java)
            val antes = audios.todos().size
            val r2 = zip.inputStream().use { copia.importar(it, reemplazar = true, antesDeReemplazar = {}, progreso = {}) }
            val despues = audios.todos()
            assertEquals(antes, despues.size, "mismos audios tras reemplazar")
            val a = despues.first { it.nombre == "monologo" && it.duracionMs > 30_000 }
            val activa = tdao.observarActiva(a.id).first()
            assertTrue(despues.any { d -> tdao.observarActiva(d.id).first()?.let { x -> tdao.segmentos(x.id).any { "eñe" in it.texto } } == true })
            assertTrue(Inyector.obtener(ArchivosAudio::class.java).absoluta(a.rutaOriginal).isFile, "archivo del audio restaurado")
            println("Reemplazar: ${r2.anadidos} audios; activa ${activa?.id}")
            zip.delete(); Unit
        } finally { app.cerrar() }
    }
}
