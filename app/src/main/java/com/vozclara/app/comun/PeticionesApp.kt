package com.vozclara.app.comun

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/** Peticiones que llegan de fuera de la interfaz (acceso directo, mosaico, notificación, «Compartir con»). */
enum class Peticion {
    /** Abrir Grabar e importar y empezar a grabar. */
    GRABAR,
    /** Abrir Grabar e importar (p. ej., desde la notificación o tras compartir archivos). */
    ABRIR_GRABAR,
    /** Abrir Texto del audio activo (notificación «Transcripción lista»). */
    ABRIR_TEXTO,
    /** Abrir Transcribir (notificación de progreso o de error). */
    ABRIR_TRANSCRIBIR,
    /** Abrir Tratar (notificación de progreso o de error del tratamiento). */
    ABRIR_TRATAR,
    ABRIR_RESUMIR,
}

@Singleton
class PeticionesApp @Inject constructor() {
    private val _navegar = MutableStateFlow<Peticion?>(null)
    /** Navegación pendiente: la consume la barra de navegación. */
    val navegar: StateFlow<Peticion?> = _navegar.asStateFlow()

    private val _grabar = MutableStateFlow(false)
    /** Empezar a grabar en cuanto se abra la pantalla Grabar (la consume esa pantalla). */
    val grabar: StateFlow<Boolean> = _grabar.asStateFlow()

    fun pedir(p: Peticion) {
        if (p == Peticion.GRABAR) _grabar.value = true
        _navegar.value = p
    }

    fun navegacionHecha() { _navegar.value = null }
    fun grabarHecho() { _grabar.value = false }
}
