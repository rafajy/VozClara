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
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.vozclara.app.motores.asr.ContextoNube
import com.vozclara.app.motores.asr.MotivoSinNube
import com.vozclara.app.motores.asr.OpcionesAsr
import com.vozclara.app.motores.nube.AjustesNube
import com.vozclara.app.motores.nube.EstadoUso
import com.vozclara.app.motores.nube.GestorNube
import com.vozclara.app.motores.nube.Proveedor
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.combine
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
    data class NubeNoDisponible(val motivo: MotivoSinNube) : AvisoTranscribir
    /** Primera vez que se envía audio a proveedores que entrenan con los datos: hay que aceptarlo. */
    data class Privacidad(val proveedores: List<Proveedor>, val opciones: OpcionesAsr, val desdeMs: Long?, val hastaMs: Long?) : AvisoTranscribir
}

/** Proveedor conectado con su uso de hoy (para elegirlo y ver cuánto cupo le queda). */
data class ProveedorConUso(val proveedor: Proveedor, val uso: EstadoUso)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class TranscripcionViewModel @Inject constructor(
    private val global: EstadoGlobal,
    private val cola: ColaTrabajos,
    private val transcripciones: TranscripcionDao,
    private val audios: AudioDao,
    private val modelos: GestorModelos,
    private val nube: GestorNube,
    @ApplicationContext private val contexto: Context,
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

    val ajustesNube: StateFlow<AjustesNube> = global.ajustes.map { it?.nube ?: AjustesNube() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AjustesNube())

    private val configurados = nube.claves.guardadas.map { nube.configurados(it) }

    /** Proveedores conectados y permitidos, en orden de preferencia, con su uso de hoy. */
    val conectados: StateFlow<List<ProveedorConUso>> = combine(ajustesNube, configurados, nube.usos()) { a, conf, usos ->
        SelectorMotores.ordenar(nube.catalogo, a).filter { it.id in conf }.map { ProveedorConUso(it, usos[it.id] ?: EstadoUso()) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Por qué no se puede elegir «Nube» (null = sí se puede). Los cupos agotados no deshabilitan la opción. */
    val sinNube: StateFlow<MotivoSinNube?> = combine(ajustesNube, conectados) { a, c ->
        when {
            a.soloLocal -> MotivoSinNube.SOLO_LOCAL
            c.isEmpty() -> MotivoSinNube.SIN_CLAVES
            else -> null
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), MotivoSinNube.SIN_CLAVES)

    fun cambiarNube(cambio: (AjustesNube) -> AjustesNube) = global.cambiarNube(cambio)
    fun nombreProveedor(id: String): String = nube.proveedor(id)?.nombre ?: id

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
            // Lee /sys, comprueba archivos y descifra claves: fuera del hilo principal.
            val e = withContext(Dispatchers.IO) {
                val duracion = audios.obtener(id)?.duracionMs ?: 0L
                val contextoNube = ContextoNube(
                    catalogo = nube.catalogo, ajustes = a.nube, configurados = nube.configurados(nube.claves.guardadas.value),
                    usos = nube.contador.estados(), hayRed = hayRed(),
                    duracionMs = if (desdeMs != null && hastaMs != null) hastaMs - desdeMs else duracion,
                )
                SelectorMotores.elegir(modo.value, a.transcripcion, modelos.catalogo, modelos::instalado, Cpu.nucleosGrandes(), contextoNube)
            }
            when (e) {
                is Eleccion.Local -> { _aviso.value = null; cola.encolarTranscripcion(id, e.opciones, desdeMs, hastaMs) }
                is Eleccion.Nube -> {
                    val pendientes = e.opciones.nube.mapNotNull { nube.proveedor(it) }.filter { it.entrenaConDatos && it.id !in a.nube.avisosAceptados }
                    if (pendientes.isNotEmpty()) _aviso.value = AvisoTranscribir.Privacidad(pendientes, e.opciones, desdeMs, hastaMs)
                    else { _aviso.value = null; cola.encolarTranscripcion(id, e.opciones, desdeMs, hastaMs) }
                }
                is Eleccion.FaltaModelo -> _aviso.value = modelos.modelo(e.modeloId)?.let { AvisoTranscribir.FaltaModelo(it) }
                is Eleccion.NubeNoDisponible -> _aviso.value = AvisoTranscribir.NubeNoDisponible(e.motivo)
            }
        }
    }

    /** Acepta el aviso de privacidad (no se vuelve a mostrar para esos proveedores) y envía. */
    fun aceptarPrivacidad(av: AvisoTranscribir.Privacidad) {
        global.cambiarNube { it.copy(avisosAceptados = it.avisosAceptados + av.proveedores.map { p -> p.id }) }
        _aviso.value = null
        viewModelScope.launch {
            val id = audioId.first() ?: return@launch
            cola.encolarTranscripcion(id, av.opciones, av.desdeMs, av.hastaMs)
        }
    }

    private fun hayRed(): Boolean {
        val cm = contexto.getSystemService(ConnectivityManager::class.java) ?: return true
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    /** Nombre legible: el del catálogo local, o «Groq · whisper-large-v3-turbo» en la nube. */
    fun nombreModelo(t: Transcripcion): String =
        nube.proveedor(t.motor)?.let { "${it.nombre} · ${t.modelo}" } ?: modelos.modelo(t.modelo)?.nombre ?: t.modelo

    fun descargar(m: ModeloWhisper) = modelos.descargar(m.id)
    fun estadoModelo(id: String): EstadoModelo = estadosModelos.value[id] ?: EstadoModelo.NoDescargado
    fun cancelar(t: Trabajo) { viewModelScope.launch { cola.cancelar(t.id) } }
    fun cerrarAviso() { _aviso.value = null }
    suspend fun duracionActivo(): Long = audioId.first()?.let { audios.obtener(it)?.duracionMs } ?: 0L
}
