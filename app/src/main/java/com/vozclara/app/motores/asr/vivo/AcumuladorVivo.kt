package com.vozclara.app.motores.asr.vivo

import com.vozclara.app.motores.asr.PalabraAsr
import com.vozclara.app.motores.asr.SegmentoAsr

/** Texto en vivo: segmentos confirmados (no cambian) y el provisional (se reescribe). */
data class TextoVivo(val confirmados: List<SegmentoAsr> = emptyList(), val provisional: String = "") {
    val confirmado: String get() = confirmados.joinToString(" ") { it.texto }
}

/** Lo que llega de un motor en vivo (sobre todo de la nube; el local usa [AcumuladorVivo] directamente). */
sealed interface EventoVivo {
    /** Texto provisional; sustituye al anterior. [id] agrupa parciales y final de un mismo turno. */
    data class Parcial(val texto: String, val id: String? = null) : EventoVivo
    /** Texto definitivo. Si ya hay uno con el mismo [id], lo sustituye (versión con formato o con tiempos). */
    data class Final(
        val texto: String, val inicioMs: Long? = null, val finMs: Long? = null,
        val palabras: List<PalabraAsr> = emptyList(), val id: String? = null,
    ) : EventoVivo
    /** Trozo definitivo que se añade al final del texto (Mistral). */
    data class Delta(val texto: String) : EventoVivo
    /** Fin de turno: el siguiente texto empieza segmento nuevo. */
    data object FinTurno : EventoVivo
    /** El servidor aceptó la configuración: ya se puede enviar audio (Speechmatics). */
    data object Listo : EventoVivo
    /** El servidor terminó (tras pedirle cerrar). */
    data object Fin : EventoVivo
    data class Error(val clave: String, val detalle: String = "") : EventoVivo
}

/**
 * Junta los eventos en segmentos (lógica pura, con tests, segura entre hilos).
 * Los finales sin id se unen al segmento anterior si este no acaba en punto, el hueco es corto y no es muy largo
 * (Speechmatics y Deepgram mandan trozos de pocas palabras). [desplazamientoMs] se suma a los tiempos (reconexiones).
 */
class AcumuladorVivo {
    private val segmentos = ArrayList<SegmentoAsr>()
    private val ids = ArrayList<String?>()
    private var provisional = ""
    private var turnoAbierto = false
    @Volatile var desplazamientoMs = 0L

    @Synchronized fun texto(): TextoVivo = TextoVivo(segmentos.toList(), provisional)

    @Synchronized fun segmentos(): List<SegmentoAsr> = segmentos.toList()

    @Synchronized fun provisional(t: String) { provisional = t.trim() }

    /** Aplica un evento. [ahoraMs] = audio enviado hasta ahora (para eventos sin tiempos). Devuelve true si cambió el texto. */
    @Synchronized fun aplicar(e: EventoVivo, ahoraMs: Long): Boolean {
        when (e) {
            is EventoVivo.Parcial -> { provisional = e.texto.trim(); return true }
            is EventoVivo.Final -> {
                val t = e.texto.trim()
                val i = if (e.id != null) ids.indexOf(e.id) else -1
                // Sustituir uno ya confirmado (versión con formato, repaso con Parakeet) no toca el provisional del
                // turno siguiente, que ya puede haber empezado (corrección 10: si no, el texto en curso parpadeaba).
                if (i < 0) { provisional = ""; turnoAbierto = false }
                if (t.isEmpty()) return true
                val fin = e.finMs?.plus(desplazamientoMs) ?: ahoraMs
                val inicio = e.inicioMs?.plus(desplazamientoMs) ?: (segmentos.lastOrNull()?.finMs ?: 0L).coerceAtMost(fin)
                val palabras = e.palabras.map { it.copy(inicioMs = it.inicioMs + desplazamientoMs, finMs = it.finMs + desplazamientoMs) }
                val confianza = if (palabras.isEmpty()) 1f else palabras.map { it.prob }.average().toFloat()
                val nuevo = SegmentoAsr(inicio, fin, t, confianza, palabras)
                if (i >= 0) { segmentos[i] = nuevo; return true }
                confirmar(nuevo, e.id)
                return true
            }
            is EventoVivo.Delta -> {
                if (e.texto.isEmpty()) return false
                val ultimo = segmentos.lastOrNull()
                if (turnoAbierto && ultimo != null) {
                    val t = (ultimo.texto + e.texto).replace(Regex("\\s+"), " ")
                    segmentos[segmentos.lastIndex] = ultimo.copy(texto = t, finMs = maxOf(ultimo.finMs, ahoraMs))
                    if (FIN_FRASE.containsMatchIn(t.trimEnd())) turnoAbierto = false
                } else {
                    val t = e.texto.trimStart()
                    if (t.isEmpty()) return false
                    segmentos += SegmentoAsr((ultimo?.finMs ?: 0L).coerceAtMost(ahoraMs), ahoraMs, t, 1f, emptyList())
                    ids += null
                    turnoAbierto = !FIN_FRASE.containsMatchIn(t.trimEnd())
                }
                provisional = ""
                return true
            }
            EventoVivo.FinTurno -> { turnoAbierto = false; return false }
            EventoVivo.Fin, EventoVivo.Listo, is EventoVivo.Error -> return false
        }
    }

    /** Añade un segmento definitivo (motor local o nube), uniéndolo al anterior si procede. */
    @Synchronized fun confirmar(s: SegmentoAsr, id: String? = null) {
        val ultimo = segmentos.lastOrNull()
        if (id == null && ultimo != null && ids.last() == null && !FIN_FRASE.containsMatchIn(ultimo.texto.trimEnd()) &&
            s.inicioMs - ultimo.finMs < UNIR_HUECO_MS && ultimo.texto.length + s.texto.length < UNIR_MAX_CARACTERES
        ) {
            val palabras = ultimo.palabras + s.palabras
            segmentos[segmentos.lastIndex] = ultimo.copy(
                finMs = maxOf(ultimo.finMs, s.finMs), texto = "${ultimo.texto} ${s.texto}".replace(Regex("\\s+"), " ").trim(),
                palabras = palabras,
                confianza = if (palabras.isEmpty()) minOf(ultimo.confianza, s.confianza) else palabras.map { it.prob }.average().toFloat(),
            )
        } else {
            segmentos += s; ids += id
        }
    }

    /** Pasa el provisional a definitivo (al terminar, si el servidor no llegó a confirmarlo). */
    @Synchronized fun consolidar(ahoraMs: Long) {
        if (provisional.isNotBlank()) aplicar(EventoVivo.Final(provisional), ahoraMs)
        provisional = ""
    }

    companion object {
        private val FIN_FRASE = Regex("[.?!…]$")
        const val UNIR_HUECO_MS = 1_500L
        const val UNIR_MAX_CARACTERES = 400
    }
}
