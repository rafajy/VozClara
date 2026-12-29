package android.util

/**
 * Sustituto de escritorio de android.util.Log para el código compartido con la app Android: escribe en la salida de
 * errores con la etiqueta (en el PC no hay logcat). Nunca se registran claves (misma regla que en Android).
 */
object Log {
    private fun escribir(nivel: Char, etiqueta: String?, mensaje: String?, t: Throwable? = null): Int {
        // De la excepción, solo la clase: el mensaje de un error de la nube puede repetir parte de la clave.
        System.err.println("$nivel/$etiqueta: $mensaje" + (t?.let { " (${it.javaClass.name})" } ?: ""))
        return 0
    }
    @JvmStatic fun v(etiqueta: String?, mensaje: String): Int = 0
    @JvmStatic fun d(etiqueta: String?, mensaje: String): Int = 0
    @JvmStatic fun i(etiqueta: String?, mensaje: String): Int = escribir('I', etiqueta, mensaje)
    @JvmStatic fun w(etiqueta: String?, mensaje: String): Int = escribir('W', etiqueta, mensaje)
    @JvmStatic fun w(etiqueta: String?, mensaje: String?, t: Throwable?): Int = escribir('W', etiqueta, mensaje, t)
    @JvmStatic fun e(etiqueta: String?, mensaje: String): Int = escribir('E', etiqueta, mensaje)
    @JvmStatic fun e(etiqueta: String?, mensaje: String?, t: Throwable?): Int = escribir('E', etiqueta, mensaje, t)
}
