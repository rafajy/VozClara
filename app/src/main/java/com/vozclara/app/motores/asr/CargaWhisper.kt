package com.vozclara.app.motores.asr

import com.vozclara.app.trabajos.Condiciones
import com.vozclara.nativo.Whisper

/**
 * Carga un modelo de whisper.cpp con los núcleos KleidiAI según Ajustes › Configuración de rendimiento (corrección 11).
 * [kleidiai] lo fija el laboratorio para comparar; null = el ajuste.
 */
fun cargarWhisper(ruta: String, kleidiai: Boolean? = null): Long = synchronized(Whisper) {
    Whisper.usarKleidiai(kleidiai ?: Condiciones.rendimiento.kleidiai)
    Whisper.cargar(ruta)
}
