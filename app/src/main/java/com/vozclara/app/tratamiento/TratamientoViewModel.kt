package com.vozclara.app.tratamiento

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.vozclara.app.comun.EstadoGlobal
import com.vozclara.app.comun.ModoUso
import com.vozclara.app.datos.archivos.ArchivosAudio
import com.vozclara.app.datos.bd.Audio
import com.vozclara.app.datos.bd.AudioDao
import com.vozclara.app.datos.bd.OperacionTratamiento
import com.vozclara.app.datos.bd.Trabajo
import com.vozclara.app.datos.bd.TratamientoDao
import com.vozclara.app.datos.bd.VersionTratada
import com.vozclara.app.motores.audio.GeneradorOnda
import com.vozclara.app.motores.audio.Onda
import com.vozclara.app.reproductor.ControlReproductor
import com.vozclara.app.reproductor.EstadoReproductor
import com.vozclara.app.reproductor.VersionAudio
import com.vozclara.app.trabajos.ColaTrabajos
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.isActive

enum class Ambito { SELECCION, TODO }

/** Datos de la pantalla Tratar para el audio activo. */
data class DatosTratar(
    val audio: Audio,
    val operaciones: List<OperacionTratamiento>,
    val version: VersionTratada?,
) {
    /** Operaciones activas que ya están en la versión tratada vigente (el prefijo de la cadena con su firma). */
    val renderizadas: List<OperacionTratamiento> by lazy {
        val activas = operaciones.filter { it.activa }.sortedBy { it.orden }
        val v = version ?: return@lazy emptyList()
        val n = (1..activas.size).firstOrNull { MotorTratamiento.firma(activas.subList(0, it)) == v.firmaCadena } ?: 0
        activas.subList(0, n)
    }

    /** Mapa de tiempos de la versión que se ve (solo con las operaciones que ya contiene). */
    val mapa: MapaCadena get() = MapaCadena(renderizadas.map { MapaTiempos.deJson(it.quitadosJson) })

    /** Hay una operación que cambia la duración aún sin renderizar: un tramo nuevo no se podría situar bien. */
    val duracionPendiente: Boolean get() = operaciones.filter { it.activa }.minus(renderizadas.toSet()).any { it.cambiaDuracion }
}

/** Operación preparada en la cadena de Avanzado (aún sin aplicar). */
data class OperacionPendiente(val clave: Long, val herramienta: Herramienta, val valores: FloatArray, val detalle: String) {
    override fun equals(other: Any?) = other is OperacionPendiente && other.clave == clave
    override fun hashCode() = clave.hashCode()
}

sealed interface EstadoAnalisis {
    data object Nada : EstadoAnalisis
    data class Analizando(val progreso: Float) : EstadoAnalisis
    data class Hecho(val analisis: AnalisisAudio) : EstadoAnalisis
    data object Error : EstadoAnalisis
}

/** Pre-escucha en curso: operaciones que se prueban, ámbito y ventana (línea de tiempo de la versión a la que se aplicarían). */
data class EstadoPreEscucha(
    val pasos: List<OperacionPendiente>,
    val grupo: String?,
    val ambito: Pair<Long, Long>,
    val ventana: Pair<Long, Long>,
    val calculando: Boolean = true,
    val despues: Boolean = true,
    /** Índices de [pasos] puenteados (Avanzado). */
    val bypass: Set<Int> = emptySet(),
    val espectroAntes: Espectrograma? = null,
    val espectroDespues: Espectrograma? = null,
)

enum class AvisoTratar { NECESITA_SELECCION, ANALISIS_FALLO, CAMBIA_DURACION, PENDIENTE_DURACION, SIN_CAMBIOS, PERFIL_GUARDADO, PERFIL_EXPORTADO, PERFIL_IMPORTAR_ERROR, PREESCUCHA_ERROR, PREESCUCHA_DURACION }

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class TratamientoViewModel @Inject constructor(
    private val global: EstadoGlobal,
    private val audios: AudioDao,
    private val dao: TratamientoDao,
    private val archivos: ArchivosAudio,
    private val motor: MotorTratamiento,
    private val cola: ColaTrabajos,
    private val control: ControlReproductor,
    private val perfiles: AlmacenPerfiles,
    private val motorPre: PreEscucha,
) : ViewModel() {
    val modo: StateFlow<ModoUso> = global.modoUso

    /** «Aislar voz» activado en Laboratorio. */
    val aislarVoz: StateFlow<Boolean> = global.ajustes.map { it?.labAislarVoz == true }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    private val _propios = MutableStateFlow<List<Perfil>>(emptyList())
    val perfilesPropios: StateFlow<List<Perfil>> = _propios.asStateFlow()

    private val audioId = global.ajustes.map { it?.audioActivoId }.distinctUntilChanged()

    val datos: StateFlow<DatosTratar?> = audioId.flatMapLatest { id ->
        if (id == null) flowOf(null)
        else combine(audios.observar(id), dao.observarOperaciones(id), dao.observarVersion(id)) { a, ops, v ->
            a?.let { DatosTratar(it, ops, v?.takeIf { x -> archivos.absoluta(x.ruta).exists() }) }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _vista = MutableStateFlow(VersionAudio.TRATADO)
    /** Versión que muestra la onda (si no hay tratada, siempre la original). */
    val vista: StateFlow<VersionAudio> = combine(_vista, datos) { v, d -> if (d?.version == null) VersionAudio.ORIGINAL else v }
        .stateIn(viewModelScope, SharingStarted.Eagerly, VersionAudio.ORIGINAL)

    /** Onda de la versión a la vista (se lee del disco en segundo plano). */
    val onda: StateFlow<Onda?> = combine(datos, vista) { d, v -> Triple(d?.audio?.id, v, d?.version?.firmaCadena) }
        .distinctUntilChanged()
        .mapLatest { (id, v, firma) ->
            if (id == null) null
            else withContext(Dispatchers.IO) {
                val f = if (v == VersionAudio.TRATADO && firma != null) motor.ondaVersion(id, firma) else archivos.onda(id)
                GeneradorOnda.leer(f)
            }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val trabajo: StateFlow<Trabajo?> = audioId.flatMapLatest { id -> if (id == null) flowOf(null) else cola.ultimo(id, Trabajo.TIPO_TRATAR) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Estado del reproductor si tiene cargada la versión a la vista de este audio. */
    val reproductor: StateFlow<EstadoReproductor?> = combine(control.estado, datos, vista) { e, d, v ->
        e?.takeIf { d != null && it.audioId == d.audio.id && it.version == v && it.ruta == rutaDe(d, v) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Selección mientras se arrastra (línea de tiempo de la vista); null = la guardada. */
    private val _seleccionArrastre = MutableStateFlow<Pair<Long, Long>?>(null)
    private val _cabezalLocal = MutableStateFlow<Long?>(null)

    /** Selección en la línea de tiempo de la vista. */
    val seleccion: StateFlow<Pair<Long, Long>?> = combine(datos, vista, _seleccionArrastre) { d, v, arr ->
        arr ?: d?.let { selVista(it, v) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Cabezal en la línea de tiempo de la vista. */
    val cabezal: StateFlow<Long> = combine(datos, vista, reproductor, _cabezalLocal) { d, v, r, local ->
        r?.posicionMs ?: local ?: d?.let { aVista(it, v, it.audio.cabezalMs) } ?: 0L
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0L)

    private val _ambito = MutableStateFlow<Ambito?>(null)
    val ambito: StateFlow<Ambito> = combine(_ambito, seleccion) { a, s -> if (s == null) Ambito.TODO else a ?: Ambito.SELECCION }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), Ambito.TODO)

    private val _fundido = MutableStateFlow(20)
    val fundidoMs: StateFlow<Int> = _fundido.asStateFlow()
    private val _iman = MutableStateFlow(false)
    val iman: StateFlow<Boolean> = _iman.asStateFlow()
    private val _bucle = MutableStateFlow(false)
    val bucle: StateFlow<Boolean> = _bucle.asStateFlow()

    private val _analisis = MutableStateFlow<EstadoAnalisis>(EstadoAnalisis.Nada)
    val analisis: StateFlow<EstadoAnalisis> = _analisis.asStateFlow()
    private var trabajoAnalisis: Job? = null

    private val _cadena = MutableStateFlow<List<OperacionPendiente>>(emptyList())
    val cadena: StateFlow<List<OperacionPendiente>> = _cadena.asStateFlow()

    private val _avisos = MutableSharedFlow<AvisoTratar>(extraBufferCapacity = 4)
    /** Perfiles importados (número), para el aviso. */
    private val _importados = MutableSharedFlow<Int>(extraBufferCapacity = 2)
    val importados: SharedFlow<Int> = _importados.asSharedFlow()

    /** Tramo de la operación tocada en el registro (línea de tiempo de la vista). */
    private val _resaltada = MutableStateFlow<Long?>(null)
    val resaltada: StateFlow<Long?> = _resaltada.asStateFlow()
    private val _pre = MutableStateFlow<EstadoPreEscucha?>(null)
    val pre: StateFlow<EstadoPreEscucha?> = _pre.asStateFlow()
    val preSonando: StateFlow<Boolean> = motorPre.sonando
    val prePosicion: StateFlow<Long> = motorPre.posicionMs
    private var trabajoPre: Job? = null

    val resaltado: StateFlow<Pair<Long, Long>?> = combine(_resaltada, datos, vista) { id, d, v ->
        val op = d?.operaciones?.firstOrNull { it.id == id } ?: return@combine null
        Registro.tramoEnVista(op, d.renderizadas, v == VersionAudio.TRATADO && d.version != null)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val avisos: SharedFlow<AvisoTratar> = _avisos.asSharedFlow()

    /** Fin de la reproducción de la selección (línea de tiempo de la vista). */
    private var finSeleccion: Long? = null
    private var inicioSeleccion: Long = 0

    init {
        control.sondeoRapido(true)
        // Reproducir la selección: parar (o repetir en bucle) al llegar a su final.
        viewModelScope.launch {
            reproductor.collect { r ->
                val fin = finSeleccion ?: return@collect
                if (r == null) { finSeleccion = null; return@collect }
                if (r.reproduciendo && r.posicionMs >= fin) {
                    if (_bucle.value) control.irA(inicioSeleccion) else { control.alternar(); finSeleccion = null; control.irA(inicioSeleccion) }
                }
            }
        }
        // Al cambiar de audio se olvidan el análisis, la cadena pendiente y la pre-escucha.
        viewModelScope.launch {
            audioId.collect {
                _analisis.value = EstadoAnalisis.Nada; _cadena.value = emptyList(); _cabezalLocal.value = null; _seleccionArrastre.value = null
                _resaltada.value = null; cerrarPreEscucha()
            }
        }
        viewModelScope.launch { perfiles.propios().collect { _propios.value = it.orEmpty() } }
    }

    override fun onCleared() { control.sondeoRapido(false); motorPre.cerrar() }

    private fun rutaDe(d: DatosTratar, v: VersionAudio): String {
        val f = if (v == VersionAudio.TRATADO && d.version != null) archivos.absoluta(d.version.ruta) else archivos.absoluta(d.audio.rutaOriginal)
        return android.net.Uri.fromFile(f).toString()
    }

    private fun aVista(d: DatosTratar, v: VersionAudio, msOriginal: Long): Long =
        if (v == VersionAudio.TRATADO && d.version != null) d.mapa.aTratado(msOriginal) else msOriginal

    private fun aOriginal(d: DatosTratar, v: VersionAudio, msVista: Long): Long =
        if (v == VersionAudio.TRATADO && d.version != null) d.mapa.aOriginal(msVista) else msVista

    private fun selVista(d: DatosTratar, v: VersionAudio): Pair<Long, Long>? {
        val a = d.audio.seleccionInicioMs ?: return null
        val b = d.audio.seleccionFinMs ?: return null
        val va = aVista(d, v, a); val vb = aVista(d, v, b)
        return if (vb - va >= 10) va to vb else null
    }

    fun duracionVista(d: DatosTratar, v: VersionAudio): Long = if (v == VersionAudio.TRATADO && d.version != null) d.version.duracionMs else d.audio.duracionMs

    // ── Vista y reproducción ──

    fun cambiarVista(v: VersionAudio) {
        val d = datos.value ?: return
        val anterior = vista.value
        if (v == anterior) return
        if (_pre.value != null) cerrarPreEscucha()
        val r = reproductor.value
        val pos = aOriginal(d, anterior, cabezal.value)
        _vista.value = v
        _cabezalLocal.value = aVista(d, v, pos)
        finSeleccion = null
        if (r?.reproduciendo == true) reproducirDesde(aVista(d, v, pos))
    }

    private fun reproducirDesde(ms: Long) {
        val d = datos.value ?: return
        val v = vista.value
        val archivo = if (v == VersionAudio.TRATADO && d.version != null) archivos.absoluta(d.version.ruta) else null
        control.reproducir(d.audio, v, ms.coerceAtLeast(0), archivo)
    }

    fun reproducirPausar() {
        if (_pre.value != null) { preReproducirPausar(); return }
        finSeleccion = null
        val r = reproductor.value
        if (r != null) control.alternar() else reproducirDesde(cabezal.value)
    }

    fun irAlInicio() {
        val inicio = seleccion.value?.first ?: 0L
        moverCabezal(inicio, true)
    }

    fun reproducirSeleccion() {
        val s = seleccion.value ?: return
        if (_pre.value != null) cerrarPreEscucha()
        inicioSeleccion = s.first
        reproducirDesde(s.first)
        finSeleccion = s.second
    }

    fun cambiarBucle(activo: Boolean) { _bucle.value = activo }

    private var ultimaBusqueda = 0L

    fun moverCabezal(ms: Long, terminado: Boolean) {
        _pre.value?.let { p ->
            // En pre-escucha, tocar dentro de la ventana la recorre; fuera, no hace nada.
            if (ms in p.ventana.first..p.ventana.second) motorPre.irA(ms - p.ventana.first)
            return
        }
        val d = datos.value ?: return
        _cabezalLocal.value = ms
        val r = reproductor.value
        if (r != null) {
            // Mientras se arrastra, como mucho una búsqueda cada 80 ms (el reproductor no da abasto con más).
            val ahora = System.currentTimeMillis()
            if (terminado || ahora - ultimaBusqueda > 80) { control.irA(ms); ultimaBusqueda = ahora }
        }
        if (terminado) {
            val v = vista.value
            viewModelScope.launch {
                audios.guardarCabezal(d.audio.id, aOriginal(d, v, ms))
                if (r != null) { kotlinx.coroutines.delay(400); _cabezalLocal.value = null }
            }
        }
    }

    // ── Selección ──

    fun cambiarSeleccion(inicio: Long, fin: Long, terminado: Boolean) {
        val d = datos.value ?: return
        val dur = duracionVista(d, vista.value)
        val a = inicio.coerceIn(0, dur); val b = fin.coerceIn(0, dur)
        if (!terminado) { _seleccionArrastre.value = a to b; return }
        val v = vista.value
        viewModelScope.launch {
            if (b - a < 50) audios.guardarSeleccion(d.audio.id, null, null)
            else audios.guardarSeleccion(d.audio.id, aOriginal(d, v, a), aOriginal(d, v, b))
            _seleccionArrastre.value = null
            if (b - a >= 50) _ambito.value = Ambito.SELECCION
        }
    }

    fun seleccionarTodo() {
        val d = datos.value ?: return
        cambiarSeleccion(0, duracionVista(d, vista.value), true)
    }

    fun quitarSeleccion() {
        val d = datos.value ?: return
        viewModelScope.launch { audios.guardarSeleccion(d.audio.id, null, null) }
        _seleccionArrastre.value = null
    }

    fun cambiarAmbito(a: Ambito) { _ambito.value = a }
    fun cambiarFundido(ms: Int) { _fundido.value = ms.coerceIn(5, 200) }
    fun cambiarIman(activo: Boolean) { _iman.value = activo }

    // ── Análisis ──

    /** Archivo y tramo [inicio, fin) que miden las herramientas: la versión a la que se aplicará la operación. */
    private fun fuenteAmbito(d: DatosTratar): Triple<java.io.File, Long?, Long?> {
        val fuente = d.version?.let { archivos.absoluta(it.ruta) } ?: archivos.absoluta(d.audio.rutaOriginal)
        val sel = if (ambito.value == Ambito.SELECCION) selVista(d, if (d.version != null) VersionAudio.TRATADO else VersionAudio.ORIGINAL) else null
        return Triple(fuente, sel?.first, sel?.second)
    }

    fun analizar(despues: ((AnalisisAudio) -> Unit)? = null) {
        val d = datos.value ?: return
        val (fuente, a, b) = fuenteAmbito(d)
        trabajoAnalisis?.cancel()
        _analisis.value = EstadoAnalisis.Analizando(0f)
        trabajoAnalisis = viewModelScope.launch {
            val yo = coroutineContext[kotlinx.coroutines.Job]
            val r = withContext(Dispatchers.Default) {
                runCatching {
                    motor.analizar(fuente, a, b, { yo?.isActive != true }) { p -> if (yo?.isActive == true) _analisis.value = EstadoAnalisis.Analizando(p) }
                }.getOrNull()
            }
            if (!isActive) return@launch
            if (r == null) { _analisis.value = EstadoAnalisis.Error; _avisos.tryEmit(AvisoTratar.ANALISIS_FALLO); return@launch }
            _analisis.value = EstadoAnalisis.Hecho(r)
            despues?.invoke(r)
        }
    }

    /** «Mejorar automáticamente» (Simple): analiza el ámbito y aplica la cadena adecuada como un grupo. */
    fun mejorarAutomaticamente() {
        analizar { a ->
            val grupo = "auto-" + UUID.randomUUID().toString().take(8)
            aplicarVarias(AutoMejora.cadena(a).map { OperacionPendiente(0, it.herramienta, it.valores, "") }, grupo)
        }
    }

    // ── Aplicar, deshacer, restaurar ──

    fun aplicar(h: Herramienta, valores: FloatArray, detalle: String) = aplicarVarias(listOf(OperacionPendiente(0, h, valores, detalle)), null)

    fun anadirACadena(h: Herramienta, valores: FloatArray, detalle: String) {
        _cadena.value = _cadena.value + OperacionPendiente(System.nanoTime(), h, valores.copyOf(), detalle)
    }

    fun moverEnCadena(clave: Long, delta: Int) {
        val l = _cadena.value.toMutableList()
        val i = l.indexOfFirst { it.clave == clave }
        val j = i + delta
        if (i < 0 || j !in l.indices) return
        l.add(j, l.removeAt(i))
        _cadena.value = l
    }

    fun quitarDeCadena(clave: Long) { _cadena.value = _cadena.value.filterNot { it.clave == clave } }

    fun aplicarCadena() {
        val l = _cadena.value
        if (l.isEmpty()) return
        aplicarVarias(l, "cadena-" + UUID.randomUUID().toString().take(8))
        _cadena.value = emptyList()
    }

    private fun aplicarVarias(lista: List<OperacionPendiente>, grupo: String?) {
        val d = datos.value ?: return
        if (_pre.value != null) cerrarPreEscucha()
        val vistaOps = if (d.version != null) VersionAudio.TRATADO else VersionAudio.ORIGINAL
        val sel = if (ambito.value == Ambito.SELECCION) selVista(d, vistaOps) else null
        if (lista.any { it.herramienta.necesitaSeleccion } && sel == null) { _avisos.tryEmit(AvisoTratar.NECESITA_SELECCION); return }
        if (sel != null && d.duracionPendiente) { _avisos.tryEmit(AvisoTratar.PENDIENTE_DURACION); return }
        viewModelScope.launch {
            var orden = dao.ultimoOrden(d.audio.id) + 1
            // Tras una operación que cambia la duración, el tramo de las siguientes del grupo ya no se puede saber:
            // se aplican a todo el audio solo si el ámbito era «Todo»; si no, al mismo tramo (que puede haberse movido).
            val ops = lista.map { p ->
                OperacionTratamiento(
                    audioId = d.audio.id, orden = orden++, tipo = p.herramienta.name,
                    parametrosJson = Herramienta.valoresAJson(p.valores), grupoId = grupo,
                    tramoInicioMs = sel?.first, tramoFinMs = sel?.second, fundidoMs = _fundido.value,
                    cambiaDuracion = p.herramienta.cambiaDuracion, detalle = p.detalle,
                )
            }
            dao.insertar(ops)
            // La selección de un recorte deja de existir (cortar) o pasa a ser todo el audio (conservar).
            if (lista.any { it.herramienta == Herramienta.RECORTE }) audios.guardarSeleccion(d.audio.id, null, null)
            _vista.value = VersionAudio.TRATADO
            cola.encolarTratamiento(d.audio.id)
        }
    }

    fun deshacerUltimo() {
        val d = datos.value ?: return
        val ultima = d.operaciones.filter { it.activa }.maxByOrNull { it.orden } ?: return
        deshacerVarias(setOf(ultima.id))
    }

    /** Deshace (quita del registro) varias operaciones a la vez: selección múltiple o un grupo entero. */
    fun deshacerVarias(ids: Set<Long>) {
        val d = datos.value ?: return
        if (ids.isEmpty()) return
        // Con un render que cambia la duración aún pendiente, el mapa de tiempos no es el definitivo.
        if (d.duracionPendiente && d.operaciones.any { it.tramoInicioMs != null }) { _avisos.tryEmit(AvisoTratar.PENDIENTE_DURACION); return }
        viewModelScope.launch {
            pararSiTratado(d)
            dao.quitarReubicando(d.audio.id, ids, Registro::tramosAlQuitar)
            if (_resaltada.value in ids) _resaltada.value = null
            cola.encolarTratamiento(d.audio.id)
        }
    }

    fun deshacerGrupo(grupoId: String) {
        val d = datos.value ?: return
        deshacerVarias(d.operaciones.filter { it.grupoId == grupoId }.map { it.id }.toSet())
    }

    /** Casilla de una operación: la desactiva (se deshace pero queda en el registro) o la vuelve a activar. */
    fun alternarOperacion(op: OperacionTratamiento) {
        val d = datos.value ?: return
        if (op.tramoInicioMs != null && d.duracionPendiente) { _avisos.tryEmit(AvisoTratar.PENDIENTE_DURACION); return }
        viewModelScope.launch {
            pararSiTratado(d)
            dao.alternarReubicando(d.audio.id, op.id, !op.activa) { ops, o, activar ->
                if (activar) Registro.tramosAlActivar(ops, o) else Registro.tramosAlQuitar(ops, setOf(o.id))
            }
            cola.encolarTratamiento(d.audio.id)
        }
    }

    fun resaltar(op: OperacionTratamiento?) { _resaltada.value = if (op == null || _resaltada.value == op.id) null else op.id }

    // ── Pre-escucha ──

    /** Abre la pre-escucha de [lista] sobre la ventana de 30 s del ámbito y empieza a sonar. */
    fun preEscuchar(lista: List<OperacionPendiente>, grupo: String? = null) {
        val d = datos.value ?: return
        if (lista.isEmpty()) return
        if (lista.any { it.herramienta.cambiaDuracion || it.herramienta.necesitaSeleccion }) { _avisos.tryEmit(AvisoTratar.PREESCUCHA_DURACION); return }
        val vOps = if (d.version != null) VersionAudio.TRATADO else VersionAudio.ORIGINAL
        val cab = aOriginal(d, vista.value, cabezal.value).let { aVista(d, vOps, it) }
        if (vista.value != vOps) { _vista.value = vOps; _cabezalLocal.value = null }
        val sel = if (ambito.value == Ambito.SELECCION) selVista(d, vOps) else null
        val amb = sel ?: (0L to duracionVista(d, vOps))
        control.estado.value?.takeIf { it.reproduciendo }?.let { control.pausar() }
        finSeleccion = null
        motorPre.cerrar()
        _pre.value = EstadoPreEscucha(lista, grupo, amb, PreEscucha.ventana(amb.first, amb.second, cab))
        recalcularPre(desdeInicio = true, reproducir = true)
    }

    private fun recalcularPre(desdeInicio: Boolean, reproducir: Boolean) {
        val e = _pre.value ?: return
        val d = datos.value ?: return
        val fuente = fuenteAmbito(d).first
        val pasos = mutableListOf<PasoDsp>()
        val bypassPasos = mutableSetOf<Int>()
        e.pasos.forEachIndexed { i, p ->
            p.herramienta.pasos(Herramienta.completar(p.herramienta, p.valores)).forEach { paso ->
                if (i in e.bypass) bypassPasos += pasos.size
                pasos += paso
            }
        }
        trabajoPre?.cancel()
        _pre.value = e.copy(calculando = true)
        val avanzado = modo.value == ModoUso.AVANZADO
        trabajoPre = viewModelScope.launch {
            val yo = coroutineContext[Job]
            val r = withContext(Dispatchers.Default) {
                runCatching { motorPre.calcular(fuente, e.ventana.first, e.ventana.second, pasos, bypassPasos) { yo?.isActive != true } }.getOrNull()
            }
            if (!isActive || _pre.value == null) return@launch
            if (r == null) { _pre.value = _pre.value?.copy(calculando = false); _avisos.tryEmit(AvisoTratar.PREESCUCHA_ERROR); return@launch }
            val espectros = if (avanzado) withContext(Dispatchers.Default) {
                PreEscucha.espectrograma(r.antes, r.canales, r.frecuencia) to PreEscucha.espectrograma(r.despues, r.canales, r.frecuencia)
            } else null
            if (!isActive || _pre.value == null) return@launch
            motorPre.usarDespues = _pre.value?.despues ?: true
            motorPre.cargar(r, desdeInicio)
            _pre.value = _pre.value?.copy(calculando = false, espectroAntes = espectros?.first, espectroDespues = espectros?.second)
            if (reproducir) motorPre.reproducir()
        }
    }

    /** Simple: analiza el ámbito y pre-escucha la cadena de «Mejorar automáticamente». */
    fun preEscucharAutomatico() {
        analizar { a ->
            preEscuchar(AutoMejora.cadena(a).mapIndexed { i, o -> OperacionPendiente(i.toLong() + 1, o.herramienta, o.valores, "") }, "auto-" + UUID.randomUUID().toString().take(8))
        }
    }

    /** Avanzado: pre-escucha la cadena preparada; al aplicar se vacía la cadena. */
    fun preEscucharCadena() {
        val l = _cadena.value
        if (l.isEmpty()) return
        preEscuchar(l, "cadena-" + UUID.randomUUID().toString().take(8))
    }

    /** La app pasa a segundo plano: la pre-escucha no debe seguir sonando. */
    fun prePausar() { if (motorPre.sonando.value) motorPre.pausar() }

    fun preReproducirPausar() {
        val e = _pre.value ?: return
        if (e.calculando) return
        if (motorPre.sonando.value) motorPre.pausar() else motorPre.reproducir()
    }

    /** A/B: cambia entre antes y después sin cortar. */
    fun preCambiarAB(despues: Boolean) {
        motorPre.usarDespues = despues
        _pre.value = _pre.value?.copy(despues = despues)
    }

    fun preAlternarBypass(i: Int) {
        val e = _pre.value ?: return
        _pre.value = e.copy(bypass = if (i in e.bypass) e.bypass - i else e.bypass + i)
        recalcularPre(desdeInicio = false, reproducir = motorPre.sonando.value)
    }

    /** Arrastrar el recuadro: al soltar se calcula la nueva ventana. */
    fun preMoverVentana(desde: Long, terminado: Boolean) {
        val e = _pre.value ?: return
        val largo = e.ventana.second - e.ventana.first
        val v = PreEscucha.mover(e.ambito.first, e.ambito.second, largo, desde)
        if (!terminado) { _pre.value = e.copy(ventana = v); return }
        val sonaba = motorPre.sonando.value
        motorPre.pausar()
        _pre.value = e.copy(ventana = v)
        recalcularPre(desdeInicio = true, reproducir = sonaba)
    }

    /** «Aplicar»: al ámbito completo (no solo a la ventana), sin los efectos puenteados. */
    fun preAplicar() {
        val e = _pre.value ?: return
        val lista = e.pasos.filterIndexed { i, _ -> i !in e.bypass }
        cerrarPreEscucha()
        if (e.grupo?.startsWith("cadena-") == true) _cadena.value = emptyList()
        if (lista.isNotEmpty()) aplicarVarias(lista, e.grupo ?: if (lista.size > 1) "cadena-" + UUID.randomUUID().toString().take(8) else null)
    }

    fun cerrarPreEscucha() {
        trabajoPre?.cancel()
        motorPre.cerrar()
        _pre.value = null
    }

    // ── Perfiles ──

    private fun pendientesDe(p: Perfil, nombre: String) = p.operaciones().map { (h, v) -> OperacionPendiente(0, h, v, nombre) }

    fun aplicarPerfil(p: Perfil, nombre: String) {
        val ops = pendientesDe(p, nombre)
        if (ops.isEmpty()) return
        aplicarVarias(ops, Registro.idPerfil(nombre, UUID.randomUUID().toString().take(8)))
    }

    fun preEscucharPerfil(p: Perfil, nombre: String) =
        preEscuchar(pendientesDe(p, nombre).mapIndexed { i, o -> o.copy(clave = i.toLong() + 1) }, Registro.idPerfil(nombre, UUID.randomUUID().toString().take(8)))

    /** Pasos de las operaciones activas del registro (para guardarlas como perfil). */
    fun pasosDelRegistro(): List<PasoPerfil> = datos.value?.operaciones.orEmpty().filter { it.activa && !(Herramienta.de(it.tipo)?.necesitaSeleccion ?: true) }
        .map { PasoPerfil(it.tipo, MotorTratamiento.valores(it).toList(), it.detalle) }

    fun pasosDeLaCadena(): List<PasoPerfil> = _cadena.value.filterNot { it.herramienta.necesitaSeleccion }
        .map { PasoPerfil(it.herramienta.name, it.valores.toList(), it.detalle) }

    fun guardarPerfil(nombre: String, pasos: List<PasoPerfil>) {
        if (nombre.isBlank() || pasos.isEmpty()) return
        viewModelScope.launch { perfiles.anadir(nombre, pasos); _avisos.tryEmit(AvisoTratar.PERFIL_GUARDADO) }
    }

    fun renombrarPerfil(p: Perfil, nombre: String) { if (nombre.isNotBlank()) viewModelScope.launch { perfiles.renombrar(p.id, nombre) } }
    fun borrarPerfil(p: Perfil) { viewModelScope.launch { perfiles.borrar(p.id) } }

    fun exportarPerfil(p: Perfil, nombre: String, destino: android.net.Uri, resolver: android.content.ContentResolver) {
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    val texto = AlmacenPerfiles.codificar(listOf(p.copy(nombre = nombre)))
                    (runCatching { resolver.openOutputStream(destino, "wt") }.getOrNull() ?: resolver.openOutputStream(destino, "w"))!!.use { it.write(texto.toByteArray()) }
                }.isSuccess
            }
            _avisos.tryEmit(if (ok) AvisoTratar.PERFIL_EXPORTADO else AvisoTratar.PERFIL_IMPORTAR_ERROR)
        }
    }

    fun importarPerfiles(origen: android.net.Uri, resolver: android.content.ContentResolver, nombrePorDefecto: String) {
        viewModelScope.launch {
            val n = withContext(Dispatchers.IO) {
                runCatching {
                    val texto = resolver.openInputStream(origen)!!.use { i -> i.readBytes().takeIf { it.size <= 1_000_000 }!!.decodeToString() }
                    texto
                }.getOrNull()
            }?.let { t -> runCatching { perfiles.importar(t, nombrePorDefecto) }.getOrNull() }
            if (n == null || n == 0) _avisos.tryEmit(AvisoTratar.PERFIL_IMPORTAR_ERROR) else _importados.tryEmit(n)
        }
    }

    fun restaurarOriginal() {
        val d = datos.value ?: return
        viewModelScope.launch {
            pararSiTratado(d)
            cola.cancelarTratamiento(d.audio.id)
            dao.borrarTodas(d.audio.id)
            withContext(Dispatchers.IO) { motor.borrarVersiones(d.audio.id) }
            // Un render sin operaciones borra cualquier versión que un trabajo ya en marcha llegara a guardar.
            cola.encolarTratamiento(d.audio.id)
            _vista.value = VersionAudio.ORIGINAL
        }
    }

    /** Cancela el render y quita las operaciones que no llegaron a la versión tratada (el registro refleja lo que suena). */
    fun cancelarRender() {
        val d = datos.value ?: return
        viewModelScope.launch {
            cola.cancelarTratamiento(d.audio.id)
            val sobrantes = d.operaciones.filter { it.activa }.minus(d.renderizadas.toSet()).map { it.id }
            if (sobrantes.isNotEmpty()) dao.borrar(sobrantes)
        }
    }

    private fun pararSiTratado(d: DatosTratar) {
        val e = control.estado.value
        if (e != null && e.audioId == d.audio.id && e.version == VersionAudio.TRATADO) control.parar()
    }

    /** Tramo legible en la línea de tiempo resultante («0:12,0–1:05,3»), o null si es todo el audio. */
    fun tramoTexto(op: OperacionTratamiento): String? {
        val a = op.tramoInicioMs ?: return null
        val b = op.tramoFinMs ?: return null
        return tiempoDecimas(a) + "–" + tiempoDecimas(b)
    }
}
