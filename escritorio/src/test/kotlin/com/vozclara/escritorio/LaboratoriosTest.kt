package com.vozclara.escritorio

import com.vozclara.app.datos.bd.AudioDao
import com.vozclara.app.datos.bd.OrigenAudio
import com.vozclara.app.datos.bd.Segmento
import com.vozclara.app.datos.bd.Transcripcion
import com.vozclara.app.datos.bd.TranscripcionDao
import com.vozclara.app.motores.hablantes.MotorHablantesLocal
import com.vozclara.app.motores.laboratorio.LaboratorioHablantes
import com.vozclara.app.motores.laboratorio.LaboratorioModelos
import com.vozclara.app.motores.laboratorio.LaboratorioResumenes
import com.vozclara.app.motores.laboratorio.PeticionLab
import com.vozclara.app.motores.laboratorio.PeticionLabHablantes
import com.vozclara.app.motores.laboratorio.PeticionLabResumenes
import com.vozclara.app.motores.modelos.GestorModelos
import com.vozclara.escritorio.di.Inyector
import com.vozclara.escritorio.ui.EstadoApp
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Fase E9: los tres laboratorios de Android en el PC, con modelos de verdad (si no están descargados, no hacen nada). */
class LaboratoriosTest {
    private fun instalar(id: String, origen: File) {
        val gestor = Inyector.obtener(GestorModelos::class.java)
        val destino = gestor.archivo(id)
        val pares = if (origen.isDirectory) origen.listFiles()!!.map { it to File(destino, it.name) } else listOf(origen to destino)
        pares.forEach { (o, d) -> d.parentFile.mkdirs(); if (!d.exists()) runCatching { Files.createLink(d.toPath(), o.toPath()) }.onFailure { o.copyTo(d) } }
        gestor.refrescar()
    }

    /** Espera a que el laboratorio empiece y termine. */
    private suspend fun <T> esperar(estado: StateFlow<T>, enCurso: (T) -> Boolean, maxMs: Long): T = withTimeout(maxMs) {
        withTimeout(20_000) { estado.first { enCurso(it) } }
        estado.first { !enCurso(it) }
    }

    private val whisper = File("../build/modelos/ggml-base-q5_1.bin")
    private val parakeet = File("../build/pc_parakeet")
    private val campplus = File("../build/pc_hablantes/3dspeaker_speech_campplus_sv_zh_en_16k-common_advanced.onnx")
    private val gemma = File("../build/modelos/gemma-4-E2B-it.litertlm")

    @Test fun transcripcionConMatrizYFusion() = runBlocking {
        org.junit.Assume.assumeTrue("Sin modelos", whisper.isFile && parakeet.isDirectory)
        val app = EstadoApp()
        try {
            instalar("ggml-base-q5_1", whisper); instalar("parakeet-tdt-0.6b-v3-int8", parakeet)
            val id = app.importador.importarUno(File("../pruebas/audios/monologo.mp3"), null, OrigenAudio.IMPORTADO)
            val audio = Inyector.obtener(AudioDao::class.java).obtener(id)!!
            val lab = Inyector.obtener(LaboratorioModelos::class.java)
            lab.empezar(PeticionLab(audio, duracionS = 30, grabacion = listOf("ggml-base-q5_1", "parakeet-tdt-0.6b-v3-int8"), vivo = emptyList(),
                matriz = true, fusion = true))
            val e = esperar(lab.estado, { it.enCurso }, 600_000)
            e.resultados.forEach { println("${it.nombre} [${it.tipo}] ${"%.1f".format(it.segundos)} s, ×${"%.1f".format(it.velocidad)}, error ${it.wer}: ${it.error ?: it.texto.take(80)}") }
            println("Referencia: ${e.referencia}; matriz: ${e.matriz?.nombres} ${e.matriz?.errores}")
            assertNull(e.error, "error del laboratorio")
            assertTrue(e.resultados.none { it.error != null }, "algún modelo falló")
            assertEquals(3, e.resultados.size, "dos modelos y la fusión")
            assertTrue(e.resultados.count { it.wer != null } >= 2, "error frente a la referencia")
            assertTrue((e.matriz?.nombres?.size ?: 0) >= 2, "matriz de errores")
        } finally { app.cerrar() }
    }

    /** Cerrar la app con un laboratorio en marcha: se para, se espera a que suelte el modelo y la barra queda vacía. */
    @Test fun cerrarConLaboratorioEnMarcha() = runBlocking {
        org.junit.Assume.assumeTrue("Sin modelos", whisper.isFile && parakeet.isDirectory)
        val app = EstadoApp()
        val registro = Inyector.obtener(com.vozclara.app.motores.laboratorio.RegistroLaboratorios::class.java)
        instalar("ggml-base-q5_1", whisper); instalar("parakeet-tdt-0.6b-v3-int8", parakeet)
        val id = app.importador.importarUno(File("../pruebas/audios/monologo.mp3"), null, OrigenAudio.IMPORTADO)
        val audio = Inyector.obtener(AudioDao::class.java).obtener(id)!!
        val lab = Inyector.obtener(LaboratorioModelos::class.java)
        lab.empezar(PeticionLab(audio, duracionS = 30, grabacion = listOf("ggml-base-q5_1", "parakeet-tdt-0.6b-v3-int8"), vivo = emptyList()))
        withTimeout(20_000) { app.laboratorios.first { it.isNotEmpty() } }
        val inicio = System.currentTimeMillis()
        app.cerrar()
        println("Cerrar con el laboratorio en marcha: ${System.currentTimeMillis() - inicio} ms")
        assertTrue(registro.activos.value.isEmpty(), "el laboratorio sigue apuntado")
        assertTrue(!lab.estado.value.enCurso, "el laboratorio sigue en curso")
    }

    @Test fun hablantes() = runBlocking {
        org.junit.Assume.assumeTrue("Sin CAM++", campplus.isFile)
        val app = EstadoApp()
        try {
            instalar("campplus-sv-zh-en-advanced", campplus)
            val id = app.importador.importarUno(File("../pruebas/audios/conversacion_3voces.wav"), null, OrigenAudio.IMPORTADO)
            val audio = Inyector.obtener(AudioDao::class.java).obtener(id)!!
            val lab = Inyector.obtener(LaboratorioHablantes::class.java)
            lab.empezar(PeticionLabHablantes(audio, duracionS = 60, huellas = listOf("campplus-sv-zh-en-advanced"),
                segmentaciones = listOf(MotorHablantesLocal.SEGMENTACION_INCLUIDA), reales = 3))
            val e = esperar(lab.estado, { it.enCurso }, 600_000)
            e.resultados.forEach { println("${it.nombre}: ${it.hablantes} voces, ${it.turnos} turnos, ${"%.1f".format(it.segundos)} s, discrepancia ${it.discrepancia}: ${it.error ?: ""}") }
            assertNull(e.error, "error del laboratorio")
            val r = e.resultados.single()
            assertNull(r.error)
            assertTrue(r.hablantes in 2..5, "voces encontradas: ${r.hablantes}")
        } finally { app.cerrar() }
    }

    @Test fun resumenes() = runBlocking {
        org.junit.Assume.assumeTrue("Sin Gemma", gemma.isFile)
        val app = EstadoApp()
        try {
            instalar("gemma-4-E2B-it", gemma)
            val id = app.importador.importarUno(File("../pruebas/audios/monologo.mp3"), null, OrigenAudio.IMPORTADO)
            val tdao = Inyector.obtener(TranscripcionDao::class.java)
            val t = tdao.insertar(Transcripcion(audioId = id, motor = "prueba", modelo = "prueba"))
            val reunion = listOf(
                "Buenos días. Hoy hablamos del presupuesto de la feria de Valencia.",
                "Marta propone gastar doce mil euros en el estand y dos mil en publicidad.",
                "Al final se acuerda un estand de diez mil euros y que Marta pida tres presupuestos antes del viernes.",
                "Luis preparará los folletos y la próxima reunión será el lunes a las diez.",
            )
            tdao.insertarSegmentos(reunion.mapIndexed { i, x -> Segmento(transcripcionId = t, inicioMs = i * 6_000L, finMs = i * 6_000L + 5_500, texto = x) })
            tdao.activar(t, id, 30_000)
            val audio = Inyector.obtener(AudioDao::class.java).obtener(id)!!
            val lab = Inyector.obtener(LaboratorioResumenes::class.java)
            lab.empezar(PeticionLabResumenes(audio, minutos = 0, modelos = listOf(LaboratorioResumenes.LOCAL + "gemma-4-E2B-it")))
            val e = esperar(lab.estado, { it.enCurso }, 900_000)
            e.resultados.forEach { println("${it.nombre}: ${"%.1f".format(it.segundos)} s, ${it.palabras} palabras, cobertura ${it.cobertura}, ajena ${it.ajena}: ${it.error ?: it.texto.take(200)}") }
            assertNull(e.error, "error del laboratorio")
            val r = e.resultados.single()
            assertNull(r.error)
            assertTrue(r.palabras > 10 && (r.cobertura ?: 0f) > 0.3f, "resumen útil")
        } finally { app.cerrar() }
    }
}
