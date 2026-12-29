package com.vozclara.app.comun.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.input.key.Key

/**
 * Atajos de teclado de las pantallas (Ctrl+F, Ctrl+Z…). En el PC la ventana pasa cada tecla a [manejar]; en Android
 * nadie lo llama y los atajos registrados no hacen nada (un teclado físico sigue funcionando en los campos de texto).
 * Se atiende el registrado más recientemente que esté activo, como los BackHandler.
 */
object Atajos {
    private class Entrada(val tecla: Key, val ctrl: Boolean, val mayus: Boolean, val activo: () -> Boolean, val accion: () -> Unit)
    private val lista = mutableListOf<Entrada>()

    /** true si algún atajo atendió la combinación. */
    fun manejar(tecla: Key, ctrl: Boolean, mayus: Boolean): Boolean {
        val e = synchronized(lista) { lista.lastOrNull { it.tecla == tecla && it.ctrl == ctrl && it.mayus == mayus && it.activo() } } ?: return false
        e.accion(); return true
    }

    @Composable
    fun Registrar(tecla: Key, ctrl: Boolean = true, mayus: Boolean = false, activo: Boolean = true, accion: () -> Unit) {
        val a = rememberUpdatedState(activo)
        val f = rememberUpdatedState(accion)
        DisposableEffect(tecla, ctrl, mayus) {
            val e = Entrada(tecla, ctrl, mayus, { a.value }, { f.value() })
            synchronized(lista) { lista += e }
            onDispose { synchronized(lista) { lista -= e } }
        }
    }
}
