package com.vozclara.app.captura.grabacion

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import javax.inject.Inject
import javax.inject.Singleton

enum class FaseGrabacion { INACTIVA, GRABANDO, PAUSADA, GUARDANDO }

/** Motivo de un aviso del servicio de grabación para mostrar en la pantalla Grabar. */
enum class AvisoGrabacion { MICRO_NO_DISPONIBLE, MICRO_INTERRUMPIDO, FORMATO_NO_COMPATIBLE, SIN_MICRO_EXTERNO, PARADA_POR_SILENCIO, FIN_SIMULACION, ERROR_GUARDAR, DEMASIADO_CORTA }

/** Grabación recién guardada (para el diálogo «Grabación guardada» con nombre y acciones rápidas). */
data class GrabacionGuardada(val audioId: Long, val nombre: String)

data class EstadoGrabacion(
    val fase: FaseGrabacion = FaseGrabacion.INACTIVA,
    val transcurridoMs: Long = 0,
    /** Nivel de pico del último bloque en dBFS (−90…0). */
    val nivelDb: Float = -90f,
    val saturado: Boolean = false,
    /** Picos recientes (0…1), el último es el más nuevo: forma de onda en vivo. */
    val historial: List<Float> = emptyList(),
    val marcadores: Int = 0,
    val simulada: Boolean = false,
    /** Transcripción en vivo (null = desactivada). */
    val vivo: EstadoVivo? = null,
)

/** Texto en vivo que ve la pantalla Grabar. [error] = clave del motivo si se detuvo (la grabación sigue). */
data class EstadoVivo(
    val etiqueta: String,
    val preparando: Boolean = true,
    val confirmado: String = "",
    val provisional: String = "",
    val error: String? = null,
    val terminando: Boolean = false,
)

/**
 * Puente entre el servicio de grabación y la interfaz (mismo proceso): el servicio publica su estado aquí
 * y la pantalla Grabar, el mosaico de ajustes rápidos y la notificación lo leen.
 */
@Singleton
class ControlGrabacion @Inject constructor() {
    private val _estado = MutableStateFlow(EstadoGrabacion())
    val estado: StateFlow<EstadoGrabacion> = _estado.asStateFlow()

    private val _guardada = MutableStateFlow<GrabacionGuardada?>(null)
    val guardada: StateFlow<GrabacionGuardada?> = _guardada.asStateFlow()

    private val _aviso = MutableStateFlow<AvisoGrabacion?>(null)
    val aviso: StateFlow<AvisoGrabacion?> = _aviso.asStateFlow()

    val activa: Boolean get() = _estado.value.fase != FaseGrabacion.INACTIVA

    internal fun publicar(cambio: (EstadoGrabacion) -> EstadoGrabacion) = _estado.update(cambio)
    internal fun publicarVivo(cambio: (EstadoVivo) -> EstadoVivo) = _estado.update { e -> e.vivo?.let { e.copy(vivo = cambio(it)) } ?: e }
    internal fun reiniciar() { _estado.value = EstadoGrabacion() }
    internal fun avisar(a: AvisoGrabacion) { _aviso.value = a }
    internal fun marcarGuardada(g: GrabacionGuardada) { _guardada.value = g }

    fun avisoMostrado() { _aviso.value = null }
    fun guardadaMostrada() { _guardada.value = null }

    companion object {
        const val PUNTOS_HISTORIAL = 160
    }
}
