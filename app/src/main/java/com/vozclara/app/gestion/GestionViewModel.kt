package com.vozclara.app.gestion

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.vozclara.app.comun.EstadoGlobal
import com.vozclara.app.datos.EspacioOcupado
import com.vozclara.app.datos.RepositorioAudios
import com.vozclara.app.datos.bd.Audio
import com.vozclara.app.datos.bd.AudioConEstado
import com.vozclara.app.datos.bd.Etiqueta
import com.vozclara.app.datos.bd.GestionDao
import com.vozclara.app.reproductor.ControlReproductor
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Estado de la pantalla de Gestión (flujo unidireccional). */
data class EstadoGestion(
    /** Audios ya filtrados y ordenados. */
    val visibles: List<AudioConEstado> = emptyList(),
    /** Número total de audios (sin filtros), fuera de la papelera. */
    val total: Int = 0,
    val filtros: Filtros = Filtros(),
    val orden: Orden = Orden(),
    val etiquetas: List<Etiqueta> = emptyList(),
    val etiquetasPorAudio: Map<Long, Set<Long>> = emptyMap(),
    val seleccion: Set<Long> = emptySet(),
    val activo: Long? = null,
    val enPapelera: Int = 0,
    /** Todos los audios (sin filtrar) por id: la selección puede incluir audios que un filtro oculta. */
    val porId: Map<Long, AudioConEstado> = emptyMap(),
) {
    val seleccionando: Boolean get() = seleccion.isNotEmpty()
    fun nombresEtiquetas(audioId: Long): List<String> {
        val suyas = etiquetasPorAudio[audioId].orEmpty()
        return etiquetas.filter { it.id in suyas }.map { it.nombre }
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class GestionViewModel @Inject constructor(
    gestion: GestionDao,
    private val repositorio: RepositorioAudios,
    private val global: EstadoGlobal,
    val reproductor: ControlReproductor,
    private val flujo: com.vozclara.app.trabajos.FlujoAutomatico,
) : ViewModel() {
    val confirmarBorrar: StateFlow<Boolean> = global.ajustes.map { it?.generales?.confirmarBorrar == true }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /** «Hacerlo todo» ([pasos] = null, los de Ajustes generales) o una acción por lotes sobre cada audio. */
    fun lanzarFlujo(ids: Set<Long>, pasos: List<com.vozclara.app.trabajos.PasoFlujo>?) {
        viewModelScope.launch {
            for (id in ids) runCatching { if (pasos == null) flujo.hacerloTodo(id) else flujo.iniciar(id, pasos) }
        }
    }

    private val filtros = MutableStateFlow(Filtros())
    private val seleccion = MutableStateFlow<Set<Long>>(emptySet())

    private val audios = gestion.observarConEstado()
    private val papelera = gestion.observarPapelera()
    private val relaciones = gestion.observarRelaciones().map { r -> r.groupBy({ it.audioId }, { it.etiquetaId }).mapValues { it.value.toSet() } }
    private val orden = global.ajustes.map { Orden.leer(it?.ordenGestion.orEmpty()) }.distinctUntilChanged()

    /** null mientras se carga la primera vez (evita mostrar el estado vacío un instante). */
    val estado: StateFlow<EstadoGestion?> = combine(
        audios, combine(filtros, orden, ::Pair), gestion.observarEtiquetas(), relaciones,
        combine(seleccion, global.ajustes.map { it?.audioActivoId }, papelera) { s, a, p -> Triple(s, a, p.size) },
    ) { lista, (f, o), etiquetas, porAudio, (sel, activo, nPapelera) ->
        val nombres = etiquetas.associate { it.id to it.nombre }
        val ids = lista.map { it.audio.id }.toSet()
        EstadoGestion(
            visibles = LogicaGestion.aplicar(lista, porAudio, nombres, f, o),
            total = lista.size,
            filtros = f.copy(etiquetas = f.etiquetas.filterTo(mutableSetOf()) { it in nombres }),
            orden = o,
            etiquetas = etiquetas,
            etiquetasPorAudio = porAudio,
            seleccion = sel.filterTo(mutableSetOf()) { it in ids },
            activo = activo,
            enPapelera = nPapelera,
            porId = lista.associateBy { it.audio.id },
        )
    }.flowOn(Dispatchers.Default) // filtrar y normalizar fuera del hilo principal
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Espacio ocupado (se recalcula cuando cambian los audios o la papelera). */
    val espacio: StateFlow<EspacioOcupado?> = combine(audios, papelera) { a, p -> a.size to p.map { it.id } }
        .mapLatest { (_, enPapelera) -> repositorio.espacio(enPapelera) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    // ── Filtros, búsqueda y orden ──
    fun buscar(texto: String) = filtros.update { it.copy(texto = texto) }
    fun alternarFiltro(chip: FiltroEstado) = filtros.update { LogicaGestion.alternar(it, chip) }
    fun alternarFavoritos() = filtros.update { it.copy(soloFavoritos = !it.soloFavoritos) }
    fun alternarEtiqueta(id: Long) = filtros.update { LogicaGestion.alternarEtiqueta(it, id) }
    fun todos() = filtros.update { LogicaGestion.limpiarChips(it) }
    fun quitarFiltros() = filtros.update { Filtros() }
    fun ordenar(o: Orden) = global.cambiarOrdenGestion(o.guardar())

    // ── Selección múltiple ──
    /** Último audio marcado o desmarcado: el inicio del tramo de Mayús+clic (PC). */
    private var ancla: Long? = null
    fun alternarSeleccion(id: Long) { ancla = id; seleccion.update { if (id in it) it - id else it + id } }

    /** Mayús+clic (PC): marca del último audio marcado hasta [id], en el orden de la lista. */
    fun seleccionarTramo(id: Long, orden: List<Long>) {
        val desde = ancla?.let(orden::indexOf)?.takeIf { it >= 0 }
        val hasta = orden.indexOf(id)
        if (desde == null || hasta < 0) { alternarSeleccion(id); return }
        seleccion.update { it + orden.subList(minOf(desde, hasta), maxOf(desde, hasta) + 1) }
        ancla = id
    }
    fun seleccionar(ids: Collection<Long>) = seleccion.update { it + ids }
    fun salirSeleccion() { seleccion.value = emptySet() }

    fun activar(id: Long) = global.cambiarAudioActivo(id)

    // ── Acciones ──
    /** Mueve a la papelera: si alguno suena se para y si es el activo deja de serlo. */
    fun aPapelera(ids: Set<Long>) {
        if (ids.isEmpty()) return
        if (reproductor.estado.value?.audioId in ids) reproductor.parar()
        if (global.ajustes.value?.audioActivoId in ids) global.cambiarAudioActivo(null)
        seleccion.update { it - ids }
        viewModelScope.launch { repositorio.aPapelera(ids) }
    }

    fun restaurar(ids: Set<Long>) = viewModelScope.launch { repositorio.restaurar(ids) }

    fun cambiarFavorito(ids: Set<Long>, valor: Boolean) = viewModelScope.launch { repositorio.cambiarFavorito(ids, valor) }

    fun renombrar(id: Long, nombre: String) = viewModelScope.launch { repositorio.renombrar(id, nombre) }

    fun duplicar(id: Long, nombreCopia: String, alTerminar: (Boolean) -> Unit) = viewModelScope.launch {
        alTerminar(runCatching { repositorio.duplicar(id, nombreCopia) }.getOrNull() != null)
    }

    fun crearEtiqueta(nombre: String, ids: Set<Long>) = viewModelScope.launch { repositorio.crearYAsignar(nombre, ids) }
    fun ponerEtiqueta(etiqueta: Long, ids: Set<Long>, poner: Boolean) = viewModelScope.launch {
        if (poner) repositorio.asignar(etiqueta, ids) else repositorio.quitar(etiqueta, ids)
    }
    fun borrarEtiqueta(id: Long) = viewModelScope.launch {
        filtros.update { it.copy(etiquetas = it.etiquetas - id) }
        repositorio.borrarEtiqueta(id)
    }

    fun exportar(ids: Set<Long>, carpeta: Uri, alTerminar: (Int) -> Unit) = viewModelScope.launch {
        alTerminar(repositorio.exportar(ids, carpeta))
    }

    fun audiosDe(ids: Set<Long>): List<Audio> = ids.mapNotNull { estado.value?.porId?.get(it)?.audio }
    fun uriCompartir(a: Audio): Uri = repositorio.uriCompartir(a)
    fun mime(a: Audio): String = repositorio.mime(a)
}
