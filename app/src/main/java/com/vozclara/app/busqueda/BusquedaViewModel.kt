package com.vozclara.app.busqueda

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.vozclara.app.comun.EstadoGlobal
import com.vozclara.app.reproductor.ControlReproductor
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

/** Estado de la búsqueda global. */
sealed interface EstadoBusqueda {
    data object Inicial : EstadoBusqueda
    data object Buscando : EstadoBusqueda
    data class Resultados(val grupos: List<GrupoBusqueda>, val total: Int) : EstadoBusqueda
    data object SinResultados : EstadoBusqueda
    data object Error : EstadoBusqueda
}

/** Destino al tocar un resultado. */
enum class DestinoBusqueda { TEXTO, RESUMIR }

@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
@HiltViewModel
class BusquedaViewModel @Inject constructor(
    private val buscador: BuscadorGlobal,
    private val global: EstadoGlobal,
    private val control: ControlReproductor,
) : ViewModel() {
    private val _texto = MutableStateFlow("")
    val texto: StateFlow<String> = _texto.asStateFlow()

    val estado: StateFlow<EstadoBusqueda> = _texto
        .map { it.trim() }
        .distinctUntilChanged()
        .debounce(250)
        .flatMapLatest { t ->
            flow {
                if (LogicaBusqueda.consulta(t) == null) { emit(EstadoBusqueda.Inicial); return@flow }
                emit(EstadoBusqueda.Buscando)
                val g = try { buscador.buscar(t) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                    android.util.Log.w("VozClaraBusqueda", "Fallo al buscar", e); null
                }
                emit(when {
                    g == null -> EstadoBusqueda.Error
                    g.isEmpty() -> EstadoBusqueda.SinResultados
                    else -> EstadoBusqueda.Resultados(g, g.sumOf { it.coincidencias.size })
                })
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), EstadoBusqueda.Inicial)

    fun escribir(t: String) { _texto.value = t }

    /**
     * Abre el resultado: el audio pasa a ser el activo y, si la coincidencia tiene instante, empieza a sonar desde ahí
     * (Texto resalta y sigue esa frase). Los resúmenes abren Resumir.
     */
    fun abrir(g: GrupoBusqueda, c: Coincidencia): DestinoBusqueda {
        global.cambiarAudioActivo(g.audio.id)
        c.instanteMs?.let { ms ->
            val e = control.estado.value
            if (e?.audioId == g.audio.id) control.irA(ms) else control.reproducir(g.audio, desdeMs = ms)
        }
        return if (c.tipo == TipoCoincidencia.RESUMEN) DestinoBusqueda.RESUMIR else DestinoBusqueda.TEXTO
    }
}
