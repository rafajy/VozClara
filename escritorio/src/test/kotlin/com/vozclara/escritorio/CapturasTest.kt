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
        preparar: suspend (EstadoApp) -> Unit = {},
    ) {
        val app = EstadoApp()
        kotlinx.coroutines.runBlocking { preparar(app) }
        ImageComposeScene(ancho, 800, Density(1f)) {
            TemaEscritorio(tema, AjustesApariencia()) { ContenidoVentana(app, destino) }
        }.use { escena ->
            var imagen = escena.render(0)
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
    @Test fun ajustesVentanaMinima() = capturar("ajustes_800", TemaApp.CLARO, ancho = 800, destino = DestinoEscritorio.AJUSTES)
}
