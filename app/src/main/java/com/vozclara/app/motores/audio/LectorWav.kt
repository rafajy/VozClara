package com.vozclara.app.motores.audio

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Lectura directa de WAV PCM (8/16/24/32 bits enteros o 32 bits flotantes), sin MediaCodec (bloque 6). Los WAV de la app
 * (versiones tratadas, grabaciones en WAV, `pcm16k.wav`) se leían con el decodificador «audio/raw» de Android, que pasa
 * cada trama por el proceso del códec: ≈15 s por cada 10 min de audio tratado antes de transcribir.
 * Si la cabecera no es una de estas, [abrir] devuelve null y se usa MediaCodec.
 */
class LectorWav private constructor(
    val archivo: File,
    val frecuencia: Int,
    val canales: Int,
    private val bits: Int,
    private val flotante: Boolean,
    private val inicioDatos: Long,
    /** Tramas completas en el bloque `data` (o hasta el final del archivo si la cabecera no tiene el tamaño). */
    val tramas: Long,
) {
    private val bytesTrama = canales * bits / 8

    /**
     * Llama a [bloque] con (muestras intercaladas, nº de valores, frecuencia, canales) desde la trama [desdeTrama] hasta el
     * final, en bloques de [TRAMAS_BLOQUE] tramas. Si [bloque] devuelve false se detiene.
     */
    fun leer(desdeTrama: Long = 0L, bloque: (FloatArray, Int, Int, Int) -> Boolean) {
        var pos = desdeTrama.coerceIn(0L, tramas)
        val bytes = ByteArray(TRAMAS_BLOQUE * bytesTrama)
        val salida = FloatArray(TRAMAS_BLOQUE * canales)
        RandomAccessFile(archivo, "r").use { raf ->
            raf.seek(inicioDatos + pos * bytesTrama)
            while (pos < tramas) {
                val n = minOf(TRAMAS_BLOQUE.toLong(), tramas - pos).toInt()
                val leidos = leerCompleto(raf, bytes, n * bytesTrama)
                val completas = leidos / bytesTrama
                if (completas <= 0) break
                convertir(bytes, completas * canales, salida)
                pos += completas
                if (!bloque(salida, completas * canales, frecuencia, canales)) return
                if (completas < n) break
            }
        }
    }

    private fun leerCompleto(raf: RandomAccessFile, b: ByteArray, n: Int): Int {
        var k = 0
        while (k < n) { val r = raf.read(b, k, n - k); if (r < 0) break; k += r }
        return k
    }

    private fun convertir(b: ByteArray, valores: Int, s: FloatArray) {
        val bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
        when {
            flotante -> bb.asFloatBuffer().get(s, 0, valores)
            bits == 16 -> { val sb = bb.asShortBuffer(); for (i in 0 until valores) s[i] = sb.get(i) / 32768f }
            bits == 24 -> for (i in 0 until valores) {
                val o = i * 3
                val v = (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8) or (b[o + 2].toInt() shl 16)
                s[i] = v / 8_388_608f
            }
            bits == 32 -> { val ib = bb.asIntBuffer(); for (i in 0 until valores) s[i] = (ib.get(i) / 2_147_483_648.0).toFloat() }
            else -> for (i in 0 until valores) s[i] = ((b[i].toInt() and 0xFF) - 128) / 128f
        }
    }

    companion object {
        const val TRAMAS_BLOQUE = 8192

        /** Lee la cabecera de [archivo]; null si no es un WAV PCM que se pueda leer así. */
        fun abrir(archivo: File): LectorWav? = runCatching {
            RandomAccessFile(archivo, "r").use { raf ->
                val largo = raf.length()
                if (largo < 44) return null
                val cab = ByteArray(12)
                raf.readFully(cab)
                if (String(cab, 0, 4, Charsets.US_ASCII) != "RIFF" || String(cab, 8, 4, Charsets.US_ASCII) != "WAVE") return null
                var formato = -1; var canales = 0; var frecuencia = 0; var bits = 0
                val pieza = ByteArray(8)
                var pos = 12L
                while (pos + 8 <= largo) {
                    raf.seek(pos); raf.readFully(pieza)
                    val id = String(pieza, 0, 4, Charsets.US_ASCII)
                    val tam = ByteBuffer.wrap(pieza, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL
                    if (id == "fmt ") {
                        if (tam < 16) return null
                        val f = ByteArray(minOf(tam, 40L).toInt())
                        raf.readFully(f)
                        val bb = ByteBuffer.wrap(f).order(ByteOrder.LITTLE_ENDIAN)
                        formato = bb.getShort(0).toInt() and 0xFFFF
                        canales = bb.getShort(2).toInt() and 0xFFFF
                        frecuencia = bb.getInt(4)
                        bits = bb.getShort(14).toInt() and 0xFFFF
                        // WAVE_FORMAT_EXTENSIBLE: el formato real son los 2 primeros bytes del subformato.
                        if (formato == 0xFFFE && f.size >= 26) formato = bb.getShort(24).toInt() and 0xFFFF
                    } else if (id == "data") {
                        val inicio = pos + 8
                        val flotante = formato == 3
                        val valido = (formato == 1 && bits in intArrayOf(8, 16, 24, 32)) || (flotante && bits == 32)
                        if (!valido || canales !in 1..8 || frecuencia !in 1000..768_000) return null
                        val disponibles = largo - inicio
                        // Tamaño 0 o mayor que el archivo (grabación interrumpida o escrita en continuo): hasta el final.
                        val bytes = if (tam == 0L || tam > disponibles) disponibles else tam
                        val bytesTrama = canales * bits / 8
                        return LectorWav(archivo, frecuencia, canales, bits, flotante, inicio, bytes / bytesTrama)
                    }
                    pos += 8 + tam + (tam and 1L)
                }
                null
            }
        }.getOrNull()
    }
}
