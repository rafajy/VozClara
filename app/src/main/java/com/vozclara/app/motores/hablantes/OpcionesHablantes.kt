package com.vozclara.app.motores.hablantes

import com.vozclara.app.comun.ModoUso
import kotlinx.serialization.Serializable

/** Preajuste de detección de hablantes (01_ESPECIFICACION.md §5). */
@Serializable
enum class PreajusteHablantes { REDUCIR, EQUILIBRADO, SEPARAR }

/** Qué hacer con las palabras dichas a la vez por dos hablantes. */
@Serializable
enum class Solapamiento { DOMINANTE, VARIOS }

/** Opciones de hablantes que se recuerdan entre usos (dentro de AjustesTranscripcion). */
@Serializable
data class AjustesHablantes(
    /** 0 = automático; 1–10 = número fijo. */
    val numero: Int = 0,
    val preajuste: PreajusteHablantes = PreajusteHablantes.EQUILIBRADO,
    // Avanzado
    /** null = la del preajuste. */
    val sensibilidad: Int? = null,
    /** Rango (solo con número automático); 0 = sin límite. */
    val minimo: Int = 0,
    val maximo: Int = 0,
    /** null = la del preajuste. */
    val turnoMinimoMs: Long? = null,
    val solapamiento: Solapamiento = Solapamiento.DOMINANTE,
    val reconocerConocidas: Boolean = true,
    /** Corrección 14: huella de voz elegida en Ajustes › Modelos de hablantes (null = la predeterminada). */
    val huella: String? = null,
    /** Corrección 14: segmentación elegida (null = pyannote 3.0, incluida en la app). */
    val segmentacion: String? = null,
)

/** Opciones resueltas que recibe el motor de hablantes. */
@Serializable
data class OpcionesHablantes(
    val numFijo: Int? = null,
    val minimo: Int? = null,
    val maximo: Int? = null,
    /** Distancia coseno máxima para unir dos grupos (agrupamiento por enlace medio). */
    val umbral: Float = 0.33f,
    val turnoMinimoMs: Long = 500,
    /** Duración máxima de cada ventana de huella de voz. */
    val ventanaMaxMs: Long = 8_000,
    /** Grupos con menos voz que esto en total se unen al grupo más parecido (hablantes «fantasma»). */
    val grupoMinimoMs: Long = 1_500,
    val solapamiento: Solapamiento = Solapamiento.DOMINANTE,
    val reconocerConocidas: Boolean = true,
    val hilos: Int = 4,
    /**
     * Corrección 14 (laboratorio de hablantes): huella y segmentación concretas. null = las de Ajustes;
     * [MotorHablantesLocal.SEGMENTACION_INCLUIDA] = la pyannote 3.0 de la app.
     */
    val huella: String? = null,
    val segmentacion: String? = null,
)

/**
 * Preajustes ajustados con los audios de prueba (3 voces sintéticas limpias, con ruido y con eco) y la huella CAM++:
 * con «Equilibrada» (umbral 0,35) las 3 voces salen bien limpias y con ruido; con eco aparece un grupo «fantasma» de 1 s que se une al más parecido (ver docs/DECISIONES.md, fase 08).
 */
object PreajustesHablantes {
    fun sensibilidad(p: PreajusteHablantes): Int = when (p) {
        PreajusteHablantes.REDUCIR -> 20
        PreajusteHablantes.EQUILIBRADO -> 50
        PreajusteHablantes.SEPARAR -> 75
    }

    /** Deslizador 0–100 → umbral lineal de 0,55 (agrupa mucho) a 0,15 (separa mucho). */
    fun umbral(sensibilidad: Int): Float = 0.55f - 0.40f * sensibilidad.coerceIn(0, 100) / 100f

    fun turnoMinimoMs(p: PreajusteHablantes): Long = when (p) {
        PreajusteHablantes.REDUCIR -> 1_000
        PreajusteHablantes.EQUILIBRADO -> 500
        PreajusteHablantes.SEPARAR -> 300
    }

    fun grupoMinimoMs(p: PreajusteHablantes): Long = when (p) {
        PreajusteHablantes.REDUCIR -> 3_000
        PreajusteHablantes.EQUILIBRADO -> 1_500
        PreajusteHablantes.SEPARAR -> 0
    }

    /** «Separar voces parecidas» usa huellas más finas (ventanas más cortas). */
    fun ventanaMs(p: PreajusteHablantes): Long = if (p == PreajusteHablantes.SEPARAR) 3_000 else 8_000

    /** Resuelve las opciones según el modo: Simple todo automático; Medio número y preajuste; Avanzado todo. */
    fun resolver(modo: ModoUso, a: AjustesHablantes, hilos: Int): OpcionesHablantes {
        val p = if (modo == ModoUso.SIMPLE) PreajusteHablantes.EQUILIBRADO else a.preajuste
        val avanzado = modo == ModoUso.AVANZADO
        val numero = if (modo == ModoUso.SIMPLE) 0 else a.numero.coerceIn(0, 10)
        val sens = if (avanzado) a.sensibilidad ?: sensibilidad(p) else sensibilidad(p)
        val minimo = if (avanzado && numero == 0) a.minimo.coerceIn(0, 10).takeIf { it > 0 } else null
        val maximo = if (avanzado && numero == 0) a.maximo.coerceIn(0, 10).takeIf { it > 0 } else null
        return OpcionesHablantes(
            numFijo = numero.takeIf { it > 0 },
            minimo = minimo,
            maximo = maximo?.let { mx -> minimo?.let { maxOf(mx, it) } ?: mx },
            umbral = umbral(sens),
            turnoMinimoMs = if (avanzado) (a.turnoMinimoMs ?: turnoMinimoMs(p)).coerceIn(0, 5_000) else turnoMinimoMs(p),
            ventanaMaxMs = ventanaMs(p),
            grupoMinimoMs = if (numero > 0) 0 else grupoMinimoMs(p),
            solapamiento = if (avanzado) a.solapamiento else Solapamiento.DOMINANTE,
            reconocerConocidas = a.reconocerConocidas,
            hilos = hilos,
        )
    }
}
