package com.vozclara.app.tratamiento

import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/**
 * Mapa de tiempos de una operación que cambia la duración: intervalos quitados [inicio, fin) en ms de su entrada,
 * ordenados y sin solaparse (docs/02_ARQUITECTURA.md › Editor de onda y tratamiento por tramos).
 */
class MapaTiempos(quitados: List<LongArray>) {
    val quitados: List<LongArray> = quitados.filter { it[1] > it[0] }.sortedBy { it[0] }

    val totalQuitado: Long get() = quitados.sumOf { it[1] - it[0] }

    /** Instante de la entrada → instante de la salida (dentro de un hueco quitado, su comienzo). */
    fun aSalida(t: Long): Long {
        var menos = 0L
        for (q in quitados) {
            if (t >= q[1]) menos += q[1] - q[0]
            else if (t > q[0]) { menos += t - q[0]; break }
            else break
        }
        return t - menos
    }

    /** Instante de la salida → instante de la entrada (un punto de unión va al final del hueco). */
    fun aEntrada(t: Long): Long {
        var r = t
        for (q in quitados) {
            if (r >= q[0]) r += q[1] - q[0] else break
        }
        return r
    }

    fun aJson(): String = json.encodeToString(ListSerializer(ListSerializer(Long.serializer())), quitados.map { it.toList() })

    companion object {
        private val json = Json { ignoreUnknownKeys = true }
        val VACIO = MapaTiempos(emptyList())

        fun deJson(texto: String): MapaTiempos = if (texto.isBlank()) VACIO else runCatching {
            MapaTiempos(json.decodeFromString(ListSerializer(ListSerializer(Long.serializer())), texto).map { longArrayOf(it[0], it[1]) })
        }.getOrDefault(VACIO)

        /** Desde el resultado del DSP ([estado, pares en muestras…]) a ms. */
        fun deMuestras(r: LongArray, frecuencia: Int): MapaTiempos =
            MapaTiempos((1 until r.size - 1 step 2).map { longArrayOf(r[it] * 1000 / frecuencia, r[it + 1] * 1000 / frecuencia) })
    }
}

/** Composición de los mapas de una cadena: del original al resultado final y al revés. */
class MapaCadena(val mapas: List<MapaTiempos>) {
    val cambia: Boolean get() = mapas.any { it.quitados.isNotEmpty() }
    fun aTratado(t: Long): Long = mapas.fold(t) { acc, m -> m.aSalida(acc) }
    fun aOriginal(t: Long): Long = mapas.foldRight(t) { m, acc -> m.aEntrada(acc) }

    companion object {
        /**
         * Al deshacer la operación [indice] (que cambió la duración), el tramo de una operación posterior —expresado en la
         * línea de tiempo con ella— pasa a la línea de tiempo sin ella (un tramo que cruzaba la unión abarca ahora
         * también lo que se había quitado). Devuelve null si el tramo está vacío.
         */
        fun reubicar(mapa: MapaTiempos, inicioMs: Long, finMs: Long): Pair<Long, Long>? {
            if (finMs <= inicioMs) return null
            val a = mapa.aEntrada(inicioMs)
            // El fin es exclusivo: se mapea el último instante incluido para no arrastrar el hueco siguiente.
            val b = mapa.aEntrada((finMs - 1).coerceAtLeast(inicioMs)) + 1
            return if (b > a) a to b else null
        }
    }
}
