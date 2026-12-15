package com.vozclara.app.motores.audio

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

/** Un nivel de resolución de la onda: picos mín./máx. (intercalados) cada [muestrasPorPico] muestras. */
class NivelOnda(val muestrasPorPico: Int, val picos: ShortArray) {
    val cantidad: Int get() = picos.size / 2
}

/** Onda precalculada de un audio (docs/02_ARQUITECTURA.md › Archivos: `onda_*.bin`). */
class Onda(val frecuencia: Int, val muestrasTotales: Long, val niveles: List<NivelOnda>)

/**
 * Calcula los picos mín./máx. de la señal mono (media de canales) mientras se graba o se decodifica,
 * en las resoluciones 64, 256, 1024 y 4096 muestras por pico.
 *
 * Formato del archivo (little-endian): "VCON", versión (int), frecuencia (int), muestras totales (long),
 * nº de niveles (int), y por nivel: muestras por pico (int) y cantidad de picos (int); después los datos de
 * cada nivel en orden: pares (mín., máx.) de short.
 */
class GeneradorOnda(private val frecuencia: Int) {
    private var picos = ShortArray(16_384)
    private var usados = 0
    private var minimo = Float.MAX_VALUE
    private var maximo = -Float.MAX_VALUE
    private var enBloque = 0
    var muestrasTotales = 0L
        private set

    /** Añade muestras intercaladas ([n] valores en total, [canales] por trama). */
    fun anadir(intercalado: FloatArray, n: Int, canales: Int) {
        var i = 0
        while (i + canales <= n) {
            var suma = 0f
            for (c in 0 until canales) suma += intercalado[i + c]
            anadirMono(suma / canales)
            i += canales
        }
    }

    fun anadirMono(x: Float) {
        if (x < minimo) minimo = x
        if (x > maximo) maximo = x
        muestrasTotales++
        if (++enBloque == RESOLUCIONES[0]) cerrarBloque()
    }

    private fun cerrarBloque() {
        if (enBloque == 0) return
        if (usados + 2 > picos.size) picos = picos.copyOf(picos.size * 2)
        picos[usados++] = aShort(minimo)
        picos[usados++] = aShort(maximo)
        minimo = Float.MAX_VALUE; maximo = -Float.MAX_VALUE; enBloque = 0
    }

    fun terminar(): Onda {
        cerrarBloque()
        val base = NivelOnda(RESOLUCIONES[0], picos.copyOf(usados))
        val niveles = mutableListOf(base)
        for (r in RESOLUCIONES.drop(1)) niveles += reducir(base, r / RESOLUCIONES[0], r)
        return Onda(frecuencia, muestrasTotales, niveles)
    }

    fun escribir(destino: File): Onda = terminar().also { escribirOnda(it, destino) }

    companion object {
        val RESOLUCIONES = intArrayOf(64, 256, 1024, 4096)
        private const val MAGICO = 0x4E4F4356 // "VCON" en little-endian
        private const val VERSION = 1

        private fun aShort(x: Float): Short = (x.coerceIn(-1f, 1f) * 32767f).roundToInt().toShort()

        fun reducir(base: NivelOnda, factor: Int, resolucion: Int): NivelOnda {
            val n = (base.cantidad + factor - 1) / factor
            val salida = ShortArray(n * 2)
            for (j in 0 until n) {
                var mn = Short.MAX_VALUE; var mx = Short.MIN_VALUE
                val desde = j * factor; val hasta = minOf(base.cantidad, desde + factor)
                for (k in desde until hasta) {
                    val a = base.picos[2 * k]; val b = base.picos[2 * k + 1]
                    if (a < mn) mn = a
                    if (b > mx) mx = b
                }
                salida[2 * j] = mn; salida[2 * j + 1] = mx
            }
            return NivelOnda(resolucion, salida)
        }

        fun escribirOnda(onda: Onda, destino: File) {
            val cab = 4 + 4 + 4 + 8 + 4 + onda.niveles.size * 8
            val datos = onda.niveles.sumOf { it.picos.size } * 2
            val buf = ByteBuffer.allocate(cab + datos).order(ByteOrder.LITTLE_ENDIAN)
            buf.putInt(MAGICO).putInt(VERSION).putInt(onda.frecuencia).putLong(onda.muestrasTotales).putInt(onda.niveles.size)
            onda.niveles.forEach { buf.putInt(it.muestrasPorPico).putInt(it.cantidad) }
            onda.niveles.forEach { n -> buf.asShortBuffer().also { it.put(n.picos) }; buf.position(buf.position() + n.picos.size * 2) }
            destino.parentFile?.mkdirs()
            destino.writeBytes(buf.array())
        }

        fun leer(origen: File): Onda? = runCatching {
            val buf = ByteBuffer.wrap(origen.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
            if (buf.int != MAGICO || buf.int != VERSION) return null
            val fr = buf.int; val total = buf.long; val nn = buf.int
            val cabeceras = List(nn) { buf.int to buf.int }
            val niveles = cabeceras.map { (spp, cant) ->
                val p = ShortArray(cant * 2)
                buf.asShortBuffer().get(p); buf.position(buf.position() + p.size * 2)
                NivelOnda(spp, p)
            }
            Onda(fr, total, niveles)
        }.getOrNull()
    }
}
