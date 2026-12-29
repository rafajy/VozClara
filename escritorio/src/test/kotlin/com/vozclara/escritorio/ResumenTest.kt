package com.vozclara.escritorio

import com.vozclara.app.chat.GestorChat
import com.vozclara.app.datos.bd.ChatDao
import com.vozclara.app.datos.bd.MensajeChat
import com.vozclara.app.datos.bd.OrigenAudio
import com.vozclara.app.resumen.EleccionResumen
import com.vozclara.app.datos.bd.Resumen
import com.vozclara.app.datos.bd.ResumenDao
import com.vozclara.app.datos.bd.Segmento
import com.vozclara.app.datos.bd.Transcripcion
import com.vozclara.app.datos.bd.TranscripcionDao
import com.vozclara.app.motores.modelos.GestorModelos
import com.vozclara.app.resumen.ElementoResumen
import com.vozclara.app.resumen.PeticionResumen
import com.vozclara.app.trabajos.ColaTrabajos
import com.vozclara.escritorio.di.Inyector
import com.vozclara.escritorio.ui.EstadoApp
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Fase E7: resumen local en el PC con Gemma 4 E2B (LiteRT-LM para JVM, CPU) por la cola de Android. */
class ResumenTest {
    private val reunion = listOf(
        "Buenos días. Hoy hablamos del presupuesto de la feria de Valencia.",
        "Marta propone gastar doce mil euros en el estand y dos mil en publicidad.",
        "Luis prefiere reducir el estand a nueve mil euros para contratar a un azafato.",
        "Al final se acuerda un estand de diez mil euros y que Marta pida tres presupuestos antes del viernes.",
        "Luis preparará los folletos y la próxima reunión será el lunes a las diez.",
    )

    @Test fun resumenConGemma() = runBlocking {
        val gemma = File("../build/modelos/gemma-4-E2B-it.litertlm")
        org.junit.Assume.assumeTrue("Sin Gemma de prueba", gemma.isFile)
        val app = EstadoApp()
        try {
            val gestor = Inyector.obtener(GestorModelos::class.java)
            gestor.archivo("gemma-4-E2B-it").let { d -> d.parentFile.mkdirs(); if (!d.exists()) Files.createLink(d.toPath(), gemma.toPath()) }
            gestor.refrescar()
            val audio = app.importador.importarUno(File("../pruebas/audios/monologo.mp3"), null, OrigenAudio.IMPORTADO)
            val tdao = Inyector.obtener(TranscripcionDao::class.java)
            val t = tdao.insertar(Transcripcion(audioId = audio, motor = "prueba", modelo = "prueba"))
            tdao.insertarSegmentos(reunion.mapIndexed { i, x -> Segmento(transcripcionId = t, inicioMs = i * 6_000L, finMs = i * 6_000L + 5_500, texto = x) })
            tdao.activar(t, audio, 30_000)
            val p = PeticionResumen(local = "gemma-4-E2B-it", elementos = listOf(ElementoResumen.PUNTOS_CLAVE.name))
            val rdao = Inyector.obtener(ResumenDao::class.java)
            val id = rdao.insertar(Resumen(audioId = audio, transcripcionId = t, lote = System.currentTimeMillis(), plantilla = p.plantilla,
                tipo = p.tipo, extension = p.extension, peticionJson = Json.encodeToString(PeticionResumen.serializer(), p)))
            val inicio = System.currentTimeMillis()
            Inyector.obtener(ColaTrabajos::class.java).encolarResumen(id, audio)
            val r = withTimeout(1_200_000) {
                rdao.observarDe(audio).mapNotNull { l -> l.firstOrNull { it.id == id && it.estado != Resumen.EN_CURSO } }.first()
            }
            println("Resumen (${(System.currentTimeMillis() - inicio) / 1000} s, ${r.modelo}):\n${r.contenidoMd}")
            assertEquals(Resumen.HECHO, r.estado, "error: ${r.error}")
            assertTrue(r.contenidoMd.length > 80, "resumen corto")
            assertTrue(listOf("10.000", "diez mil", "10 000", "10000").any { it in r.contenidoMd.lowercase() }, "falta el acuerdo de 10.000 €")
        } finally { app.cerrar() }
    }

    /** Fase E7: chat con el audio en el PC (Gemma local): la respuesta sale del texto y lo cita. */
    @Test fun chatConGemma() = runBlocking {
        val gemma = File("../build/modelos/gemma-4-E2B-it.litertlm")
        org.junit.Assume.assumeTrue("Sin Gemma de prueba", gemma.isFile)
        val app = EstadoApp()
        try {
            val gestor = Inyector.obtener(GestorModelos::class.java)
            gestor.archivo("gemma-4-E2B-it").let { d -> d.parentFile.mkdirs(); if (!d.exists()) Files.createLink(d.toPath(), gemma.toPath()) }
            gestor.refrescar()
            val audio = app.importador.importarUno(File("../pruebas/audios/monologo.mp3"), null, OrigenAudio.IMPORTADO)
            val tdao = Inyector.obtener(TranscripcionDao::class.java)
            val t = tdao.insertar(Transcripcion(audioId = audio, motor = "prueba", modelo = "prueba"))
            tdao.insertarSegmentos(reunion.mapIndexed { i, x -> Segmento(transcripcionId = t, inicioMs = i * 6_000L, finMs = i * 6_000L + 5_500, texto = x) })
            tdao.activar(t, audio, 30_000)
            val chat = Inyector.obtener(GestorChat::class.java)
            val inicio = System.currentTimeMillis()
            chat.preguntar(audio, t, "¿Quién preparará los folletos y cuándo es la próxima reunión?", EleccionResumen.Local("gemma-4-E2B-it"))
            withTimeout(600_000) { chat.enCurso.first { audio !in it } }
            val r = Inyector.obtener(ChatDao::class.java).de(audio).last { it.rol == MensajeChat.IA }
            println("Chat (${(System.currentTimeMillis() - inicio) / 1000} s): ${r.texto}")
            assertEquals(MensajeChat.HECHO, r.estado, "error: ${r.error}")
            assertTrue("Luis" in r.texto && "lunes" in r.texto.lowercase(), r.texto)
        } finally { app.cerrar() }
    }
}
