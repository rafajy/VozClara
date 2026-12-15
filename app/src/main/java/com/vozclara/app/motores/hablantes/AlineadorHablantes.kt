package com.vozclara.app.motores.hablantes

import com.vozclara.app.motores.asr.PalabraAsr
import com.vozclara.app.motores.asr.SegmentoAsr

/** Tramo de audio atribuido a un hablante (índice de grupo; [AlineadorHablantes.VARIOS] = varios a la vez). */
data class TurnoHablante(val inicioMs: Long, val finMs: Long, val hablante: Int)

/** Segmento de texto con su hablante (índice del grupo, o [AlineadorHablantes.VARIOS]). */
data class SegmentoHablado(val segmento: SegmentoAsr, val hablante: Int)

/**
 * Alineación palabra → hablante con las marcas de tiempo de la transcripción (lógica pura, con tests).
 * Cada palabra va al hablante con más solapamiento; los segmentos se dividen donde cambia el hablante y los
 * cambios más cortos que el turno mínimo se funden con el turno vecino más largo.
 */
object AlineadorHablantes {
    const val VARIOS = -1
    /** Una palabra sin solape toma el turno más cercano si está a menos de esto. */
    private const val CERCANIA_MS = 1_000L

    private class Pieza(val seg: Int, val palabra: PalabraAsr, val ini: Long, val fin: Long, var hablante: Int?)

    fun alinear(
        segmentos: List<SegmentoAsr>, turnos: List<TurnoHablante>, solapamiento: Solapamiento = Solapamiento.DOMINANTE,
        turnoMinimoMs: Long = 500,
    ): List<SegmentoHablado> {
        if (segmentos.isEmpty()) return emptyList()
        if (turnos.isEmpty()) return segmentos.map { SegmentoHablado(it, 0) }
        val orden = turnos.sortedBy { it.inicioMs }
        // 1) Piezas: las palabras de cada segmento (o el segmento entero si no trae palabras).
        val piezas = ArrayList<Pieza>()
        for ((k, s) in segmentos.withIndex()) {
            val ps = s.palabras.filter { it.texto.isNotBlank() }
            if (ps.isEmpty()) piezas += Pieza(k, PalabraAsr(s.texto, s.inicioMs, s.finMs, s.confianza), s.inicioMs, s.finMs, null)
            else for (p in ps) {
                val ini = p.inicioMs.coerceIn(s.inicioMs, maxOf(s.inicioMs, s.finMs))
                piezas += Pieza(k, p, ini, maxOf(ini, p.finMs.coerceAtMost(maxOf(s.finMs, ini))), null)
            }
        }
        for (p in piezas) p.hablante = hablanteDe(p.ini, p.fin, orden, solapamiento)
        // 2) Sin turno cercano: el de la pieza anterior (o la siguiente).
        var ultimo: Int? = null
        for (p in piezas) { if (p.hablante == null) p.hablante = ultimo else ultimo = p.hablante }
        ultimo = null
        for (p in piezas.asReversed()) { if (p.hablante == null) p.hablante = ultimo ?: 0 else ultimo = p.hablante }
        // 3) Turnos demasiado cortos: se funden con el vecino más largo.
        suavizar(piezas, turnoMinimoMs)
        // 4) Los cambios de hablante se llevan al final de frase más cercano (las marcas de whisper se adelantan o retrasan).
        ajustarAFrases(piezas)
        // 5) Reconstruye los segmentos, divididos donde cambia el hablante.
        val res = ArrayList<SegmentoHablado>()
        for ((k, s) in segmentos.withIndex()) {
            val propias = piezas.filter { it.seg == k }
            val sinPalabras = s.palabras.none { it.texto.isNotBlank() }
            val tramos = ArrayList<MutableList<Pieza>>()
            for (p in propias) {
                if (tramos.isEmpty() || tramos.last().last().hablante != p.hablante) tramos += mutableListOf(p) else tramos.last() += p
            }
            if (tramos.size <= 1) {
                res += SegmentoHablado(s, tramos.firstOrNull()?.firstOrNull()?.hablante ?: 0)
                continue
            }
            for ((t, tramo) in tramos.withIndex()) {
                val palabras = if (sinPalabras) emptyList() else tramo.map { it.palabra }
                res += SegmentoHablado(
                    SegmentoAsr(
                        inicioMs = if (t == 0) s.inicioMs else tramo.first().ini,
                        finMs = if (t == tramos.lastIndex) s.finMs else tramo.last().fin,
                        texto = unir(palabras),
                        confianza = palabras.map { it.prob }.average().toFloat(),
                        palabras = palabras,
                        hablante = s.hablante,
                    ),
                    tramo.first().hablante ?: 0,
                )
            }
        }
        return res
    }

    /** Hablante con más solapamiento con [ini, fin); varios si dos lo comparten (≥ 40 % cada uno) y así se pidió. */
    fun hablanteDe(ini: Long, fin: Long, turnos: List<TurnoHablante>, solapamiento: Solapamiento = Solapamiento.DOMINANTE): Int? {
        val porHablante = HashMap<Int, Long>()
        for (t in turnos) {
            if (t.inicioMs >= fin && fin > ini) break
            val s = minOf(fin, t.finMs) - maxOf(ini, t.inicioMs)
            if (s > 0) porHablante[t.hablante] = (porHablante[t.hablante] ?: 0) + s
        }
        if (porHablante.isEmpty()) {
            val centro = (ini + fin) / 2
            val cerca = turnos.minByOrNull { distancia(centro, it) } ?: return null
            return cerca.hablante.takeIf { distancia(centro, cerca) <= CERCANIA_MS }
        }
        val orden = porHablante.entries.sortedByDescending { it.value }
        val dura = (fin - ini).coerceAtLeast(1)
        if (solapamiento == Solapamiento.VARIOS && orden.size >= 2 && dura >= 200 &&
            orden[1].value * 10 >= dura * 4 && orden[0].value * 10 >= dura * 4
        ) return VARIOS
        return orden.first().key
    }

    private fun distancia(t: Long, turno: TurnoHablante): Long = when {
        t < turno.inicioMs -> turno.inicioMs - t
        t > turno.finMs -> t - turno.finMs
        else -> 0
    }

    /** Funde los turnos (rachas de piezas del mismo hablante) más cortos que [minimoMs] con su vecino más largo. */
    private fun suavizar(piezas: List<Pieza>, minimoMs: Long) {
        if (minimoMs <= 0) return
        repeat(piezas.size) {
            val rachas = ArrayList<IntRange>()
            var desde = 0
            for (i in 1..piezas.size) {
                if (i == piezas.size || piezas[i].hablante != piezas[desde].hablante) { rachas += desde until i; desde = i }
            }
            if (rachas.size <= 1) return
            fun dura(r: IntRange) = piezas[r.last].fin - piezas[r.first].ini
            val corta = rachas.withIndex().filter { dura(it.value) < minimoMs }.minByOrNull { dura(it.value) } ?: return
            val antes = rachas.getOrNull(corta.index - 1)
            val despues = rachas.getOrNull(corta.index + 1)
            val destino = when {
                antes == null -> despues!!
                despues == null -> antes
                piezas[antes.first].hablante == piezas[despues.first].hablante -> antes
                dura(antes) >= dura(despues) -> antes
                else -> despues
            }
            val h = piezas[destino.first].hablante
            for (i in corta.value) piezas[i].hablante = h
        }
    }

    /** Un cambio de hablante se mueve como mucho esto para caer en un final de frase. */
    private const val AJUSTE_FRASE_MS = 1_200L

    /**
     * Mueve cada cambio de hablante al final de frase más cercano (palabra anterior acabada en . ? ! …)
     * si está a menos de [AJUSTE_FRASE_MS] y no cruza otro cambio. Así «…artificial. Ahora, ¿qué…» no deja «Ahora» en
     * el turno anterior cuando whisper adelanta sus marcas.
     */
    private fun ajustarAFrases(piezas: List<Pieza>) {
        fun limite(k: Int): Boolean {
            if (k <= 0 || k >= piezas.size) return false
            val antes = piezas[k - 1]
            val fin = antes.palabra.texto.trimEnd().lastOrNull()
            return fin in setOf('.', '?', '!', '…')
        }
        // Posición actual de cada cambio: un cambio ya movido acota al siguiente, y cada turno conserva al menos una palabra.
        val cambios = (1 until piezas.size).filter { piezas[it].hablante != piezas[it - 1].hablante }.toMutableList()
        for (n in cambios.indices) {
            val c = cambios[n]
            if (limite(c)) continue
            val t = piezas[c].ini
            val desde = cambios.getOrNull(n - 1)?.plus(1) ?: 1
            val hasta = cambios.getOrNull(n + 1)?.minus(1) ?: (piezas.size - 1)
            val mejor = (desde..hasta).filter { limite(it) && kotlin.math.abs(piezas[it].ini - t) <= AJUSTE_FRASE_MS }
                .minByOrNull { kotlin.math.abs(piezas[it].ini - t) } ?: continue
            if (mejor < c) { val h = piezas[c].hablante; for (i in mejor until c) piezas[i].hablante = h }
            else { val h = piezas[c - 1].hablante; for (i in c until mejor) piezas[i].hablante = h }
            cambios[n] = mejor
        }
    }

    /** Une palabras: las que ya empiezan por espacio o son puntuación se pegan; el resto lleva un espacio. */
    fun unir(palabras: List<PalabraAsr>): String {
        val sb = StringBuilder()
        for (p in palabras) {
            val t = p.texto
            if (sb.isNotEmpty() && !t.startsWith(" ") && !(t.firstOrNull()?.let { it in ".,;:!?…)»" } ?: false)) sb.append(' ')
            sb.append(t)
        }
        return sb.toString().trim()
    }

    /**
     * Renumera los hablantes por orden de aparición en el texto (0, 1, 2…; [VARIOS] se conserva) y devuelve
     * también el índice de grupo original de cada nuevo número.
     */
    fun renumerar(segmentos: List<SegmentoHablado>): Pair<List<SegmentoHablado>, List<Int>> {
        val mapa = LinkedHashMap<Int, Int>()
        val res = segmentos.map { s ->
            if (s.hablante == VARIOS) s else s.copy(hablante = mapa.getOrPut(s.hablante) { mapa.size })
        }
        return res to mapa.keys.toList()
    }
}
