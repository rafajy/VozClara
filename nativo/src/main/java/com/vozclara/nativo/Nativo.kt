package com.vozclara.nativo

/** Puente con la librería C++ de VozClara (whisper.cpp y DSP en fases posteriores). */
object Nativo {
    private val cargada: Boolean = runCatching { System.loadLibrary("vozclara_nativo") }.isSuccess

    /** true si la librería nativa se ha cargado (en el móvil arm64 siempre debería). */
    fun disponible(): Boolean = cargada

    external fun version(): String
    external fun sumar(a: Int, b: Int): Int
}
