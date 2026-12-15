package com.vozclara.app.motores.hablantes

import com.vozclara.app.datos.bd.VozConocida
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Colores de los hablantes: tonos medios que se leen sobre fondo claro y oscuro (texto del nombre y marca lateral). */
object ColoresHablantes {
    private val PALETA = intArrayOf(
        0xFF1E88E5.toInt(), 0xFFE53935.toInt(), 0xFF43A047.toInt(), 0xFF8E24AA.toInt(), 0xFFF4511E.toInt(),
        0xFF00897B.toInt(), 0xFFD81B60.toInt(), 0xFF6D4C41.toInt(), 0xFF3949AB.toInt(), 0xFF7CB342.toInt(),
    )
    const val VARIOS: Int = 0xFF757575.toInt()

    fun color(n: Int): Int = PALETA[Math.floorMod(n, PALETA.size)]
}

/** Codificación de la huella de una voz conocida (float32 little-endian). */
object VocesConocidas {
    fun codificar(v: FloatArray): ByteArray {
        val b = ByteBuffer.allocate(v.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (x in v) b.putFloat(x)
        return b.array()
    }

    fun decodificar(bytes: ByteArray): FloatArray {
        val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        return FloatArray(b.remaining()) { b.get(it) }
    }

    fun huella(v: VozConocida): FloatArray? = decodificar(v.huella).takeIf { it.isNotEmpty() }?.let { Agrupador.normalizar(it) }
}
