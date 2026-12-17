package com.vozclara.app

import com.vozclara.app.motores.audio.DecodificacionParalela
import com.vozclara.app.motores.audio.EscritorWav
import com.vozclara.app.motores.audio.LectorWav
import com.vozclara.app.motores.audio.TramoPcm
import com.vozclara.app.motores.audio.UnionTramos
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.roundToLong
import kotlin.math.sin

/** Bloque 6 de velocidad: decodificación en paralelo por trozos (uniones, respaldo en serie) y lectura directa de WAV. */
class Bloque6Test {
    private val f = 8000
    private val c = 2

    /** Señal de prueba sin periodo (seno + ruido determinista), con un tramo de silencio en [silencio]. */
    private fun valor(i: Long, canal: Int, silencio: LongRange? = null): Float {
        if (silencio != null && i in silencio) return 0f
        val h = ((i * 2654435761L + canal * 97L) xor (i shr 7)) and 0xFFFF
        return (0.2 * sin(i * 0.0131 * (canal + 1.37)) + 0.3 * (h / 65535.0 - 0.5)).toFloat()
    }

    private fun senal(total: Long, silencio: LongRange? = null) = FloatArray((total * c).toInt()) { valor(it / c.toLong(), it % c, silencio) }

    /** Decodificador falso: cada trozo empieza [radio] antes y se etiqueta con un error de marca de tiempo [error] (tramas). */
    private fun falso(total: Long, radio: Int, error: (Long) -> Int, silencio: LongRange? = null, fallar: (Long) -> Boolean = { false }) =
        { desdeUs: Long, hastaUs: Long, primero: Boolean, _: () -> Boolean ->
            if (fallar(desdeUs)) throw IllegalStateException("trozo fallido")
            // Como el decodificador real: los límites se cuentan con sus marcas (desfasadas [e] tramas de las reales).
            val e = if (primero) 0 else error(desdeUs)
            val ini = if (primero) 0L else ((desdeUs * f / 1e6).roundToLong() - radio - e).coerceAtLeast(0)
            val fin = minOf(total, (hastaUs * f / 1e6).roundToLong() + UnionTramos.ZONA - e)
            val n = (fin - ini).toInt().coerceAtLeast(0)
            val datos = FloatArray(n * c) { valor(ini + it / c, it % c, silencio) }
            TramoPcm(datos, n, ini + e, f, c, fin == total)
        }

    /** Serie falsa: índices = los reales (marcas exactas desde el principio del archivo). */
    private fun serie(total: Long, inicio: Long = 0L, silencio: LongRange? = null) = { desde: Long?, bloque: (FloatArray, Int, Int, Int) -> Boolean ->
        var p = (desde ?: inicio).coerceAtLeast(0)
        while (p < total) {
            val m = minOf(1000L, total - p).toInt()
            if (!bloque(FloatArray(m * c) { valor(p + it / c, it % c, silencio) }, m * c, f, c)) break
            p += m
        }
    }

    private fun ejecutar(p: DecodificacionParalela, durUs: Long, inicioUs: Long = 0L): FloatArray {
        val salida = ArrayList<Float>()
        p.ejecutar(inicioUs, Long.MAX_VALUE) { m, n, fr, ch -> assertEquals(f, fr); assertEquals(c, ch); for (i in 0 until n) salida += m[i]; true }
        return salida.toFloatArray()
    }

    @Test fun unirTrozosConMarcasExactasDaLaSenalCompleta() {
        val total = 8000L * 95 // 95 s en trozos de 20 s
        val p = DecodificacionParalela(20_000_000, 3, 600, falso(total, 600, { 0 }), serie(total))
        assertArrayEquals(senal(total), ejecutar(p, 95_000_000), 0f)
        assertEquals(4, p.uniones) // trozos de 20 s, también el último
        assertEquals(0, p.desfasadas)
    }

    @Test fun lasMarcasDesfasadasSeCorrigenEnLasUniones() {
        val total = 8000L * 81
        val errores = mapOf(20_000_000L to 37, 40_000_000L to -250, 60_000_000L to 3)
        val p = DecodificacionParalela(20_000_000, 2, 600, falso(total, 600, { errores[it] ?: 0 }), serie(total))
        assertArrayEquals(senal(total), ejecutar(p, 81_000_000), 0f)
        assertEquals(4, p.desfasadas) // la última unión: de +3 a 0
        assertTrue(!p.enSerie)
    }

    @Test fun unTrozoFallidoSigueEnSerieSinPerderNiRepetir() {
        val total = 8000L * 70
        val p = DecodificacionParalela(20_000_000, 2, 600, falso(total, 600, { 0 }, fallar = { it == 40_000_000L }), serie(total))
        assertArrayEquals(senal(total), ejecutar(p, 70_000_000), 0f)
        assertTrue(p.enSerie)
    }

    @Test fun desfaseMayorQueElRadioSigueEnSerie() {
        val total = 8000L * 60
        val p = DecodificacionParalela(20_000_000, 2, 200, falso(total, 200, { 900 }), serie(total))
        assertArrayEquals(senal(total), ejecutar(p, 60_000_000), 0f)
        assertTrue(p.enSerie)
    }

    @Test fun empezarEnUnPuntoYPararAMitad() {
        val total = 8000L * 100
        val p = DecodificacionParalela(20_000_000, 3, 600, falso(total, 600, { 0 }), serie(total))
        val desde = 8000L * 33
        val salida = ArrayList<Float>()
        p.ejecutar(33_000_000, Long.MAX_VALUE) { m, n, _, _ -> for (i in 0 until n) salida += m[i]; salida.size < 8000 * c * 30 }
        val esperado = senal(total).copyOfRange((desde * c).toInt(), (desde * c).toInt() + salida.size)
        assertArrayEquals(esperado, salida.toFloatArray(), 0f)
        assertTrue(salida.size >= 8000 * c * 30)
    }

    @Test fun archivoMasCortoQueSuCabecera() {
        val total = 8000L * 45 // la cabecera dice 85 s
        val p = DecodificacionParalela(20_000_000, 2, 600, falso(total, 600, { 0 }), serie(total))
        assertArrayEquals(senal(total), ejecutar(p, 85_000_000), 0f)
    }

    @Test fun enSilencioSeConfiaEnLaMarca() {
        val total = 8000L * 50
        val silencio = 8000L * 19 until 8000L * 21
        val a = TramoPcm(senal(total, silencio), total.toInt(), 0, f, c, true)
        val b = TramoPcm(senal(total, silencio), total.toInt(), 0, f, c, true)
        assertEquals(0, UnionTramos.desfase(a, b, 8000L * 20, 300))
        // Con voz, un desfase real se encuentra; sin zona de comparación en «a», no hay unión.
        val c2 = TramoPcm(senal(total).copyOfRange(0, (8000 * 30 * c)), 8000 * 30, 5, f, c, false)
        assertEquals(5, UnionTramos.desfase(TramoPcm(senal(total), total.toInt(), 0, f, c, true), c2, 8000L * 20, 300))
        assertNull(UnionTramos.desfase(TramoPcm(senal(total).copyOf(8000 * c), 8000, 0, f, c, false), b, 8000L * 20, 300))
    }

    @Test fun desdeUnPuntoConRespaldoEnSerieNoPierdeNiRepite() {
        val total = 8000L * 100
        val desde = 8000L * 33
        // La 2.ª unión no casa (desfase mayor que el radio): sigue en serie desde la última trama entregada.
        val p = DecodificacionParalela(20_000_000, 2, 300, falso(total, 300, { if (it == 73_000_000L) 900 else 0 }), serie(total, desde))
        val salida = ArrayList<Float>()
        p.ejecutar(33_000_000, Long.MAX_VALUE) { m, n, _, _ -> for (i in 0 until n) salida += m[i]; true }
        assertTrue(p.enSerie)
        assertArrayEquals(senal(total).copyOfRange((desde * c).toInt(), (total * c).toInt()), salida.toFloatArray(), 0f)
    }

    @Test fun respaldoTrasUnaUnionConDesfase() {
        val total = 8000L * 90
        // 1.ª unión con desfase 120 (se corrige); la 2.ª falla: el respaldo descuenta el desfase acumulado.
        val p = DecodificacionParalela(
            20_000_000, 2, 300, falso(total, 300, { when (it) { 20_000_000L -> 120; 40_000_000L -> 120 + 900; else -> 120 } }), serie(total),
        )
        assertArrayEquals(senal(total), ejecutar(p, 90_000_000), 0f)
        assertTrue(p.enSerie)
        assertEquals(1, p.desfasadas)
    }

    @Test fun cabeceraMasCortaQueElArchivoYTopeHasta() {
        val total = 8000L * 75
        val p = DecodificacionParalela(20_000_000, 2, 300, falso(total, 300, { 0 }), serie(total))
        assertArrayEquals(senal(total), ejecutar(p, 30_000_000), 0f)
        // Con tope: no se piden trozos más allá (el último llega un poco más lejos; quien llama recorta).
        var pedidos = 0
        val q = DecodificacionParalela(20_000_000, 2, 300, { a, b, pr, cn -> pedidos++; falso(total, 300, { 0 })(a, b, pr, cn) }, serie(total))
        val salida = ArrayList<Float>()
        q.ejecutar(0, 25_000_000) { m, n, _, _ -> for (i in 0 until n) salida += m[i]; true }
        assertEquals(2, pedidos)
        assertTrue(salida.size >= 8000 * 25 * c)
        assertArrayEquals(senal(total).copyOf(salida.size), salida.toFloatArray(), 0f)
    }

    @Test fun lectorWavDirecto() {
        val dir = File(System.getProperty("java.io.tmpdir"), "vozclara_b6_${System.nanoTime()}").apply { mkdirs() }
        try {
            val x = FloatArray(30_000) { (sin(it * 0.01) * 0.5).toFloat() }
            for (bits in intArrayOf(16, 24)) {
                val wav = File(dir, "p$bits.wav")
                EscritorWav(wav, 44_100, 2, bits).apply { escribir(x, x.size); cerrar() }
                val l = LectorWav.abrir(wav)
                assertNotNull(l); l!!
                assertEquals(44_100, l.frecuencia); assertEquals(2, l.canales); assertEquals(15_000L, l.tramas)
                val leido = ArrayList<Float>()
                l.leer(1000) { m, n, _, _ -> for (i in 0 until n) leido += m[i]; true }
                assertEquals(28_000, leido.size)
                val tol = if (bits == 16) 1f / 32767 else 1f / 8_388_607
                for (i in 0 until 28_000) assertEquals(x[2000 + i], leido[i], tol)
            }
            File(dir, "no.wav").writeText("esto no es un wav pero es largo, más de 44 bytes en total para probar")
            assertNull(LectorWav.abrir(File(dir, "no.wav")))
        } finally {
            dir.deleteRecursively()
        }
    }
}
