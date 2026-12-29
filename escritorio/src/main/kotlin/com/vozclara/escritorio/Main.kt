package com.vozclara.escritorio

import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import com.vozclara.escritorio.recursos.Res
import com.vozclara.escritorio.recursos.esc_titulo_ventana
import com.vozclara.escritorio.recursos.esc_ya_abierta
import com.vozclara.escritorio.datos.Carpetas
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getString
import com.vozclara.escritorio.sistema.Arranque
import com.vozclara.escritorio.ui.ContenidoVentana
import com.vozclara.escritorio.ui.EstadoApp
import com.vozclara.escritorio.ui.TemaEscritorio
import org.jetbrains.compose.resources.stringResource

fun main() {
    if (!Carpetas.bloquearInstancia()) {
        val texto = runBlocking { getString(Res.string.esc_ya_abierta) }
        javax.swing.JOptionPane.showMessageDialog(null, texto, "VozClara", javax.swing.JOptionPane.INFORMATION_MESSAGE)
        return
    }
    Arranque.prepararNativo()
    val app = EstadoApp()
    application {
        val ajustes by app.ajustes.collectAsState()
        val estado = rememberWindowState(size = DpSize(1200.dp, 800.dp), position = WindowPosition.PlatformDefault)
        Window(
            onCloseRequest = { app.cerrar(); exitApplication() },
            title = stringResource(Res.string.esc_titulo_ventana),
            state = estado,
            icon = remember { Arranque.icono() },
        ) {
            window.minimumSize = java.awt.Dimension(800, 560)
            TemaEscritorio(ajustes.tema, ajustes.apariencia) { ContenidoVentana(app) }
        }
    }
}
