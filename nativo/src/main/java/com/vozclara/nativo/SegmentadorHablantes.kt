package com.vozclara.nativo

/**
 * Segmentación de hablantes con pyannote 3.0 en C++ (API C de ONNX Runtime, la que trae sherpa-onnx): tramos de voz
 * cortados donde cambia el hablante, sin calcular huellas (bloque 3, H1). Audio de 16 kHz mono.
 */
object SegmentadorHablantes {
    init { Nativo.disponible() }

    /** Carga el modelo; 0 si no se puede (se usa entonces el diarizador de sherpa-onnx). */
    external fun crear(modelo: String, hilos: Int): Long

    /** Tramos [inicio, fin) en muestras, en pares; null si falla o se cancela. */
    external fun segmentar(segmentador: Long, muestras: FloatArray, oyente: OyenteDsp?): LongArray?

    external fun liberar(segmentador: Long)
}
