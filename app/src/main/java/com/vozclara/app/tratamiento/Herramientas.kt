package com.vozclara.app.tratamiento

import androidx.annotation.StringRes
import com.vozclara.app.R
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/** Tipos de efecto del DSP en C++ (deben coincidir con `TipoEfecto` de nativo/src/main/cpp/dsp/efectos.h). */
object TipoDsp {
    const val GANANCIA = 0; const val PASO_ALTO = 1; const val PASO_BAJO = 2; const val EQ_GRAFICO = 3; const val EQ_PARAMETRICO = 4
    const val COMPRESOR = 5; const val PUERTA = 6; const val LIMITADOR = 7; const val DECLIP = 8; const val DEESSER = 9
    const val DECLICK = 10; const val DEHUM = 11; const val RUIDO = 12; const val REVERB = 13; const val NORMALIZAR = 14
    const val REALCE = 15; const val MONO = 16; const val FUNDIDOS = 17; const val CORTAR = 18; const val RECORTAR = 19
    const val RECORTAR_SILENCIOS = 20
    /** Mejora de voz por IA (sherpa-onnx, en Kotlin; no es del DSP en C++): [modelo, mezcla 0–1, límite de atenuación dB]. */
    const val IA = 100
}

/** Un paso del DSP: tipo y parámetros. */
class PasoDsp(val tipo: Int, val parametros: FloatArray)

/** Ajuste de una herramienta (modo Avanzado). Con [opciones], es una elección: el valor es el índice. */
class Parametro(
    @StringRes val etiqueta: Int,
    val min: Float,
    val max: Float,
    val paso: Float,
    @StringRes val unidad: Int = 0,
    val opciones: List<Int> = emptyList(),
    /** Valor real de cada opción (si no, el índice). */
    val valoresOpciones: List<Float> = emptyList(),
    /** Número de banda (1…) para los parámetros repetidos por banda; 0 = no es de una banda. */
    val banda: Int = 0,
)

/** Ajustes rápidos (modo Medio): intensidad baja/media/alta u opciones propias de la herramienta. */
class Nivel(@StringRes val etiqueta: Int, val valores: FloatArray)

private fun n(@StringRes e: Int, vararg v: Float) = Nivel(e, v)
private val BMA = listOf(R.string.nivel_baja, R.string.nivel_media, R.string.nivel_alta)

/**
 * Herramientas de la pantalla Tratar (docs/01_ESPECIFICACION.md §4). Cada operación guardada es una herramienta con
 * sus valores (en el orden de [parametros]); [pasos] los convierte en llamadas al DSP.
 */
enum class Herramienta(
    @StringRes val titulo: Int,
    @StringRes val descripcion: Int,
    val parametros: List<Parametro>,
    val niveles: List<Nivel>,
    val pasos: (FloatArray) -> List<PasoDsp>,
    val nivelPorDefecto: Int = 1,
    val cambiaDuracion: Boolean = false,
    val necesitaSeleccion: Boolean = false,
    val soloAvanzado: Boolean = false,
    /** En Medio se muestran también los ajustes (ecualizador gráfico). */
    val ajustesEnMedio: Boolean = false,
    /** Solo si está activada en Ajustes › Laboratorio. */
    val laboratorio: Boolean = false,
) {
    VOZ_IA(
        R.string.h_voz_ia, R.string.h_voz_ia_d,
        listOf(Parametro(R.string.p_modelo, 0f, 3f, 1f, opciones = listOf(R.string.o_ia_auto, R.string.o_ia_ligero, R.string.o_ia_calidad, R.string.o_ia_alta)),
            Parametro(R.string.p_intensidad, 0f, 1f, 0.05f), Parametro(R.string.p_limite_atenuacion, 0f, 60f, 1f, R.string.u_db)),
        listOf(n(BMA[0], 0f, 0.6f, 0f), n(BMA[1], 0f, 0.85f, 0f), n(BMA[2], 0f, 1f, 0f)),
        { listOf(PasoDsp(TipoDsp.IA, it)) },
    ),
    AISLAR(
        R.string.h_aislar, R.string.h_aislar_d,
        listOf(Parametro(R.string.p_modelo, 0f, 3f, 1f, opciones = listOf(R.string.o_ia_auto, R.string.o_ia_ligero, R.string.o_ia_calidad, R.string.o_ia_alta)),
            Parametro(R.string.p_umbral, -80f, -20f, 1f, R.string.u_dbfs)),
        listOf(n(BMA[0], 0f, -55f), n(BMA[1], 0f, -48f), n(BMA[2], 0f, -42f)),
        { v -> listOf(PasoDsp(TipoDsp.IA, floatArrayOf(v[0], 1f, 0f)), PasoDsp(TipoDsp.PUERTA, floatArrayOf(v[1], 40f, 2f, 120f, 150f))) },
        laboratorio = true,
    ),
    RUIDO(
        R.string.h_ruido, R.string.h_ruido_d,
        listOf(Parametro(R.string.p_reduccion, 3f, 30f, 1f, R.string.u_db), Parametro(R.string.p_sobresustraccion, 0.5f, 4f, 0.1f, R.string.u_veces),
            Parametro(R.string.p_suavizado, 0f, 0.9f, 0.05f)),
        listOf(n(BMA[0], 8f, 1.2f, 0.5f), n(BMA[1], 12f, 1.5f, 0.5f), n(BMA[2], 18f, 2f, 0.6f)),
        { listOf(PasoDsp(TipoDsp.RUIDO, it)) },
    ),
    ECO(
        R.string.h_eco, R.string.h_eco_d, parametrosReverb(),
        listOf(n(BMA[0], 0.3f, 20f, 0.5f, 8f), n(BMA[1], 0.4f, 20f, 0.8f, 12f), n(BMA[2], 0.5f, 20f, 1.1f, 18f)),
        { listOf(PasoDsp(TipoDsp.REVERB, it)) },
    ),
    REVERB(
        R.string.h_reverb, R.string.h_reverb_d, parametrosReverb(),
        listOf(n(BMA[0], 0.5f, 50f, 0.6f, 8f), n(BMA[1], 0.8f, 50f, 0.9f, 12f), n(BMA[2], 1.2f, 50f, 1.2f, 18f)),
        { listOf(PasoDsp(TipoDsp.REVERB, it)) },
    ),
    REALCE(
        R.string.h_realce, R.string.h_realce_d,
        listOf(Parametro(R.string.p_intensidad, 0f, 1f, 0.05f)),
        listOf(n(BMA[0], 0.3f), n(BMA[1], 0.6f), n(BMA[2], 1f)),
        { listOf(PasoDsp(TipoDsp.REALCE, it)) },
    ),
    NORMALIZAR(
        R.string.h_normalizar, R.string.h_normalizar_d,
        listOf(Parametro(R.string.p_modo, 0f, 1f, 1f, opciones = listOf(R.string.o_sonoridad, R.string.o_pico)),
            Parametro(R.string.p_objetivo, -30f, 0f, 0.5f, R.string.u_db_lufs), Parametro(R.string.p_techo, -6f, 0f, 0.1f, R.string.u_dbfs)),
        listOf(n(R.string.nivel_voz16, 0f, -16f, -1f), n(R.string.nivel_emision23, 0f, -23f, -1f), n(R.string.nivel_pico1, 1f, -1f, 0f)),
        { listOf(PasoDsp(TipoDsp.NORMALIZAR, it)) }, nivelPorDefecto = 0,
    ),
    CLICS(
        R.string.h_clics, R.string.h_clics_d,
        listOf(Parametro(R.string.p_umbral_clic, 4f, 30f, 1f, R.string.u_veces), Parametro(R.string.p_duracion_max, 0.2f, 3f, 0.1f, R.string.u_ms)),
        listOf(n(BMA[0], 16f, 0.5f), n(BMA[1], 11f, 1f), n(BMA[2], 7f, 2f)),
        { listOf(PasoDsp(TipoDsp.DECLICK, it)) },
    ),
    ZUMBIDO(
        R.string.h_zumbido, R.string.h_zumbido_d,
        listOf(Parametro(R.string.p_frecuencia, 0f, 2f, 1f, opciones = listOf(R.string.o_detectar, R.string.o_50, R.string.o_60), valoresOpciones = listOf(0f, 50f, 60f)),
            Parametro(R.string.p_armonicos, 1f, 10f, 1f), Parametro(R.string.p_q, 5f, 80f, 1f)),
        listOf(n(BMA[0], 0f, 2f, 40f), n(BMA[1], 0f, 4f, 30f), n(BMA[2], 0f, 8f, 20f)),
        { v -> listOf(PasoDsp(TipoDsp.DEHUM, floatArrayOf(listOf(0f, 50f, 60f)[v[0].toInt().coerceIn(0, 2)], v[1], v[2]))) },
    ),
    PICOS(
        R.string.h_picos, R.string.h_picos_d,
        listOf(Parametro(R.string.p_ganancia_tras, -12f, 0f, 0.5f, R.string.u_db), Parametro(R.string.p_techo, -6f, 0f, 0.1f, R.string.u_dbfs)),
        listOf(n(BMA[0], -1f, -0.5f), n(BMA[1], -3f, -1f), n(BMA[2], -6f, -1f)),
        { v -> listOf(PasoDsp(TipoDsp.DECLIP, floatArrayOf(v[0])), PasoDsp(TipoDsp.LIMITADOR, floatArrayOf(v[1], 80f))) },
    ),
    ECUALIZADOR(
        R.string.h_eq, R.string.h_eq_d,
        listOf(31, 62, 125, 250, 500, 1000, 2000, 4000, 8000, 16000).map { Parametro(bandaEq(it), -12f, 12f, 0.5f, R.string.u_db) },
        listOf(
            n(R.string.nivel_plano, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f),
            n(R.string.nivel_voz_clara, -6f, -4f, -2f, -1f, 0f, 1f, 3f, 3f, 1f, 0f),
            n(R.string.nivel_menos_graves, -9f, -6f, -3f, -1f, 0f, 0f, 0f, 0f, 0f, 0f),
            n(R.string.nivel_menos_agudos, 0f, 0f, 0f, 0f, 0f, 0f, -1f, -3f, -6f, -9f),
        ),
        { listOf(PasoDsp(TipoDsp.EQ_GRAFICO, it)) }, ajustesEnMedio = true,
    ),
    EQ_PARAMETRICO(
        R.string.h_eq_param, R.string.h_eq_param_d,
        (1..6).flatMap { b ->
            listOf(
                Parametro(R.string.p_banda_tipo, 0f, 6f, 1f, opciones = listOf(R.string.o_apagada, R.string.o_pico_eq, R.string.o_estante_bajo,
                    R.string.o_estante_alto, R.string.o_paso_alto, R.string.o_paso_bajo, R.string.o_notch), banda = b),
                Parametro(R.string.p_frecuencia_hz, 20f, 20000f, 10f, R.string.u_hz, banda = b),
                Parametro(R.string.p_ganancia, -18f, 18f, 0.5f, R.string.u_db, banda = b),
                Parametro(R.string.p_q, 0.1f, 10f, 0.1f, banda = b),
            )
        },
        listOf(Nivel(R.string.nivel_plano, FloatArray(24) { i -> when (i % 4) { 0 -> 0f; 1 -> listOf(100f, 250f, 1000f, 3000f, 6000f, 10000f)[i / 4]; 2 -> 0f; else -> 1f } })),
        { listOf(PasoDsp(TipoDsp.EQ_PARAMETRICO, it)) }, nivelPorDefecto = 0, soloAvanzado = true,
    ),
    PASO_ALTO(
        R.string.h_paso_alto, R.string.h_paso_alto_d,
        listOf(Parametro(R.string.p_frecuencia_hz, 20f, 500f, 5f, R.string.u_hz), parametroOrden()),
        listOf(n(BMA[0], 60f, 0f), n(BMA[1], 100f, 0f), n(BMA[2], 150f, 1f)),
        { v -> listOf(PasoDsp(TipoDsp.PASO_ALTO, floatArrayOf(v[0], if (v[1] >= 0.5f) 4f else 2f))) },
    ),
    PASO_BAJO(
        R.string.h_paso_bajo, R.string.h_paso_bajo_d,
        listOf(Parametro(R.string.p_frecuencia_hz, 1000f, 20000f, 100f, R.string.u_hz), parametroOrden()),
        listOf(n(BMA[0], 12000f, 0f), n(BMA[1], 8000f, 0f), n(BMA[2], 5000f, 1f)),
        { v -> listOf(PasoDsp(TipoDsp.PASO_BAJO, floatArrayOf(v[0], if (v[1] >= 0.5f) 4f else 2f))) },
    ),
    PUERTA(
        R.string.h_puerta, R.string.h_puerta_d,
        listOf(Parametro(R.string.p_umbral, -80f, -10f, 1f, R.string.u_dbfs), Parametro(R.string.p_atenuacion, 0f, 60f, 1f, R.string.u_db),
            Parametro(R.string.p_ataque, 0.1f, 20f, 0.1f, R.string.u_ms), Parametro(R.string.p_mantener, 0f, 500f, 10f, R.string.u_ms),
            Parametro(R.string.p_relajacion, 10f, 1000f, 10f, R.string.u_ms)),
        listOf(n(BMA[0], -55f, 10f, 2f, 100f, 200f), n(BMA[1], -45f, 20f, 2f, 80f, 150f), n(BMA[2], -38f, 30f, 2f, 60f, 100f)),
        { listOf(PasoDsp(TipoDsp.PUERTA, it)) },
    ),
    COMPRESOR(
        R.string.h_compresor, R.string.h_compresor_d,
        listOf(Parametro(R.string.p_umbral, -50f, 0f, 1f, R.string.u_dbfs), Parametro(R.string.p_relacion, 1f, 20f, 0.5f, R.string.u_a1),
            Parametro(R.string.p_ataque, 0.1f, 100f, 0.5f, R.string.u_ms), Parametro(R.string.p_relajacion, 10f, 1000f, 10f, R.string.u_ms),
            Parametro(R.string.p_rodilla, 0f, 20f, 1f, R.string.u_db), Parametro(R.string.p_ganancia, -10f, 20f, 0.5f, R.string.u_db)),
        listOf(n(BMA[0], -18f, 2f, 15f, 150f, 6f, 2f), n(BMA[1], -24f, 3f, 10f, 150f, 6f, 4f), n(BMA[2], -30f, 5f, 5f, 120f, 6f, 7f)),
        { listOf(PasoDsp(TipoDsp.COMPRESOR, it)) },
    ),
    DEESSER(
        R.string.h_deesser, R.string.h_deesser_d,
        listOf(Parametro(R.string.p_frecuencia_hz, 3000f, 12000f, 100f, R.string.u_hz), Parametro(R.string.p_umbral, -60f, 0f, 1f, R.string.u_dbfs),
            Parametro(R.string.p_reduccion, 0f, 20f, 0.5f, R.string.u_db)),
        listOf(n(BMA[0], 6500f, -26f, 4f), n(BMA[1], 6000f, -32f, 8f), n(BMA[2], 5500f, -38f, 12f)),
        { listOf(PasoDsp(TipoDsp.DEESSER, it)) },
    ),
    SILENCIOS(
        R.string.h_silencios, R.string.h_silencios_d,
        listOf(Parametro(R.string.p_silencio_min, 300f, 5000f, 100f, R.string.u_ms), Parametro(R.string.p_dejar, 50f, 2000f, 50f, R.string.u_ms),
            Parametro(R.string.p_umbral_auto, -70f, 0f, 1f, R.string.u_dbfs)),
        listOf(n(R.string.nivel_pausas_largas, 2000f, 800f, 0f), n(R.string.nivel_pausas_medias, 1000f, 500f, 0f), n(R.string.nivel_pausas_cortas, 600f, 300f, 0f)),
        { v -> listOf(PasoDsp(TipoDsp.RECORTAR_SILENCIOS, floatArrayOf(v[2], v[0], v[1]))) }, cambiaDuracion = true,
    ),
    RECORTE(
        R.string.h_recorte, R.string.h_recorte_d,
        listOf(Parametro(R.string.p_modo, 0f, 1f, 1f, opciones = listOf(R.string.o_quitar_sel, R.string.o_conservar_sel))),
        listOf(n(R.string.o_quitar_sel, 0f), n(R.string.o_conservar_sel, 1f)),
        { v -> listOf(PasoDsp(if (v[0] >= 0.5f) TipoDsp.RECORTAR else TipoDsp.CORTAR, FloatArray(0))) },
        nivelPorDefecto = 0, cambiaDuracion = true, necesitaSeleccion = true,
    ),
    GANANCIA(
        R.string.h_ganancia, R.string.h_ganancia_d,
        listOf(Parametro(R.string.p_ganancia, -24f, 24f, 0.5f, R.string.u_db)),
        listOf(n(R.string.nivel_menos6, -6f), n(R.string.nivel_menos3, -3f), n(R.string.nivel_mas3, 3f), n(R.string.nivel_mas6, 6f)),
        { listOf(PasoDsp(TipoDsp.GANANCIA, it)) }, nivelPorDefecto = 2,
    ),
    MONO(
        R.string.h_mono, R.string.h_mono_d,
        listOf(Parametro(R.string.p_modo, 0f, 2f, 1f, opciones = listOf(R.string.o_mezclar, R.string.o_izquierdo, R.string.o_derecho))),
        listOf(n(R.string.o_mezclar, 0f), n(R.string.o_izquierdo, 1f), n(R.string.o_derecho, 2f)),
        { listOf(PasoDsp(TipoDsp.MONO, it)) }, nivelPorDefecto = 0,
    ),
    FUNDIDOS(
        R.string.h_fundidos, R.string.h_fundidos_d,
        listOf(Parametro(R.string.p_entrada, 0f, 10000f, 100f, R.string.u_ms), Parametro(R.string.p_salida, 0f, 10000f, 100f, R.string.u_ms)),
        listOf(n(R.string.nivel_corto, 500f, 500f), n(R.string.nivel_medio, 2000f, 2000f), n(R.string.nivel_largo, 5000f, 5000f)),
        { listOf(PasoDsp(TipoDsp.FUNDIDOS, it)) },
    ),
    ;

    /** Valores por defecto (los del nivel por defecto). */
    val porDefecto: FloatArray get() = niveles[nivelPorDefecto].valores.copyOf()

    companion object {
        private val json = Json
        fun valoresAJson(v: FloatArray): String = json.encodeToString(ListSerializer(Float.serializer()), v.toList())
        fun valoresDeJson(t: String): FloatArray = runCatching { json.decodeFromString(ListSerializer(Float.serializer()), t).toFloatArray() }.getOrDefault(FloatArray(0))
        fun de(nombre: String): Herramienta? = entries.firstOrNull { it.name == nombre }

        /** Completa [v] con los valores por defecto si le faltan (operaciones guardadas con versiones anteriores). */
        fun completar(h: Herramienta, v: FloatArray): FloatArray =
            if (v.size >= h.parametros.size) v else FloatArray(h.parametros.size) { i -> v.getOrElse(i) { h.porDefecto.getOrElse(i) { 0f } } }
    }
}

private fun parametrosReverb() = listOf(
    Parametro(R.string.p_t60, 0.1f, 2f, 0.05f, R.string.u_s), Parametro(R.string.p_retardo, 5f, 150f, 5f, R.string.u_ms),
    Parametro(R.string.p_intensidad, 0f, 2f, 0.05f), Parametro(R.string.p_suelo, 3f, 30f, 1f, R.string.u_db),
)

private fun parametroOrden() = Parametro(R.string.p_pendiente, 0f, 1f, 1f, opciones = listOf(R.string.o_12db, R.string.o_24db))

@StringRes
private fun bandaEq(hz: Int): Int = when (hz) {
    31 -> R.string.b_31; 62 -> R.string.b_62; 125 -> R.string.b_125; 250 -> R.string.b_250; 500 -> R.string.b_500
    1000 -> R.string.b_1k; 2000 -> R.string.b_2k; 4000 -> R.string.b_4k; 8000 -> R.string.b_8k; else -> R.string.b_16k
}
