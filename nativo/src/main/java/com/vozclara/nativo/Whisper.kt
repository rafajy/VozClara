package com.vozclara.nativo

/** Recibe lo que va saliendo de whisper.cpp. Se llama en el mismo hilo que [Whisper.transcribir]. */
interface OyenteWhisper {
    /** Porcentaje 0–100 del fragmento que se está transcribiendo. */
    fun progreso(porcentaje: Int)

    /**
     * Nuevo segmento. Los textos llegan como bytes UTF-8 (una ficha puede partir un carácter).
     * [finesFichas] marca dónde acaba cada ficha dentro de [bytesFichas]; tiempos en ms.
     */
    fun segmento(
        inicioMs: Long, finMs: Long, texto: ByteArray,
        bytesFichas: ByteArray, finesFichas: IntArray, iniciosFichaMs: LongArray, finesFichaMs: LongArray, probFichas: FloatArray,
    )
}

/** Puente con whisper.cpp (v1.9.6). Un contexto por modelo cargado; no es seguro usar el mismo desde dos hilos. */
object Whisper {
    init { Nativo.disponible() }

    /** Carga un modelo GGML. Devuelve 0 si no se puede. */
    external fun cargar(ruta: String): Long
    external fun liberar(contexto: Long)
    /** Pide que pare la transcripción en curso lo antes posible (desde cualquier hilo). */
    external fun cancelar(contexto: Long)
    external fun infoSistema(): String
    /**
     * Corrección 11: núcleos KleidiAI de ARM (i8mm/dotprod/SME elegidos en tiempo de ejecución) para q8_0 y f16 en las
     * cargas siguientes. Ajustes › Configuración de rendimiento y el laboratorio de modelos lo cambian.
     */
    external fun usarKleidiai(usar: Boolean)

    /** Tope de hilos para las ventanas siguientes de la transcripción en curso de [contexto] (0 = sin tope; corrección 8). */
    external fun fijarHilosMax(contexto: Long, n: Int)
    /**
     * Activa el VAD de whisper.cpp con el modelo Silero ggml de [ruta] (null = desactivado) para las siguientes
     * llamadas a [transcribir] con `sinContexto = false`. Los tiempos devueltos siguen siendo los del audio entero.
     */
    external fun fijarVad(contexto: Long, ruta: String?)

    /**
     * PCM mono a 16 kHz en [-1, 1]. Devuelve 0 si termina, 1 si se canceló y < 0 si falla.
     * [audioCtx] > 0 limita el codificador a esa cantidad de tramas (50 por segundo; 0 = 30 s completos).
     * [sinContexto] = no usar el texto de llamadas anteriores como contexto.
     */
    external fun transcribir(
        contexto: Long, pcm: FloatArray, hilos: Int, haz: Int, temperatura: Float, umbralNoVoz: Float,
        prompt: String?, maxLongitud: Int, audioCtx: Int, sinContexto: Boolean, oyente: OyenteWhisper,
    ): Int
}

/** Remuestreador sinc enventanado en C++ (mono, por bloques). Llamar a [cerrar] al terminar. */
class Remuestreador(frecEntrada: Int, frecSalida: Int) : AutoCloseable {
    private var h: Long = crear(frecEntrada, frecSalida)

    fun procesar(entrada: FloatArray, n: Int = entrada.size): FloatArray = procesar(h, entrada, n)
    fun terminar(): FloatArray = terminar(h)
    override fun close() { if (h != 0L) { liberar(h); h = 0L } }

    private companion object {
        init { Nativo.disponible() }
        @JvmStatic external fun crear(fin: Int, fout: Int): Long
        @JvmStatic external fun procesar(h: Long, entrada: FloatArray, n: Int): FloatArray
        @JvmStatic external fun terminar(h: Long): FloatArray
        @JvmStatic external fun liberar(h: Long)
    }
}
