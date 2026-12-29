package com.vozclara.escritorio.audio

import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

/** WAV PCM de 16 o 24 bits (como EscritorWav de la app Android, que usa android.media para el resto de formatos). */
class EscritorWav(private val destino: File, private val frecuencia: Int, private val canales: Int, bits: Int = 16) {
    private val bits = if (bits == 24) 24 else 16
    private val salida = BufferedOutputStream(FileOutputStream(destino), 1 shl 16)
    private var bytesDatos = 0L
    private var temporal = ByteArray(0)

    init { salida.write(cabecera(frecuencia, canales, this.bits, 0)) }

    fun escribir(intercalado: FloatArray, n: Int) {
        val porMuestra = bits / 8
        if (temporal.size < n * porMuestra) temporal = ByteArray(n * porMuestra)
        var j = 0
        for (i in 0 until n) {
            val x = intercalado[i].coerceIn(-1f, 1f)
            if (bits == 16) {
                val v = (x * 32767f).roundToInt()
                temporal[j++] = v.toByte(); temporal[j++] = (v shr 8).toByte()
            } else {
                val v = (x * 8_388_607f).roundToInt()
                temporal[j++] = v.toByte(); temporal[j++] = (v shr 8).toByte(); temporal[j++] = (v shr 16).toByte()
            }
        }
        salida.write(temporal, 0, j)
        bytesDatos += j
    }

    /** Escribe la cabecera definitiva (tamaños). */
    fun cerrar() {
        salida.close()
        RandomAccessFile(destino, "rw").use { it.seek(0); it.write(cabecera(frecuencia, canales, bits, bytesDatos)) }
    }

    companion object {
        fun cabecera(frecuencia: Int, canales: Int, bits: Int, bytesDatos: Long): ByteArray {
            val b = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
            val bloque = canales * bits / 8
            b.put("RIFF".toByteArray()); b.putInt((36 + bytesDatos).coerceAtMost(0xFFFFFFFFL).toInt())
            b.put("WAVE".toByteArray()); b.put("fmt ".toByteArray()); b.putInt(16); b.putShort(1); b.putShort(canales.toShort())
            b.putInt(frecuencia); b.putInt(frecuencia * bloque); b.putShort(bloque.toShort()); b.putShort(bits.toShort())
            b.put("data".toByteArray()); b.putInt(bytesDatos.coerceAtMost(0xFFFFFFFFL).toInt())
            return b.array()
        }
    }
}
