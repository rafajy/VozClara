package com.vozclara.app.motores.asr

import com.vozclara.app.datos.ajustes.MedicionVoz
import com.vozclara.app.motores.modelos.ModeloWhisper

/**
 * Cuánto tardará una transcripción en el móvil (bloque 2): con la última medición de «Rendimiento de voz › Medir
 * ahora» de ese modelo y, si no la hay, con una velocidad prudente según su «velocidad» del catálogo (medida en un
 * Dimensity 8400: turbo q8_0 hizo 103 s de audio en 45 s, ≈2,3× tiempo real con VAD).
 */
object EstimacionTiempo {
    /** Desde esta duración se avisa antes de transcribir en el móvil. */
    const val AVISO_DESDE_MS = 60 * 60_000L

    /** ×tiempo real supuesto por valor de «velocidad» del catálogo (1 = el más lento) cuando no hay medición. */
    private val PRUDENTE = floatArrayOf(0.4f, 0.8f, 1.2f, 2f, 6f)

    fun velocidad(modelo: ModeloWhisper?, mediciones: List<MedicionVoz>): Float? {
        if (modelo == null) return null
        mediciones.filter { it.modelo == modelo.id && it.velocidad > 0f }.maxByOrNull { it.instante }?.let { return it.velocidad }
        if (modelo.xTiempoReal > 0f) return modelo.xTiempoReal
        return PRUDENTE.getOrNull(modelo.velocidad - 1)
    }

    /** Segundos estimados para transcribir [duracionMs] de audio, o null si no se puede estimar. */
    fun segundos(duracionMs: Long, modelo: ModeloWhisper?, mediciones: List<MedicionVoz>): Long? {
        val v = velocidad(modelo, mediciones) ?: return null
        return (duracionMs / 1000f / v).toLong()
    }
}
