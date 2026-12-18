package com.vozclara.app.trabajos

import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference

/**
 * Publica el avance de un trabajo (fila de Trabajos y notificación) en un hilo propio (corrección 8). Antes se hacía
 * en el hilo que calcula (el de whisper, Parakeet o el DSP), que se quedaba parado en cada actualización esperando a la
 * base de datos y al sistema (la notificación pasa por otro proceso, más lento con la pantalla apagada). Si llegan
 * avances mientras se publica uno, solo se publica el último.
 */
class PublicadorAvance(private val publicar: (Any) -> Unit) {
    private val pendiente = AtomicReference<Any?>(null)
    private val hilo = Executors.newSingleThreadExecutor { r -> Thread(r, "VozClaraAvance").apply { isDaemon = true } }

    fun enviar(avance: Any) {
        if (pendiente.getAndSet(avance) == null) {
            runCatching { hilo.execute { pendiente.getAndSet(null)?.let { a -> runCatching { publicar(a) } } } }
        }
    }

    /**
     * Deja de publicar y espera a que acabe la publicación en curso (como mucho 5 s). Llamarlo **antes** de escribir el
     * estado final del trabajo, para que un avance atrasado no lo vuelva a poner «en curso». Lo pendiente se descarta.
     */
    fun cerrar() {
        // Sin interrumpir: una escritura de Room interrumpida a medias seguiría en su hilo y podría acabar después del
        // estado final. Se descarta lo pendiente y se espera a la publicación en curso.
        pendiente.set(null)
        hilo.shutdown()
        runCatching { hilo.awaitTermination(5, java.util.concurrent.TimeUnit.SECONDS) }
    }
}
