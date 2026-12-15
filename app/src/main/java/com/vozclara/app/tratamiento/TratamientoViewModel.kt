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

enum class AvisoTratar { NECESITA_SELECCION, ANALISIS_FALLO, CAMBIA_DURACION, PENDIENTE_DURACION, SIN_CAMBIOS }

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
) : ViewModel() {
    val modo: StateFlow<ModoUso> = global.modoUso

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
        // Al cambiar de audio se olvidan el análisis y la cadena pendiente.
        viewModelScope.launch {
            audioId.collect { _analisis.value = EstadoAnalisis.Nada; _cadena.value = emptyList(); _cabezalLocal.value = null; _seleccionArrastre.value = null }
        }
    }

    override fun onCleared() { control.sondeoRapido(false) }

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
        inicioSeleccion = s.first
        reproducirDesde(s.first)
        finSeleccion = s.second
    }

    fun cambiarBucle(activo: Boolean) { _bucle.value = activo }

    private var ultimaBusqueda = 0L

    fun moverCabezal(ms: Long, terminado: Boolean) {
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
        val vistaOps = if (d.version != null) VersionAudio.TRATADO else VersionAudio.ORIGINAL
        val sel = if (ambito.value == Ambito.SELECCION) selVista(d, vistaOps) else null
        if (lista.any { it.herramienta.necesitaSeleccion } && sel == null) { _avisos.tryEmit(AvisoTratar.NECESITA_SELECCION); return }
        if (sel != null && d.duracionPendiente) { _avisos.tryEmit(AvisoTratar.PENDIENTE_DURACION); return }
        if (lista.any { it.herramienta.cambiaDuracion }) _avisos.tryEmit(AvisoTratar.CAMBIA_DURACION)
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
        viewModelScope.launch {
            pararSiTratado(d)
            dao.borrar(listOf(ultima.id))
            cola.encolarTratamiento(d.audio.id)
        }
    }

    fun restaurarOriginal() {
        val d = datos.value ?: return
        viewModelScope.launch {
            pararSiTratado(d)
            cola.cancelarTratamiento(d.audio.id)
            dao.borrarTodas(d.audio.id)
            withContext(Dispatchers.IO) { motor.borrarVersiones(d.audio.id) }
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
