package com.vozclara.app.transcripcion

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.vozclara.app.comun.EstadoGlobal
import com.vozclara.app.datos.bd.AudioDao
import com.vozclara.app.datos.bd.Segmento
import com.vozclara.app.datos.bd.Trabajo
import com.vozclara.app.datos.bd.Transcripcion
import com.vozclara.app.datos.bd.TranscripcionDao
import com.vozclara.app.motores.asr.AjustesTranscripcion
import com.vozclara.app.motores.asr.Cpu
import com.vozclara.app.motores.asr.Eleccion
import com.vozclara.app.motores.asr.SelectorMotores
import com.vozclara.app.motores.modelos.EstadoModelo
import com.vozclara.app.motores.modelos.GestorModelos
import com.vozclara.app.motores.modelos.ModeloWhisper
import com.vozclara.app.trabajos.ColaTrabajos
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Aviso que se muestra en Transcribir antes de empezar. */
sealed interface AvisoTranscribir {
    data class FaltaModelo(val modelo: ModeloWhisper) : AvisoTranscribir
    data object NubeNoDisponible : AvisoTranscribir
}

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class TranscripcionViewModel @Inject constructor(
    private val global: EstadoGlobal,
    private val cola: ColaTrabajos,
    private val transcripciones: TranscripcionDao,
    private val audios: AudioDao,
    private val modelos: GestorModelos,
) : ViewModel() {
    val modo = global.modoUso
    val ajustes: StateFlow<AjustesTranscripcion> = global.ajustes.map { it?.transcripcion ?: AjustesTranscripcion() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AjustesTranscripcion())
    val estadosModelos = modelos.estados
    val catalogo: List<ModeloWhisper> get() = modelos.catalogo.whisper

    private val audioId = global.ajustes.map { it?.audioActivoId }.distinctUntilChanged()

    val trabajo: StateFlow<Trabajo?> = audioId.flatMapLatest { id -> if (id == null) flowOf(null) else cola.ultimo(id, Trabajo.TIPO_TRANSCRIBIR) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Segmentos que van saliendo del trabajo en curso (vista previa). */
    val vistaPrevia: StateFlow<List<Segmento>> = trabajo.map { it?.takeIf { t -> t.activo }?.resultadoId }.distinctUntilChanged()
        .flatMapLatest { id -> if (id == null) flowOf(emptyList()) else transcripciones.observarSegmentos(id) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val activa: StateFlow<Transcripcion?> = audioId.flatMapLatest { id -> if (id == null) flowOf(null) else transcripciones.observarActiva(id) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _aviso = MutableStateFlow<AvisoTranscribir?>(null)
    val aviso: StateFlow<AvisoTranscribir?> = _aviso.asStateFlow()

    fun cambiar(cambio: (AjustesTranscripcion) -> AjustesTranscripcion) {
        _aviso.value = null
        global.cambiarTranscripcion(cambio)
    }

    /** Empieza a transcribir el audio activo (o el fragmento [desdeMs, hastaMs)). */
    fun transcribir(desdeMs: Long? = null, hastaMs: Long? = null) {
        viewModelScope.launch {
            val id = audioId.first() ?: return@launch
            val a = global.ajustes.first() ?: return@launch
            // Lee /sys y comprueba archivos: fuera del hilo principal.
            val e = withContext(Dispatchers.IO) {
                SelectorMotores.elegir(modo.value, a.transcripcion, modelos.catalogo, modelos::instalado, Cpu.nucleosGrandes())
            }
            when (e) {
                is Eleccion.Local -> { _aviso.value = null; cola.encolarTranscripcion(id, e.opciones, desdeMs, hastaMs) }
                is Eleccion.FaltaModelo -> _aviso.value = modelos.modelo(e.modeloId)?.let { AvisoTranscribir.FaltaModelo(it) }
                Eleccion.NubeNoDisponible -> _aviso.value = AvisoTranscribir.NubeNoDisponible
            }
        }
    }

    /** Nombre legible del modelo (el del catálogo) a partir de su id. */
    fun nombreModelo(id: String): String = modelos.modelo(id)?.nombre ?: id

    fun descargar(m: ModeloWhisper) = modelos.descargar(m.id)
    fun estadoModelo(id: String): EstadoModelo = estadosModelos.value[id] ?: EstadoModelo.NoDescargado
    fun cancelar(t: Trabajo) { viewModelScope.launch { cola.cancelar(t.id) } }
    fun cerrarAviso() { _aviso.value = null }
    suspend fun duracionActivo(): Long = audioId.first()?.let { audios.obtener(it)?.duracionMs } ?: 0L
}
