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
        velocidadMedida(modelo.id, mediciones)?.let { return it }
        if (modelo.xTiempoReal > 0f) return modelo.xTiempoReal
        return PRUDENTE.getOrNull(modelo.velocidad - 1)
    }

    /**
     * Velocidad medida de [modeloId] (corrección 8): la mediana de las 3 últimas transcripciones **reales** largas si
     * las hay; si no, la última prueba de «Medir ahora» × [FACTOR_PRUEBA]. La prueba transcribe 20 s con la app en
     * pantalla y el móvil frío; un trabajo de una hora suele ir con la pantalla apagada y se calienta (en el móvil de
     * pruebas, Parakeet dio 23,6× en la prueba y ≈1× en una grabación real de 1 h antes de esta corrección).
     */
    fun velocidadMedida(modeloId: String, mediciones: List<MedicionVoz>): Float? {
        val delModelo = mediciones.filter { it.modelo == modeloId && it.velocidad > 0f }
        val reales = delModelo.filter { it.real }.sortedByDescending { it.instante }.take(3).map { it.velocidad }.sorted()
        if (reales.isNotEmpty()) return reales[reales.size / 2]
        return delModelo.filter { !it.real }.maxByOrNull { it.instante }?.velocidad?.times(FACTOR_PRUEBA)
    }

    /** Parte de la velocidad de la prueba que se supone en un trabajo largo mientras no haya uno real medido. */
    const val FACTOR_PRUEBA = 0.5f

    /** Segundos estimados para transcribir [duracionMs] de audio, o null si no se puede estimar. */
    fun segundos(duracionMs: Long, modelo: ModeloWhisper?, mediciones: List<MedicionVoz>): Long? {
        val v = velocidad(modelo, mediciones) ?: return null
        return (duracionMs / 1000f / v).toLong()
    }
}
