package com.vozclara.nativo

/**
 * Mejora de voz por IA con DPDFNet en C++ (API C de ONNX Runtime, la que trae sherpa-onnx; corrección 9): el mismo
 * cálculo que el `OfflineSpeechDenoiser` de sherpa-onnx 2.0.4 (comprobado en el PC: 132 dB de parecido), pero con
 * varias redes que comparten los pesos. Cada red, de un hilo, la usa un solo hilo a la vez.
 */
object MejoraIa {
    init { Nativo.disponible() }

    /** Carga el modelo con [redes] redes; 0 si no se puede (se usa entonces sherpa-onnx). */
    external fun crear(modelo: String, redes: Int): Long

    /** Frecuencia de muestreo del modelo. */
    external fun frecuencia(mejora: Long): Int

    /** [muestras] (a la frecuencia del modelo) mejoradas con la red [red]; null si falla. */
    external fun procesar(mejora: Long, red: Int, muestras: FloatArray, limiteDb: Float): FloatArray?

    external fun liberar(mejora: Long)

    /**
     * [canal] con la reducción de ruido que la red aplicó a [mezcla] (salida [mejorada], alineada): una sola pasada de
     * la red para un audio estéreo.
     */
    external fun mascara(mezcla: FloatArray, mejorada: FloatArray, canal: FloatArray, fs: Int): FloatArray?
}
