package com.vozclara.app.motores.nube

import com.vozclara.app.datos.bd.SumaUso

/** Uso de un proveedor que necesita la lógica de cupos. */
data class EstadoUso(
    val dia: SumaUso = SumaUso(0, 0, 0),
    val mes: SumaUso = SumaUso(0, 0, 0),
    val total: SumaUso = SumaUso(0, 0, 0),
    /** El proveedor respondió que el cupo del día (o el crédito) se acabó. */
    val agotadoHoy: Boolean = false,
)

/** Cuánto se ha gastado frente a los límites de `proveedores.json` (lógica pura, con tests). */
object LogicaCupos {
    /** Neuronas de Cloudflare gastadas con [audioMs] de audio. */
    fun neuronas(l: Limites, audioMs: Long): Double = (l.neuronasMinAudio ?: 0.0) * audioMs / 60_000.0

    /** Saldo estimado de un proveedor de crédito (null si no aplica). */
    fun saldo(p: Proveedor, e: EstadoUso): Double? {
        val credito = p.limites.credito ?: return null
        val coste = p.limites.costeHora ?: return null
        return (credito - e.total.audioMs / 3_600_000.0 * coste).coerceAtLeast(0.0)
    }

    /** Fracción gastada del límite más ajustado (0–1), o null si el proveedor no publica límites. */
    fun fraccionUsada(p: Proveedor, e: EstadoUso): Float? {
        val l = p.limites
        val fracciones = buildList {
            l.peticionesDia?.let { add(e.dia.peticiones.toDouble() / it) }
            l.tokensDia?.let { add(e.dia.tokens.toDouble() / it) }
            l.audioSegDia?.let { add(e.dia.audioMs / 1000.0 / it) }
            l.audioSegMes?.let { add(e.mes.audioMs / 1000.0 / it) }
            l.neuronasDia?.let { add(neuronas(l, e.dia.audioMs) / it) }
            val credito = l.credito
            if (credito != null && credito > 0 && l.costeHora != null) add(1 - (saldo(p, e) ?: 0.0) / credito)
        }
        return fracciones.maxOrNull()?.toFloat()?.coerceIn(0f, 1f)
    }

    /** true si hoy no se puede usar: lo dijo el proveedor o la cuenta propia supera algún límite. */
    fun agotado(p: Proveedor, e: EstadoUso): Boolean = e.agotadoHoy || (fraccionUsada(p, e) ?: 0f) >= 1f

    /** Segundos de audio que quedan hoy según los límites conocidos (null = sin límite publicado). */
    fun audioRestanteS(p: Proveedor, e: EstadoUso): Long? {
        val l = p.limites
        val restos = buildList {
            l.audioSegDia?.let { add(it - e.dia.audioMs / 1000) }
            l.audioSegMes?.let { add(it - e.mes.audioMs / 1000) }
            val porMin = l.neuronasMinAudio
            if (l.neuronasDia != null && porMin != null && porMin > 0) add(((l.neuronasDia - neuronas(l, e.dia.audioMs)) / porMin * 60).toLong())
            val saldo = saldo(p, e)
            val coste = l.costeHora
            if (saldo != null && coste != null && coste > 0) add((saldo / coste * 3600).toLong())
        }
        return restos.minOrNull()?.coerceAtLeast(0)
    }
}
