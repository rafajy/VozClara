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
import com.vozclara.app.motores.asr.EstimacionTiempo
import com.vozclara.app.motores.modelos.EstadoModelo
import com.vozclara.app.motores.modelos.GestorModelos
import com.vozclara.app.motores.modelos.ModeloWhisper
import com.vozclara.app.R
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
import com.vozclara.app.motores.hablantes.OpcionesHablantes
import com.vozclara.app.motores.hablantes.PreajustesHablantes

/** Aviso que se muestra en Transcribir antes de empezar. */
sealed interface AvisoTranscribir {
    /** [hablantes]: es la huella de voz (para reconocer hablantes), no un modelo de transcripción. */
    data class FaltaModelo(val modelo: ModeloWhisper, val hablantes: Boolean = false) : AvisoTranscribir
    data class NubeNoDisponible(val motivo: MotivoSinNube) : AvisoTranscribir
    /** Primera vez que se envía audio a proveedores que entrenan con los datos: hay que aceptarlo. */
    data class Privacidad(
        val proveedores: List<Proveedor>, val opciones: OpcionesAsr, val desdeMs: Long?, val hastaMs: Long?,
        val hablantes: OpcionesHablantes? = null,
    ) : AvisoTranscribir
    /** Audio largo en el móvil: tardará unos [segundos]; [hayNube]: hay servicios de nube conectados (mucho más rápidos). */
    data class Largo(
        val segundos: Long, val hayNube: Boolean, val opciones: OpcionesAsr, val desdeMs: Long?, val hastaMs: Long?,
        val hablantes: OpcionesHablantes? = null,
        /** Audio de la estimación (puede cambiar el audio activo con el diálogo abierto). */
        val audioId: Long = -1,
    ) : AvisoTranscribir
}

/** Estimación (s) a partir de la cual se avisa antes de transcribir en el móvil. */
private const val AVISO_LARGO_S = 30 * 60L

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

    val trabajo: StateFlow<Trabajo?> = audioId.flatMapLatest { id -> if (id == null) flowOf(null) else cola.ultimoAsr(id) }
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

    /** Huella de voz para hablantes (catálogo) y si está descargada. */
    val huella: ModeloWhisper? get() = modelos.huella

    private fun opcionesHablantes(a: AjustesTranscripcion): OpcionesHablantes =
        PreajustesHablantes.resolver(modo.value, a.hablantes, Cpu.nucleosGrandes())

    /** Falta la huella de voz: aviso para descargarla (null si está descargada o no hay en el catálogo). */
    private fun faltaHuella(): AvisoTranscribir? {
        val h = modelos.huella ?: return null
        return if (modelos.instalado(h.id)) null else AvisoTranscribir.FaltaModelo(h, hablantes = true)
    }

    /** «Añadir hablantes»: reconoce los hablantes de la transcripción activa sin volver a transcribir. */
    fun reconocerHablantes() {
        viewModelScope.launch {
            val id = audioId.first() ?: return@launch
            val base = activa.value ?: return@launch
            val a = global.ajustes.first() ?: return@launch
            val falta = withContext(Dispatchers.IO) { faltaHuella() }
            if (falta != null) { _aviso.value = falta; return@launch }
            _aviso.value = null
            cola.encolarTranscripcion(id, OpcionesAsr(modelo = ""), null, null, opcionesHablantes(a.transcripcion), baseId = base.id)
        }
    }

    /** Empieza a transcribir el audio activo (o el fragmento [desdeMs, hastaMs)); con [conHablantes], también quién habla. */
    /** Última petición de esta pantalla (audio, fragmento, hablantes), para que «Reintentar» repita lo mismo. */
    private var ultima: Triple<Long, Pair<Long?, Long?>, Boolean>? = null

    /** «Reintentar» tras un error: repite la última petición del mismo audio; si no se conoce (otra sesión, «Hacerlo todo»), una completa. */
    fun reintentar(t: Trabajo) {
        if (t.tipo == Trabajo.TIPO_HABLANTES) { reconocerHablantes(); return }
        val u = ultima?.takeIf { it.first == t.audioId }
        if (u != null) transcribir(u.second.first, u.second.second, u.third) else transcribir()
    }

    fun transcribir(desdeMs: Long? = null, hastaMs: Long? = null, conHablantes: Boolean = false) {
        viewModelScope.launch {
            val id = audioId.first() ?: return@launch
            ultima = Triple(id, desdeMs to hastaMs, conHablantes)
            val a = global.ajustes.first() ?: return@launch
            // Lee /sys, comprueba archivos y descifra claves: fuera del hilo principal.
            var duracionPedida = 0L
            var hayNube = false
            val e = withContext(Dispatchers.IO) {
                val duracion = audios.obtener(id)?.duracionMs ?: 0L
                duracionPedida = if (desdeMs != null && hastaMs != null) hastaMs - desdeMs else duracion
                val conf = nube.configurados(nube.claves.guardadas.value)
                hayNube = conf.isNotEmpty()
                val contextoNube = ContextoNube(
                    catalogo = nube.catalogo, ajustes = a.nube, configurados = conf,
                    usos = nube.contador.estados(), hayRed = hayRed(),
                    duracionMs = duracionPedida,
                )
                SelectorMotores.elegir(modo.value, a.transcripcion, modelos.catalogo, modelos::instalado, Cpu.nucleosGrandes(), contextoNube, conHablantes)
            }
            val hablantes = if (conHablantes) opcionesHablantes(a.transcripcion) else null
            // Con hablantes hace falta la huella de voz, salvo si el primer servicio de nube los reconoce él mismo.
            if (conHablantes && (e is Eleccion.Local || (e is Eleccion.Nube && nube.proveedor(e.opciones.nube.first())?.hablantes != true))) {
                val falta = withContext(Dispatchers.IO) { faltaHuella() }
                if (falta != null) { _aviso.value = falta; return@launch }
            }
            when (e) {
                is Eleccion.Local -> {
                    // Un audio de horas en el móvil puede tardar mucho: se avisa antes con la estimación (bloque 2).
                    // Con fusión se transcribe una vez por modelo: el tiempo se suma.
                    val estimado = if (duracionPedida >= EstimacionTiempo.AVISO_DESDE_MS)
                        (listOf(e.opciones.modelo) + e.opciones.fusion).sumOf { EstimacionTiempo.segundos(duracionPedida, modelos.modelo(it), a.mediciones) ?: 0L }
                            .takeIf { it > 0 } else null
                    if (estimado != null && estimado >= AVISO_LARGO_S) {
                        _aviso.value = AvisoTranscribir.Largo(estimado, hayNube, e.opciones, desdeMs, hastaMs, hablantes, id)
                    } else { _aviso.value = null; cola.encolarTranscripcion(id, e.opciones, desdeMs, hastaMs, hablantes) }
                }
                is Eleccion.Nube -> {
                    val cadena = e.opciones.nube.mapNotNull { nube.proveedor(it) }
                    // «Avisar antes de enviar a la nube» (Privacidad): se confirma siempre con el primero de la cadena.
                    val pendientes = cadena.filter { it.entrenaConDatos && it.id !in a.nube.avisosAceptados }
                        .ifEmpty { if (a.privacidad.avisarNube) cadena.take(1) else emptyList() }
                    if (pendientes.isNotEmpty()) _aviso.value = AvisoTranscribir.Privacidad(pendientes, e.opciones, desdeMs, hastaMs, hablantes)
                    else { _aviso.value = null; cola.encolarTranscripcion(id, e.opciones, desdeMs, hastaMs, hablantes) }
                }
                is Eleccion.FaltaModelo -> _aviso.value = modelos.modelo(e.modeloId)?.let { AvisoTranscribir.FaltaModelo(it) }
                is Eleccion.NubeNoDisponible -> _aviso.value = AvisoTranscribir.NubeNoDisponible(e.motivo)
            }
        }
    }

    /** Acepta el aviso de privacidad (no se vuelve a mostrar para esos proveedores) y envía. */
    fun aceptarPrivacidad(av: AvisoTranscribir.Privacidad) {
        global.cambiarNube { it.copy(avisosAceptados = it.avisosAceptados + av.proveedores.filter { p -> p.entrenaConDatos }.map { p -> p.id }) }
        _aviso.value = null
        viewModelScope.launch {
            val id = audioId.first() ?: return@launch
            cola.encolarTranscripcion(id, av.opciones, av.desdeMs, av.hastaMs, av.hablantes)
        }
    }

    /** Red apta para la nube (respeta «Usar la nube solo con Wi‑Fi» de Ajustes › Rendimiento). */
    private fun hayRed(): Boolean = com.vozclara.app.comun.Red.nubeDisponible(contexto, global.ajustes.value?.rendimiento?.nubeSoloWifi == true)

    /** Nombre legible: el del catálogo local, o «Groq · whisper-large-v3-turbo» en la nube. */
    /** Duración del audio activo (para el ×tiempo real del resumen técnico). */
    val duracionAudio: StateFlow<Long> = audioId.flatMapLatest { id -> if (id == null) flowOf(null) else audios.observar(id) }
        .map { it?.duracionMs ?: 0L }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0L)

    /** Ajustes › Información de procesamiento › «Mostrar resumen técnico». */
    val resumenTecnico: StateFlow<Boolean> = global.ajustes.map { it?.proceso?.resumenTecnico != false }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)

    fun nombreModelo(t: Transcripcion): String {
        val nombre = nube.proveedor(t.motor)?.let { "${it.nombre} · ${t.modelo}" } ?: modelos.modelo(t.modelo)?.nombre ?: t.modelo
        // Corrección 16: la transcripción fusionada lleva en sus opciones los otros modelos.
        val fusion = runCatching { ColaTrabajos.leerOpciones(t.opcionesJson).fusion }.getOrDefault(emptyList())
        if (fusion.isEmpty() || nube.proveedor(t.motor) != null) return nombre
        return contexto.getString(R.string.fusion_nombre, (listOf(nombre) + fusion.map { modelos.modelo(it)?.nombre ?: it }).joinToString(" + "))
    }

    /** Corrección 16: modelo base de la transcripción en Avanzado (el exacto, o el de la calidad). */
    fun modeloBase(a: AjustesTranscripcion): String? =
        a.modelo ?: com.vozclara.app.motores.modelos.CatalogoModelos.paraCalidad(modelos.catalogo, a.calidad)?.id

    fun descargar(m: ModeloWhisper) = modelos.descargar(m.id)
    fun estadoModelo(id: String): EstadoModelo = estadosModelos.value[id] ?: EstadoModelo.NoDescargado
    fun cancelar(t: Trabajo) { viewModelScope.launch { cola.cancelar(t.id) } }
    fun cerrarAviso() { _aviso.value = null }

    /** Acepta transcribir en el móvil un audio largo pese a lo que tardará. */
    fun aceptarLargo(av: AvisoTranscribir.Largo) {
        _aviso.value = null
        viewModelScope.launch {
            val id = av.audioId.takeIf { it > 0 } ?: audioId.first() ?: return@launch
            cola.encolarTranscripcion(id, av.opciones, av.desdeMs, av.hastaMs, av.hablantes)
        }
    }
    suspend fun duracionActivo(): Long = audioId.first()?.let { audios.obtener(it)?.duracionMs } ?: 0L
}
