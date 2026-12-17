package com.vozclara.app.motores.audio

import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToLong

/**
 * Trozo decodificado: `datos` (intercalado) empieza en la trama de índice [inicio], contado con las marcas de tiempo de
 * su propio decodificador (índice = tiempo × frecuencia). [finArchivo]: el decodificador llegó al final del audio.
 */
internal class TramoPcm(
    val datos: FloatArray, val tramas: Int, val inicio: Long, val frecuencia: Int, val canales: Int, val finArchivo: Boolean,
) {
    val fin: Long get() = inicio + tramas
}

/**
 * Uniones entre trozos decodificados por separado (lógica pura, con tests). Las marcas de tiempo del contenedor dicen
 * dónde empieza cada trozo, pero pueden ir desfasadas unas tramas (escala de tiempo del MP4 distinta de la frecuencia,
 * muestras de arranque del códec…). Por eso cada trozo decodifica un poco más allá de su final y el siguiente un poco
 * antes de su principio: en esa zona común los dos decodificadores, ya en régimen, dan casi las mismas muestras, y se
 * busca el desfase con el que casan. Si no casan, no se une (se decodifica en serie).
 */
internal object UnionTramos {
    /** Tramas que se comparan en cada unión. */
    const val COMPARAR = 1024
    /** Tramas que cada trozo decodifica más allá de su final: zona donde se elige la parte con más señal para comparar. */
    const val ZONA = 4096
    /** Desfases que se prueban siempre alrededor de 0 (las marcas pueden fallar por unas tramas). */
    private const val CERCA = 16

    /**
     * Desfase d (tramas) tal que `b[p + d + k] ≈ a[p + k]` para k < [COMPARAR], donde p es la parte con más señal de
     * [frontera, frontera + ZONA) en [a], con |d| ≤ [radio]; null si [a] no cubre la zona o si no casan con ningún d.
     */
    fun desfase(a: TramoPcm, b: TramoPcm, frontera: Long, radio: Int): Int? {
        if (a.canales != b.canales || a.frecuencia != b.frecuencia) return null
        val c = a.canales
        val ia0 = frontera - a.inicio
        if (ia0 < 0 || ia0 + COMPARAR > a.tramas) return null
        val n = COMPARAR * c
        fun energiaEn(ia: Long): Double {
            val base = (ia * c).toInt(); var e = 0.0
            for (k in 0 until n) { val v = a.datos[base + k].toDouble(); e += v * v }
            return e
        }
        // La parte con más señal de la zona común (en silencio no hay con qué comparar).
        var ia = ia0; var energia = energiaEn(ia0)
        var p = ia0 + COMPARAR / 2
        while (p + COMPARAR <= minOf(a.tramas.toLong(), ia0 + ZONA)) {
            val e = energiaEn(p)
            if (e > energia) { energia = e; ia = p }
            p += COMPARAR / 2
        }
        val baseA = (ia * c).toInt()
        val punto = a.inicio + ia
        fun error(d: Int, tope: Double): Double {
            val ib = punto + d - b.inicio
            if (ib < 0 || ib + COMPARAR > b.tramas) return Double.MAX_VALUE
            val baseB = (ib * c).toInt()
            var e = 0.0
            for (k in 0 until n) {
                val x = a.datos[baseA + k] - b.datos[baseB + k]
                e += x * x
                if (e > tope) return e
            }
            return e
        }
        // Silencio en toda la zona (< −70 dBFS): un desfase de unas tramas en silencio no se oye.
        if (energia < 1e-7 * n) return if (error(0, Double.MAX_VALUE) == Double.MAX_VALUE) null else 0
        // Lo normal: las marcas son exactas o casi; el mejor desfase cercano, si las muestras casan.
        var mejor = 0; var mejorE = error(0, Double.MAX_VALUE)
        for (r in 1..minOf(CERCA, radio)) for (d in intArrayOf(r, -r)) {
            val e = error(d, mejorE)
            if (e < mejorE) { mejorE = e; mejor = d }
        }
        if (mejorE <= TOLERANCIA * energia) return mejor
        for (r in CERCA + 1..radio) for (d in intArrayOf(r, -r)) {
            val e = error(d, mejorE)
            if (e < mejorE) { mejorE = e; mejor = d }
        }
        return if (mejorE <= TOLERANCIA_DESFASE * energia) mejor else null
    }

    /** Error cuadrático admitido frente a la energía de la zona comparada (−15 dB): códecs con ruido sintético (SBR, PNS). */
    private const val TOLERANCIA = 0.03
    /** Más estricta lejos de 0 (−20 dB): un sonido casi periódico (un tono) también casa a un número entero de periodos. */
    private const val TOLERANCIA_DESFASE = 0.01
}

/**
 * Decodificación en paralelo por trozos (bloque 6): con AAC, cada trama pasa por el proceso del códec y la espera por
 * vuelta (≈2,3 ms por trama en el móvil) dominaba (10 min de audio en 65 s). Varios decodificadores a la vez, cada uno
 * desde poco antes de su trozo, la reparten. Las muestras se entregan en orden y unidas con [UnionTramos]. Si algo
 * falla (un trozo, una unión o un cambio de formato), se sigue en serie con [secuencial] desde la última trama
 * entregada, así que el resultado es siempre el audio completo.
 *
 * Índices de trama: los de las marcas de tiempo (marca × frecuencia). Todos los trozos tienen tope (también el último:
 * si el archivo es más largo de lo que dice su cabecera, se siguen pidiendo trozos hasta que uno llega al final).
 *
 * @param decodificarTramo decodifica desde [desdeUs] (con margen previo) hasta [hastaUs] (+ [UnionTramos.ZONA]).
 *   `primero`: el trozo empieza en el principio del archivo (se guarda desde la primera muestra que salga, como en serie).
 * @param secuencial decodifica en serie y entrega desde la trama de índice `desde` (null: desde el principio pedido).
 */
internal class DecodificacionParalela(
    private val tramoUs: Long,
    private val hilos: Int,
    private val radio: Int,
    private val decodificarTramo: (desdeUs: Long, hastaUs: Long, primero: Boolean, cancelado: () -> Boolean) -> TramoPcm,
    private val secuencial: (desde: Long?, bloque: (FloatArray, Int, Int, Int) -> Boolean) -> Unit,
) {
    /** Uniones hechas, cuántas con desfase y si tuvo que seguir en serie (para el registro). */
    var uniones = 0; private set
    var desfasadas = 0; private set
    var enSerie = false; private set

    /** Entrega desde [inicioUs] hasta el final del audio o hasta poco después de [hastaUs] (quien llama recorta). */
    fun ejecutar(inicioUs: Long, hastaUs: Long, bloque: (FloatArray, Int, Int, Int) -> Boolean) {
        val parar = AtomicBoolean(false)
        val ejecutor: ExecutorService = Executors.newFixedThreadPool(hilos.coerceAtLeast(1)) { r ->
            Thread(r, "VozClaraDecodificar").apply { isDaemon = true }
        }
        val futuros = HashMap<Int, Future<TramoPcm>>()
        val ventana = hilos + 1
        var pedidos = 0
        fun desde(k: Int) = inicioUs + k * tramoUs
        fun pedirHasta(j: Int) {
            while (pedidos <= j && desde(pedidos) < hastaUs) {
                val k = pedidos
                futuros[k] = ejecutor.submit<TramoPcm> { decodificarTramo(desde(k), desde(k + 1), k == 0 && inicioUs == 0L) { parar.get() } }
                pedidos++
            }
        }
        fun esperar(k: Int): TramoPcm? = try {
            futuros[k]?.get()
        } catch (e: java.util.concurrent.ExecutionException) {
            null
        }
        var entregadas = 0L
        val salida = FloatArray(LectorWav.TRAMAS_BLOQUE * 2)
        /** Entrega las tramas [desde, hasta) de [t]; false si [bloque] pidió parar. */
        fun entregar(t: TramoPcm, desde: Long, hasta: Long): Boolean {
            var p = maxOf(desde, t.inicio)
            val h = minOf(hasta, t.fin)
            val c = t.canales
            val porBloque = salida.size / c
            while (p < h) {
                val m = minOf(porBloque.toLong(), h - p).toInt()
                System.arraycopy(t.datos, ((p - t.inicio) * c).toInt(), salida, 0, m * c)
                entregadas += m
                p += m
                if (!bloque(salida, m * c, t.frecuencia, c)) return false
            }
            return true
        }
        try {
            pedirHasta(ventana - 1)
            var actual = esperar(0)
            if (actual == null || actual.tramas == 0) return pasarASerie(parar, ejecutor, null, bloque)
            val pos0: Long = if (inicioUs == 0L) actual.inicio else maxOf(actual.inicio, (inicioUs * actual.frecuencia / 1e6).roundToLong())
            var pos = pos0
            // Suma de los desfases de las uniones: índice del trozo actual − acumulado = índice de las marcas del primero.
            var acumulado = 0L
            var j = 1
            while (true) {
                // Fin del audio o de lo pedido: lo que queda está en el trozo actual.
                if (actual!!.finArchivo || desde(j) >= hastaUs) break
                val frontera = (desde(j) * actual.frecuencia / 1e6).roundToLong()
                pedirHasta(j + ventana - 1)
                val sig = esperar(j)
                // El trozo siguiente empieza después del final (el actual acabó justo en la frontera).
                if (sig != null && sig.tramas == 0 && sig.finArchivo) break
                val d = sig?.let { UnionTramos.desfase(actual!!, it, frontera, radio) }
                if (!entregar(actual, pos, frontera)) return
                if (sig == null || d == null) {
                    // Desde la trama siguiente a la última entregada, en los índices de las marcas de tiempo (los del
                    // primer trozo, que son los de la decodificación en serie).
                    return pasarASerie(parar, ejecutor, frontera - acumulado, bloque)
                }
                uniones++
                if (d != 0) desfasadas++
                acumulado += d
                futuros.remove(j - 1)
                pos = frontera + d
                actual = sig
                j++
            }
            entregar(actual!!, pos, Long.MAX_VALUE)
        } finally {
            parar.set(true)
            ejecutor.shutdownNow()
            // Los decodificadores se liberan en sus hilos: se les deja terminar (salen en la siguiente trama).
            ejecutor.awaitTermination(5, java.util.concurrent.TimeUnit.SECONDS)
        }
    }

    private fun pasarASerie(
        parar: AtomicBoolean, ejecutor: ExecutorService, desde: Long?, bloque: (FloatArray, Int, Int, Int) -> Boolean,
    ) {
        parar.set(true)
        ejecutor.shutdownNow()
        ejecutor.awaitTermination(5, java.util.concurrent.TimeUnit.SECONDS)
        enSerie = true
        secuencial(desde, bloque)
    }
}
