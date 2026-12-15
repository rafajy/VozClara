package com.vozclara.nativo

/** Recibe el avance (0–1) de una operación; devolver false la cancela. Se llama en el hilo que la ejecuta. */
fun interface OyenteDsp {
    fun progreso(fraccion: Float): Boolean
}

/**
 * Tratamiento de audio en C++ (DSP clásico) sobre archivos PCM float32 intercalados sin cabecera (.f32).
 * Los tipos y el orden de los parámetros están en `nativo/src/main/cpp/dsp/efectos.h` (TipoEfecto).
 */
object Dsp {
    init { Nativo.disponible() }

    const val OK = 0L
    const val CANCELADO = 1L

    /**
     * Aplica una operación al tramo [inicio, fin) en muestras (inicio < 0 = todo el audio), con fundidos de unión de
     * [fundido] muestras. Devuelve [estado, pares de intervalos quitados…] (estado 0 = bien, 1 = cancelado, < 0 = error).
     */
    external fun aplicar(
        entrada: String, salida: String, frecuencia: Int, canales: Int, tipo: Int, parametros: FloatArray,
        inicio: Long, fin: Long, fundido: Int, oyente: OyenteDsp?,
    ): LongArray

    /**
     * Análisis del tramo: [LUFS, pico dBFS, ruido dBFS, voz dBFS, SNR dB, zumbido Hz (0 = no), prominencia del zumbido dB,
     * saturación %, clics por minuto], o null si falla o se cancela.
     */
    external fun analizar(entrada: String, frecuencia: Int, canales: Int, inicio: Long, fin: Long, oyente: OyenteDsp?): FloatArray?

    /** Silencios que quitaría «Recortar silencios»: [estado, pares inicio/fin en muestras…]. */
    external fun silencios(entrada: String, frecuencia: Int, canales: Int, parametros: FloatArray, inicio: Long, fin: Long): LongArray
}
