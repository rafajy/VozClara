package com.vozclara.escritorio

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vozclara.app.comun.TemaApp
import com.vozclara.app.datos.ajustes.AjustesApariencia
import com.vozclara.escritorio.ui.ContenidoVentana
import com.vozclara.escritorio.ui.DestinoEscritorio
import com.vozclara.escritorio.ui.EstadoApp
import com.vozclara.escritorio.ui.TemaEscritorio
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlinx.coroutines.flow.first
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Pinta la ventana sin pantalla (Skia en memoria) y guarda capturas en build/capturas: así se revisa la interfaz
 * sin hacer capturas del escritorio del usuario. VOZCLARA_DATOS apunta a una carpeta temporal (build.gradle.kts).
 */
class CapturasTest {
    private fun capturar(
        nombre: String, tema: TemaApp, ancho: Int = 1200, destino: DestinoEscritorio = DestinoEscritorio.INICIO,
        seccion: com.vozclara.app.ajustes.SeccionAjustes = com.vozclara.app.ajustes.SeccionAjustes.APARIENCIA,
        secundaria: com.vozclara.escritorio.ui.Secundaria? = null,
        /** Tras el primer cuadro (los ViewModels de la pantalla ya existen). */
        trasPrimerCuadro: (EstadoApp) -> Unit = {},
        preparar: suspend (EstadoApp) -> Unit = {},
    ) {
        val app = EstadoApp()
        kotlinx.coroutines.runBlocking { preparar(app) }
        ImageComposeScene(ancho, 800, Density(1f)) {
            TemaEscritorio(tema, AjustesApariencia()) { ContenidoVentana(app, destino, seccionInicial = seccion, secundariaInicial = secundaria) }
        }.use { escena ->
            var imagen = escena.render(0)
            trasPrimerCuadro(app)
            for (t in 1..10) { imagen = escena.render(t * 50_000_000L); Thread.sleep(60) } // deja cargar textos y datos
            val png = imagen.encodeToData(EncodedImageFormat.PNG)!!.bytes
            val destino = File("build/capturas/$nombre.png").apply { parentFile.mkdirs(); writeBytes(png) }
            assertTrue(destino.length() > 10_000, "captura vacía: $nombre")
        }
        app.cerrar()
    }

    @Test fun inicioClaro() = capturar("inicio_claro", TemaApp.CLARO)
    @Test fun inicioOscuro() = capturar("inicio_oscuro", TemaApp.OSCURO)
    @Test fun grabarAvanzado() {
        val app = EstadoApp()
        app.cambiarModo(com.vozclara.app.comun.ModoUso.AVANZADO)
        app.cerrar()
        capturar("grabar_avanzado", TemaApp.CLARO, destino = DestinoEscritorio.GRABAR)
        val app2 = EstadoApp(); app2.cambiarModo(com.vozclara.app.comun.ModoUso.SIMPLE); app2.cerrar()
    }
    /** Fase E3: la pantalla Tratar de Android en la ventana, con un audio importado como activo (modo Avanzado). */
    @Test fun tratarAvanzado() = capturar("tratar_avanzado", TemaApp.CLARO, destino = DestinoEscritorio.TRATAR) { app ->
        app.cambiarModo(com.vozclara.app.comun.ModoUso.AVANZADO)
        val id = app.importador.importarUno(File("../pruebas/audios/monologo.mp3"), null, com.vozclara.app.datos.bd.OrigenAudio.IMPORTADO)
        app.cambiarAudioActivo(id)
        kotlinx.coroutines.withTimeout(5_000) { app.ajustes.first { it.audioActivoId == id && it.modo == com.vozclara.app.comun.ModoUso.AVANZADO } }
    }
    /** Fase E4: Transcribir de Android con un audio activo (modo Avanzado). */
    @Test fun transcribirAvanzado() = capturar("transcribir_avanzado", TemaApp.CLARO, destino = DestinoEscritorio.TRANSCRIBIR) { app ->
        app.cambiarModo(com.vozclara.app.comun.ModoUso.AVANZADO)
        val id = app.importador.importarUno(File("../pruebas/audios/monologo.mp3"), null, com.vozclara.app.datos.bd.OrigenAudio.IMPORTADO)
        app.cambiarAudioActivo(id)
        kotlinx.coroutines.withTimeout(5_000) { app.ajustes.first { it.audioActivoId == id && it.modo == com.vozclara.app.comun.ModoUso.AVANZADO } }
    }
    /** Fase E5: Ajustes › Modelos de hablantes (catálogo, descargas y elección). */
    @Test fun ajustesHablantes() = capturar("ajustes_hablantes", TemaApp.CLARO, destino = DestinoEscritorio.AJUSTES,
        seccion = com.vozclara.app.ajustes.SeccionAjustes.MODELOS_HABLANTES)
    /** Fase E6: Búsqueda global (sin acentos) con resultados en la transcripción. */
    @Test fun busqueda() = capturar("busqueda", TemaApp.CLARO, secundaria = com.vozclara.escritorio.ui.Secundaria.BUSQUEDA,
        trasPrimerCuadro = { app ->
            @Suppress("RestrictedApi")
            val vm = app.almacenViewModels["androidx.lifecycle.ViewModelProvider.DefaultKey:" + com.vozclara.app.busqueda.BusquedaViewModel::class.java.canonicalName]
                as com.vozclara.app.busqueda.BusquedaViewModel
            vm.escribir("nunez")
        }) { app ->
        val audio = app.importador.importarUno(File("../pruebas/audios/monologo.mp3"), null, com.vozclara.app.datos.bd.OrigenAudio.IMPORTADO)
        val dao = com.vozclara.escritorio.di.Inyector.obtener(com.vozclara.app.datos.bd.TranscripcionDao::class.java)
        val t = dao.insertar(com.vozclara.app.datos.bd.Transcripcion(audioId = audio, motor = "prueba", modelo = "prueba"))
        dao.insertarSegmentos(listOf("Bienvenidos a la reunión.", "Señora Núñez, ¿cuándo empezará la campaña?").mapIndexed { i, x ->
            com.vozclara.app.datos.bd.Segmento(transcripcionId = t, inicioMs = i * 4_000L, finMs = i * 4_000L + 3_500, texto = x)
        })
        dao.activar(t, audio, 8_000)
    }
    @Test fun ajustesVentanaMinima() = capturar("ajustes_800", TemaApp.CLARO, ancho = 800, destino = DestinoEscritorio.AJUSTES)
    /** Fase E5: Texto de Android con hablantes (la conversación de 3 voces transcrita por la cola, modo Avanzado). */
    @Test fun textoHablantes() {
        val huella = File("../build/pc_hablantes/3dspeaker_speech_campplus_sv_zh_en_16k-common_advanced.onnx")
        val asr = File("../build/modelos/ggml-base-q5_1.bin")
        org.junit.Assume.assumeTrue("Sin modelos de prueba", huella.isFile && asr.isFile)
        capturar("texto_hablantes", TemaApp.CLARO, destino = DestinoEscritorio.TEXTO) { app ->
            val di = com.vozclara.escritorio.di.Inyector
            val gestor = di.obtener(com.vozclara.app.motores.modelos.GestorModelos::class.java)
            for ((o, id) in listOf(huella to "campplus-sv-zh-en-advanced", asr to "ggml-base-q5_1")) {
                val d = gestor.archivo(id); d.parentFile.mkdirs(); if (!d.exists()) java.nio.file.Files.createLink(d.toPath(), o.toPath())
            }
            gestor.refrescar()
            app.cambiarModo(com.vozclara.app.comun.ModoUso.AVANZADO)
            val id = app.importador.importarUno(File("../pruebas/audios/conversacion_3voces.wav"), null, com.vozclara.app.datos.bd.OrigenAudio.IMPORTADO)
            val cola = di.obtener(com.vozclara.app.trabajos.ColaTrabajos::class.java)
            cola.encolarTranscripcion(id, com.vozclara.app.motores.asr.OpcionesAsr(modelo = "ggml-base-q5_1", hilos = 4, conHablantes = true), null, null,
                hablantes = com.vozclara.app.motores.hablantes.OpcionesHablantes())
            kotlinx.coroutines.withTimeout(600_000) {
                cola.ultimo(id, com.vozclara.app.datos.bd.Trabajo.TIPO_TRANSCRIBIR).first { it?.estado == com.vozclara.app.datos.bd.Trabajo.HECHO }
            }
            app.cambiarAudioActivo(id)
            kotlinx.coroutines.withTimeout(5_000) { app.ajustes.first { it.audioActivoId == id } }
        }
    }
}
