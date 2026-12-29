package dagger

/** Sustituto de escritorio de dagger.Lazy: el Inyector del PC lo resuelve al pedir el valor. */
fun interface Lazy<T> { fun get(): T }
