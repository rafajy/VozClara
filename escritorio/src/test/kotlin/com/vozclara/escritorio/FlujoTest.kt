package com.vozclara.escritorio

import com.vozclara.app.datos.bd.OrigenAudio
import com.vozclara.app.datos.bd.Resumen
import com.vozclara.app.datos.bd.ResumenDao
import com.vozclara.app.datos.bd.Trabajo
import com.vozclara.app.datos.bd.TrabajoDao
import com.vozclara.app.datos.bd.TranscripcionDao
import com.vozclara.app.motores.modelos.GestorModelos
import com.vozclara.escritorio.di.Inyector
import com.vozclara.escritorio.ui.EstadoApp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Fase E8: «Hacerlo todo» en el PC: mejorar → transcribir con hablantes → resumir, en cadena por la cola. */
class FlujoTest {
    /** Ajustes › Generales › «Al terminar de grabar o importar: Transcribir»: importar encola la transcripción. */
    @Test fun accionTrasImportar() = runBlocking {
        val app = EstadoApp()
        try {
            val repo = Inyector.obtener(com.vozclara.app.datos.ajustes.RepositorioAjustes::class.java)
            repo.cambiarGenerales { it.copy(accionTras = com.vozclara.app.datos.ajustes.AccionTras.TRANSCRIBIR) }
            Inyector.obtener(com.vozclara.app.comun.EstadoGlobal::class.java).ajustes
                .first { it?.generales?.accionTras == com.vozclara.app.datos.ajustes.AccionTras.TRANSCRIBIR }
            app.importador.importar(listOf(File("../pruebas/audios/monologo.mp3")))
            val trabajos = Inyector.obtener(TrabajoDao::class.java)
            val t = withTimeout(60_000) { trabajos.observarActivos().first { l -> l.any { it.tipo == Trabajo.TIPO_TRANSCRIBIR } } }
            println("Tras importar: ${t.map { it.tipo }}")
            // Sin modelo descargado el trabajo fallará: se cancela para no dejar nada en marcha.
            t.forEach { Inyector.obtener(com.vozclara.app.trabajos.ColaTrabajos::class.java).cancelar(it.id) }
            repo.cambiarGenerales { it.copy(accionTras = com.vozclara.app.datos.ajustes.AccionTras.NADA) }
            Unit
        } finally { app.cerrar() }
    }

    @Test fun hacerloTodo() = runBlocking {
        val modelos = mapOf(
            "ggml-base-q5_1" to File("../build/modelos/ggml-base-q5_1.bin"),
            "campplus-sv-zh-en-advanced" to File("../build/pc_hablantes/3dspeaker_speech_campplus_sv_zh_en_16k-common_advanced.onnx"),
            "gemma-4-E2B-it" to File("../build/modelos/gemma-4-E2B-it.litertlm"),
        )
        org.junit.Assume.assumeTrue("Sin modelos de prueba", modelos.values.all { it.isFile })
        val app = EstadoApp()
        try {
            val gestor = Inyector.obtener(GestorModelos::class.java)
            modelos.forEach { (id, f) -> gestor.archivo(id).let { d -> d.parentFile.mkdirs(); if (!d.exists()) Files.createLink(d.toPath(), f.toPath()) } }
            gestor.refrescar()
            val audio = app.importador.importarUno(File("../pruebas/audios/conversacion_3voces.wav"), null, OrigenAudio.IMPORTADO)
            val inicio = System.currentTimeMillis()
            app.hacerloTodo(audio)
            val resumenes = Inyector.obtener(ResumenDao::class.java)
            val trabajos = Inyector.obtener(TrabajoDao::class.java)
            val r = withTimeout(1_500_000) {
                while (true) {
                    val l = resumenes.observarDe(audio).first().firstOrNull { it.estado != Resumen.EN_CURSO }
                    if (l != null) return@withTimeout l
                    // Si un paso falla, la cadena se detiene: se ve en sus trabajos.
                    val fallido = trabajos.observarActivos().first().isEmpty() &&
                        listOf(Trabajo.TIPO_TRATAR, Trabajo.TIPO_TRANSCRIBIR).any { t ->
                            Inyector.obtener(com.vozclara.app.trabajos.ColaTrabajos::class.java).ultimo(audio, t).first()?.estado == Trabajo.ERROR
                        }
                    check(!fallido) { "un paso de la cadena falló" }
                    delay(2_000)
                }
                @Suppress("UNREACHABLE_CODE") error("")
            }
            val t = Inyector.obtener(TranscripcionDao::class.java).observarActiva(audio).first()!!
            println("Hacerlo todo (${(System.currentTimeMillis() - inicio) / 1000} s): fuente ${t.fuente}, hablantes ${t.conHablantes}, resumen ${r.estado}:\n${r.contenidoMd.take(500)}")
            assertEquals(Resumen.HECHO, r.estado, "resumen: ${r.error}")
            assertTrue(t.conHablantes, "transcripción con hablantes")
        } finally { app.cerrar() }
    }
}
