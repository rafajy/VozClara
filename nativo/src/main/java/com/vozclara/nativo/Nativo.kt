package com.vozclara.nativo

/** Puente con la librería C++ de VozClara (whisper.cpp y DSP en fases posteriores). */
object Nativo {
    /**
     * En el escritorio (Linux) la app indica la ruta exacta del .so en la propiedad [PROPIEDAD_RUTA]; en Android no
     * existe y se carga por nombre desde el APK.
     */
    private val cargada: Boolean = runCatching {
        val ruta = System.getProperty(PROPIEDAD_RUTA)
        if (ruta != null) System.load(ruta) else System.loadLibrary("vozclara_nativo")
    }.isSuccess

    const val PROPIEDAD_RUTA = "vozclara.nativo.ruta"

    /** true si la librería nativa se ha cargado (en el móvil arm64 siempre debería). */
    fun disponible(): Boolean = cargada

    external fun version(): String
    external fun sumar(a: Int, b: Int): Int
}
