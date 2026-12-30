package com.vozclara.escritorio

import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.vozclara.escritorio.recursos.esc_cerrar_trabajos_titulo
import com.vozclara.escritorio.recursos.esc_cerrar_trabajos
import com.vozclara.escritorio.recursos.esc_cerrar_igualmente
import com.vozclara.escritorio.recursos.esc_cancelar
import com.vozclara.escritorio.recursos.esc_cerrar_guardando
import com.vozclara.escritorio.recursos.grabar_guardando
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

fun main(args: Array<String>) {
    if (!Carpetas.bloquearInstancia()) {
        val texto = runBlocking { getString(Res.string.esc_ya_abierta) }
        javax.swing.JOptionPane.showMessageDialog(null, texto, "VozClara", javax.swing.JOptionPane.INFORMATION_MESSAGE)
        return
    }
    Arranque.prepararNativo()
    val app = EstadoApp()
    // «Abrir con VozClara» (archivos pasados por el escritorio, %F en vozclara.desktop): se importan.
    val abiertos = args.map { java.io.File(it) }.filter { it.isFile }
    if (abiertos.isNotEmpty()) app.importador.importar(abiertos)
    // Acción «Grabar» del icono (vozclara.desktop › [Desktop Action Grabar]): empieza a grabar al abrir.
    val grabarAlAbrir = "--grabar" in args
    application {
        var cerrando by remember { mutableStateOf(false) }
        // Trabajos en curso (transcribir, resumir…): al cerrar se paran; se pide confirmación antes.
        val trabajos by remember { app.trabajosActivos() }.collectAsState(emptyList())
        val labs by app.laboratorios.collectAsState()
        val activos = trabajos.size + labs.size
        var confirmarCierre by remember { mutableStateOf(false) }
        val cerrarYa: () -> Unit = {
            if (!cerrando) {
                cerrando = true
                // Fuera del hilo de la interfaz: si se está guardando una grabación, la ventana sigue respondiendo y avisa.
                Thread({ app.cerrar(); exitApplication() }, "VozClara-cierre").start()
            }
        }
        // Ajustes › Privacidad › «Borrar todos los datos»: cerrar (sin preguntar por los trabajos), borrar y salir.
        DisposableEffect(app) {
            com.vozclara.escritorio.sistema.AccionesEscritorio.borrarTodo = {
                if (!cerrando) {
                    cerrando = true
                    Thread({ app.cerrar(); com.vozclara.escritorio.datos.Carpetas.borrarTodo(); exitApplication() }, "VozClara-borrar").start()
                }
            }
            onDispose { com.vozclara.escritorio.sistema.AccionesEscritorio.borrarTodo = {} }
        }
        val ajustes by app.ajustes.collectAsState()
        val estado = rememberWindowState(size = DpSize(1200.dp, 800.dp), position = WindowPosition.PlatformDefault)
        Window(
            onCloseRequest = { if (activos > 0 && !cerrando) confirmarCierre = true else cerrarYa() },
            title = stringResource(Res.string.esc_titulo_ventana),
            state = estado,
            icon = remember { Arranque.icono() },
            // Escape = «atrás» de Android (BackHandler): cierra lo último abierto.
            onPreviewKeyEvent = { e ->
                e.type == androidx.compose.ui.input.key.KeyEventType.KeyDown && e.key == androidx.compose.ui.input.key.Key.Escape &&
                    androidx.activity.compose.PilaAtras.atras()
            },
            // Atajos (Ctrl+F, Ctrl+Z…): después de que el elemento con el foco tenga su oportunidad (un campo de texto
            // deshace su propio texto con Ctrl+Z y no llega aquí).
            onKeyEvent = { e ->
                // Con Ctrl, o Supr suelta (un campo de texto con el foco la gasta antes y no llega aquí).
                e.type == androidx.compose.ui.input.key.KeyEventType.KeyDown &&
                    (e.isCtrlPressed || e.key == androidx.compose.ui.input.key.Key.Delete) &&
                    !com.vozclara.escritorio.sistema.BloqueoEscritorio.bloqueada &&
                    com.vozclara.app.comun.ui.Atajos.manejar(e.key, ctrl = e.isCtrlPressed, mayus = e.isShiftPressed)
            },
        ) {
            window.minimumSize = java.awt.Dimension(800, 560)
            TemaEscritorio(ajustes.tema, ajustes.apariencia, ajustes.colorDinamico) {
                ContenidoVentana(app, grabarAlAbrir = grabarAlAbrir)
                if (confirmarCierre) {
                    androidx.compose.material3.AlertDialog(
                        onDismissRequest = { confirmarCierre = false },
                        title = { androidx.compose.material3.Text(stringResource(Res.string.esc_cerrar_trabajos_titulo)) },
                        text = { androidx.compose.material3.Text(stringResource(Res.string.esc_cerrar_trabajos, activos)) },
                        confirmButton = {
                            androidx.compose.material3.TextButton(onClick = { confirmarCierre = false; cerrarYa() }) {
                                androidx.compose.material3.Text(stringResource(Res.string.esc_cerrar_igualmente))
                            }
                        },
                        dismissButton = {
                            androidx.compose.material3.TextButton(onClick = { confirmarCierre = false }) {
                                androidx.compose.material3.Text(stringResource(Res.string.esc_cancelar))
                            }
                        },
                    )
                }
                if (cerrando && app.grabacionOcupada()) {
                    androidx.compose.material3.AlertDialog(
                        onDismissRequest = {},
                        title = { androidx.compose.material3.Text(stringResource(Res.string.grabar_guardando)) },
                        text = { androidx.compose.material3.Text(stringResource(Res.string.esc_cerrar_guardando)) },
                        confirmButton = {},
                    )
                }
            }
        }
    }
    // Hilos que no son demonio (p. ej. de bibliotecas nativas) no deben dejar el proceso vivo tras cerrar la ventana.
    kotlin.system.exitProcess(0)
}
