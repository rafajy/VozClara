package com.vozclara.app.captura.grabacion

import android.util.Log
import com.vozclara.app.motores.asr.SegmentoAsr
import com.vozclara.app.motores.asr.vivo.MotorTranscripcionVivo
import com.vozclara.app.motores.asr.vivo.OyenteVivo
import com.vozclara.app.motores.asr.vivo.TextoVivo
import com.vozclara.app.motores.nube.ErrorNube
import com.vozclara.nativo.Remuestreador
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * Une la grabación con un motor en vivo. El hilo de captura solo copia el audio (mezclado a mono) a una cola;
 * un hilo propio carga el modelo o conecta, remuestrea a 16 kHz y se lo pasa al motor. Si el motor se retrasa
 * mucho, la cola descarta audio del vivo (nunca de la grabación) y luego se envía silencio de la misma duración
 * para que los tiempos sigan cuadrando con el audio.
 *
 * Solo ese hilo toca el motor (iniciar, enviar, terminar, cancelar): así no se libera memoria nativa
 * (VAD, whisper, WebSocket) mientras otro hilo la usa.
 */
class SesionVivo(
    private val motor: MotorTranscripcionVivo,
    private val frecuencia: Int,
    private val control: ControlGrabacion,
) {
    private val cola = ArrayBlockingQueue<FloatArray>(CAPACIDAD)
    private val descartadas = AtomicLong(0)
    @Volatile private var fin = false
    @Volatile private var cancelado = false
    @Volatile private var fallido = false
    @Volatile private var maxEsperaMs = 20_000L
    @Volatile private var resultado: List<SegmentoAsr> = emptyList()
    private val terminado = CountDownLatch(1)
    private val hilo = Thread({ bucle() }, "VozClara-vivo")

    val audioEnviadoMs: Long get() = motor.audioEnviadoMs

    fun arrancar() = hilo.start()

    /** Desde el hilo de captura: [buf] intercalado con [canales]; no bloquea. */
    fun alimentar(buf: FloatArray, n: Int, canales: Int) {
        if (fin || fallido) return
        val m = FloatArray(n / canales)
        if (canales == 1) System.arraycopy(buf, 0, m, 0, m.size)
        else for (i in m.indices) { var s = 0f; for (c in 0 until canales) s += buf[i * canales + c]; m[i] = s / canales }
        if (!cola.offer(m)) descartadas.addAndGet(m.size.toLong())
    }

    private fun bucle() {
        val oyente = object : OyenteVivo {
            override fun texto(t: TextoVivo) = control.publicarVivo { it.copy(confirmado = t.confirmado, provisional = t.provisional) }
            override fun error(clave: String, detalle: String) = control.publicarVivo { it.copy(error = clave) }
        }
        try {
            try {
                motor.iniciar(oyente)
            } catch (e: Throwable) {
                Log.w(TAG, "No se pudo iniciar la transcripción en vivo: ${(e as? ErrorNube)?.tipo ?: e.javaClass.simpleName}")
                fallido = true; cola.clear()
                control.publicarVivo { it.copy(preparando = false, error = (e as? ErrorNube)?.tipo?.name ?: e.message ?: "") }
                runCatching { motor.cancelar() }
                return
            }
            if (cancelado) { runCatching { motor.cancelar() }; return }
            control.publicarVivo { it.copy(preparando = false) }
            alimentarMotor()
            resultado = if (cancelado) { runCatching { motor.cancelar() }; emptyList() }
            else try { motor.terminar(maxEsperaMs) } catch (e: Throwable) { Log.w(TAG, "Fallo al terminar el vivo", e); emptyList() }
        } finally {
            terminado.countDown()
        }
    }

    private fun alimentarMotor() {
        val rem = if (frecuencia != 16_000) Remuestreador(frecuencia, 16_000) else null
        try {
            while (!cancelado) {
                val perdidas = descartadas.getAndSet(0)
                if (perdidas > 0) {
                    Log.w(TAG, "Transcripción en vivo retrasada: ${perdidas * 1000 / frecuencia} ms sin transcribir")
                    val silencio = FloatArray((perdidas * 16_000 / frecuencia).toInt())
                    motor.enviar(silencio, silencio.size)
                }
                val b = cola.poll(100, TimeUnit.MILLISECONDS)
                if (b == null) { if (fin) break else continue }
                val x = rem?.procesar(b) ?: b
                if (x.isNotEmpty()) motor.enviar(x, x.size)
            }
            if (!cancelado) rem?.terminar()?.let { if (it.isNotEmpty()) motor.enviar(it, it.size) }
        } catch (e: Throwable) {
            Log.w(TAG, "Fallo en la transcripción en vivo", e)
            fallido = true
            control.publicarVivo { it.copy(error = "fallo_motor") }
        } finally {
            rem?.close()
        }
    }

    /** Al parar la grabación: procesa lo que queda (con tope) y devuelve el texto confirmado. */
    fun terminar(maxEsperaMs: Long): List<SegmentoAsr> {
        this.maxEsperaMs = maxEsperaMs
        fin = true
        // Carga del modelo o conexión + cola pendiente + cierre del motor.
        if (!terminado.await(maxEsperaMs * 2 + 10_000, TimeUnit.MILLISECONDS)) {
            Log.w(TAG, "El vivo no terminó a tiempo: se cancela"); cancelar(); return emptyList()
        }
        return resultado
    }

    /** La grabación se descarta o el vivo no responde: se corta sin esperar (el hilo propio libera el motor). */
    fun cancelar() {
        cancelado = true; fin = true; cola.clear()
    }

    companion object {
        private const val TAG = "VozClaraVivo"
        /** Bloques de 20 ms: 30 s de margen. */
        const val CAPACIDAD = 1_500
    }
}
