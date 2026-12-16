package com.vozclara.app.tratamiento

/** Resultado del análisis automático de un ámbito (ruido, zumbido, saturación, sonoridad). */
data class AnalisisAudio(
    val lufs: Float,
    val picoDb: Float,
    val ruidoDb: Float,
    val vozDb: Float,
    val snrDb: Float,
    val zumbidoHz: Float,
    val zumbidoDb: Float,
    val saturacionPct: Float,
    val clicsPorMin: Float,
) {
    val hayZumbido: Boolean get() = zumbidoHz > 0f
    val haySaturacion: Boolean get() = saturacionPct >= 0.05f
    val hayClics: Boolean get() = clicsPorMin >= 20f
    /** Ruido de fondo apreciable: el fondo está alto o poco por debajo de la voz. */
    val hayRuido: Boolean get() = ruidoDb > -60f && snrDb < 35f
    val volumenBajo: Boolean get() = lufs > -150f && lufs < -20f
    val volumenAlto: Boolean get() = lufs > -12f

    companion object {
        fun de(v: FloatArray?): AnalisisAudio? = v?.takeIf { it.size >= 9 }?.let {
            AnalisisAudio(it[0], it[1], it[2], it[3], it[4], it[5], it[6], it[7], it[8])
        }
    }
}

/** Una herramienta con sus valores, lista para guardarse como operación. */
data class OperacionPropuesta(val herramienta: Herramienta, val valores: FloatArray, val detalle: Int = 0) {
    override fun equals(other: Any?) = other is OperacionPropuesta && other.herramienta == herramienta && other.valores.contentEquals(valores)
    override fun hashCode() = herramienta.hashCode() * 31 + valores.contentHashCode()
}

/**
 * «Mejorar automáticamente» (modo Simple): elige la cadena según el análisis. El orden importa: primero se reparan
 * zumbidos, saturación y clics; después se quita el ruido (IA), se realza la voz y al final se iguala el volumen.
 */
object AutoMejora {
    fun cadena(a: AnalisisAudio): List<OperacionPropuesta> = buildList {
        if (a.hayZumbido) {
            val f = if (a.zumbidoHz >= 55f) 2f else 1f
            add(OperacionPropuesta(Herramienta.ZUMBIDO, floatArrayOf(f, 4f, 30f)))
        }
        add(OperacionPropuesta(Herramienta.PASO_ALTO, floatArrayOf(80f, 0f)))
        if (a.haySaturacion) add(OperacionPropuesta(Herramienta.PICOS, Herramienta.PICOS.niveles[1].valores.copyOf()))
        if (a.hayClics) add(OperacionPropuesta(Herramienta.CLICS, Herramienta.CLICS.niveles[1].valores.copyOf()))
        if (a.hayRuido) {
            // Fase 11: el ruido se quita con la mejora de voz por IA (el mejor modelo que haya en el móvil).
            val nivel = when {
                a.snrDb < 12f -> 2
                a.snrDb < 22f -> 1
                else -> 0
            }
            add(OperacionPropuesta(Herramienta.VOZ_IA, Herramienta.VOZ_IA.niveles[nivel].valores.copyOf()))
        }
        add(OperacionPropuesta(Herramienta.REALCE, Herramienta.REALCE.niveles[0].valores.copyOf()))
        add(OperacionPropuesta(Herramienta.NORMALIZAR, Herramienta.NORMALIZAR.niveles[0].valores.copyOf()))
    }
}
