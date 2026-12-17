package com.vozclara.nativo

/** Afinidad de CPU del hilo que llama (bloque 4): qué núcleos puede usar y cómo fijarlos. */
object NucleosCpu {
    init { Nativo.disponible() }

    /** Núcleos (índices de CPU) que el hilo actual puede usar ahora mismo. */
    external fun afinidad(): IntArray

    /** Fija la afinidad del hilo actual (los hilos que cree después la heredan). false si no se pudo. */
    external fun fijarAfinidad(cpus: IntArray): Boolean
}
