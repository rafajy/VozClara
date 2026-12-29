package com.vozclara.app.texto

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.vozclara.app.R
import com.vozclara.app.comun.EstadoGlobal
import com.vozclara.app.comun.Formato
import com.vozclara.app.comun.ModoUso
import com.vozclara.app.datos.archivos.ArchivosAudio
import com.vozclara.app.datos.bd.Audio
import com.vozclara.app.datos.bd.AudioDao
import com.vozclara.app.datos.bd.Hablante
import com.vozclara.app.datos.bd.HablanteDao
import com.vozclara.app.datos.bd.Marcador
import com.vozclara.app.datos.bd.MarcadorDao
import com.vozclara.app.datos.bd.Transcripcion
import com.vozclara.app.datos.bd.TranscripcionDao
import com.vozclara.app.datos.bd.VozConocida
import com.vozclara.app.exportar.ContenidoExport
import com.vozclara.app.exportar.ExportadorTexto
import com.vozclara.app.exportar.FormatoExport
import com.vozclara.app.exportar.OpcionesExport
import com.vozclara.app.motores.hablantes.MotorHablantesLocal
import com.vozclara.app.motores.hablantes.VocesConocidas
import com.vozclara.app.reproductor.ControlReproductor
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import javax.inject.Inject

/** Lo que muestra la pantalla Texto: audio activo, su transcripción activa (documento), versiones y marcadores. */
data class EstadoTexto(
    val audio: Audio,
    val transcripcion: Transcripcion,
    val documento: Documento,
    val versiones: List<Transcripcion>,
    val marcadores: List<Marcador>,
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class TextoViewModel @Inject constructor(
    private val global: EstadoGlobal,
    private val dao: TranscripcionDao,
    private val hablanteDao: HablanteDao,
    private val marcadorDao: MarcadorDao,
    private val hablantes: MotorHablantesLocal,
    private val audios: AudioDao,
    private val archivos: ArchivosAudio,
    private val modelos: com.vozclara.app.motores.modelos.GestorModelos,
    private val nube: com.vozclara.app.motores.nube.GestorNube,
    private val control: ControlReproductor,
    private val exportador: ExportadorTexto,
    private val resumenes: com.vozclara.app.datos.bd.ResumenDao,
    @ApplicationContext private val contexto: Context,
) : ViewModel() {
    val modo: StateFlow<ModoUso> = global.modoUso

    /** «Whisper Large v3 Turbo (q5_0)» en local; «Groq · whisper-large-v3-turbo» en la nube. */
    fun nombreModelo(t: Transcripcion): String {
        val nombre = nube.proveedor(t.motor)?.let { "${it.nombre} · ${t.modelo}" } ?: modelos.modelo(t.modelo)?.nombre ?: t.modelo
        // Corrección 16: la transcripción fusionada lleva en sus opciones los otros modelos.
        val fusion = runCatching { com.vozclara.app.trabajos.ColaTrabajos.leerOpciones(t.opcionesJson).fusion }.getOrDefault(emptyList())
        if (fusion.isEmpty() || nube.proveedor(t.motor) != null) return nombre
        return contexto.getString(com.vozclara.app.R.string.fusion_nombre,
            (listOf(nombre) + fusion.map { modelos.modelo(it)?.nombre ?: it }).joinToString(" + "))
    }

    private val audioId = global.ajustes.map { it?.audioActivoId }.distinctUntilChanged()

    /** null = no hay transcripción activa (o aún se está cargando). */
    val estado: StateFlow<EstadoTexto?> = audioId.flatMapLatest { id ->
        if (id == null) flowOf(null)
        else combine(audios.observar(id), dao.observarActiva(id), dao.observarVersiones(id), marcadorDao.observar(id)) { a, t, vs, ms ->
            if (a == null || t == null) null else Quad(a, t, vs, ms)
        }.flatMapLatest { q ->
            if (q == null) flowOf(null)
            else combine(dao.observarSegmentos(q.t.id), hablanteDao.observar(q.t.id)) { segs, hs ->
                EstadoTexto(q.a, q.t, Documento(segs, hs), q.vs, q.ms)
            }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /**
     * Capítulos automáticos (bloque 3): los del resumen «Capítulos» terminado más reciente de la transcripción activa; si
     * no hay, los de otra versión del mismo audio (las marcas son del audio, no de la versión).
     */
    val capitulos: StateFlow<List<com.vozclara.app.resumen.Capitulo>> = audioId.flatMapLatest { id ->
        if (id == null) flowOf(emptyList())
        else combine(resumenes.observarDe(id), audios.observar(id), dao.observarActiva(id)) { rs, a, t ->
            val hechos = rs.filter { it.tipo == com.vozclara.app.resumen.TipoResumen.CAPITULOS.name && it.estado == com.vozclara.app.datos.bd.Resumen.HECHO }
            (hechos.filter { t != null && it.transcripcionId == t.id }.takeIf { it.isNotEmpty() } ?: hechos)
                .maxByOrNull { it.creadoEn }
                ?.let { com.vozclara.app.resumen.Capitulos.leer(it.contenidoMd, a?.duracionMs) }.orEmpty()
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private data class Quad(val a: Audio, val t: Transcripcion, val vs: List<Transcripcion>, val ms: List<Marcador>)

    /** Posición del reproductor si está cargado el audio activo (para resaltar y seguir la frase actual). */
    val posicion: StateFlow<Long?> = combine(control.estado, audioId) { e, id -> e?.takeIf { it.audioId == id }?.posicionMs }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val reproduciendo: StateFlow<Boolean> = combine(control.estado, audioId) { e, id -> e?.audioId == id && e?.reproduciendo == true }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    /** Reproduce el audio activo desde [ms] (abre el mini‑reproductor si hace falta). */
    fun reproducirDesde(ms: Long) {
        val e = estado.value ?: return
        control.reproducir(e.audio, desdeMs = ms)
    }

    // ── Mensajes para el aviso inferior ──

    private val _mensaje = MutableStateFlow<String?>(null)
    val mensaje: StateFlow<String?> = _mensaje.asStateFlow()
    fun mensajeVisto() { _mensaje.value = null }
    private fun avisar(res: Int, vararg args: Any) { _mensaje.value = contexto.getString(res, *args) }

    // ── Edición con deshacer/rehacer ──

    private val cerrojo = Mutex()
    private val historial = Historial<Documento>()
    private var historialDe = -1L
    private val _deshacer = MutableStateFlow(false to false)
    /** (se puede deshacer, se puede rehacer). */
    val deshacerRehacer: StateFlow<Pair<Boolean, Boolean>> = _deshacer.asStateFlow()

    /**
     * Último contenido escrito por esta pantalla (así las instantáneas comparten los segmentos que no cambian).
     * Se descarta si hay hablantes nuevos sin id real, al cambiar de transcripción o al guardar una voz.
     */
    private var cache: Documento? = null

    private suspend fun leer(id: Long): Documento =
        cache?.takeIf { historialDe == id } ?: Documento(dao.segmentos(id), hablanteDao.deTranscripcion(id))

    private suspend fun escribir(id: Long, antes: Documento, despues: Documento) {
        dao.aplicarCambios(id, antes.hablantes, antes.segmentos, despues.hablantes, despues.segmentos)
        cache = despues.takeIf { d -> d.hablantes.none { it.id <= 0 } }
    }

    private fun nombreNuevo(n: Int) = contexto.getString(R.string.hablante_n, n)

    /** Con otra transcripción activa (otra versión, o una nueva), el historial anterior ya no sirve. */
    private fun comprobarTranscripcion(id: Long) {
        if (historialDe != id) { historial.vaciar(); cache = null; historialDe = id }
        _deshacer.value = historial.puedeDeshacer to historial.puedeRehacer
    }

    init {
        viewModelScope.launch {
            estado.map { it?.transcripcion?.id }.distinctUntilChanged().collect { id ->
                if (id != null) cerrojo.withLock { comprobarTranscripcion(id) }
            }
        }
    }

    /** Aplica [op] al documento guardado (dentro del cerrojo, así dos cambios seguidos no se pisan). */
    private fun modificar(alTerminar: () -> Unit = {}, op: (Documento, Long) -> Documento) {
        val t = estado.value?.transcripcion ?: return
        viewModelScope.launch {
            cerrojo.withLock {
                comprobarTranscripcion(t.id)
                val r = runCatching {
                    val antes = leer(t.id)
                    val despues = op(antes, t.id)
                    if (despues != antes) {
                        escribir(t.id, antes, despues)
                        historial.apuntar(antes)
                        _deshacer.value = historial.puedeDeshacer to historial.puedeRehacer
                    }
                }
                if (r.isFailure) { cache = null; Log.w(TAG, "No se pudo guardar el cambio", r.exceptionOrNull()); avisar(R.string.texto_error_guardar) }
                else alTerminar()
            }
        }
    }

    fun deshacer() = moverHistorial(true)
    fun rehacer() = moverHistorial(false)

    private fun moverHistorial(atras: Boolean) {
        val t = estado.value?.transcripcion ?: return
        viewModelScope.launch {
            cerrojo.withLock {
                if (historialDe != t.id) return@withLock
                val r = runCatching {
                    val actual = leer(t.id)
                    val otro = (if (atras) historial.deshacer(actual) else historial.rehacer(actual)) ?: return@withLock
                    escribir(t.id, actual, otro)
                }
                if (r.isFailure) { cache = null; Log.w(TAG, "No se pudo deshacer", r.exceptionOrNull()); avisar(R.string.texto_error_guardar) }
                _deshacer.value = historial.puedeDeshacer to historial.puedeRehacer
            }
        }
    }

    fun editarSegmento(segmentoId: Long, texto: String) = modificar { d, _ -> Edicion.editar(d, segmentoId, texto) }

    fun reemplazar(consulta: String, por: String, mayusculas: Boolean, solo: Coincidencia? = null) {
        var n = 0
        modificar(alTerminar = { if (solo == null) _mensaje.value = contexto.resources.getQuantityString(R.plurals.texto_reemplazadas, n, n) }) { d, _ ->
            Edicion.reemplazar(d, consulta, por, mayusculas, solo).also { n = it.second }.first
        }
    }

    fun renombrar(h: Hablante, nombre: String) = modificar { d, _ -> Edicion.renombrar(d, h.id, nombre) }
    fun cambiarColor(h: Hablante, argb: Int) = modificar { d, _ -> Edicion.cambiarColor(d, h.id, argb) }
    fun unir(origen: Hablante, destino: Hablante) = modificar { d, _ -> Edicion.unir(d, origen.id, destino.id) }
    fun reasignar(segmentoId: Long, hablanteId: Long?) = modificar { d, t -> Edicion.reasignar(d, segmentoId, hablanteId, t, ::nombreNuevo) }
    fun dividirTurno(segmentoId: Long, hablanteId: Long?) = modificar { d, t -> Edicion.dividirTurno(d, segmentoId, hablanteId, t, ::nombreNuevo) }

    // ── Voces conocidas (fase 08) ──

    /** true si la huella de voz está descargada (hace falta para guardar voces conocidas). */
    fun puedeRegistrar(): Boolean = hablantes.disponible()

    /**
     * Guarda la voz de [h] como voz conocida con [nombre]: junta hasta 30 s de sus turnos más largos (hacen falta 10 s)
     * y calcula su huella. El hablante pasa a llamarse así.
     */
    fun guardarVoz(t: Transcripcion, h: Hablante, nombre: String) {
        val limpio = nombre.trim().take(60)
        if (limpio.isEmpty()) return
        viewModelScope.launch {
            val segs = dao.segmentos(t.id).filter { it.hablanteId == h.id }
            val voz = segs.sumOf { it.finMs - it.inicioMs }
            if (voz < VOZ_MINIMA_MS) { avisar(R.string.voz_muestra_corta); return@launch }
            val audio = audios.obtener(t.audioId) ?: return@launch
            val wav = File(archivos.carpeta(audio.id), ArchivosAudio.NOMBRE_PCM16K)
            // Los tiempos están en la línea del original; si se transcribió el tratado, su caché de 16 kHz no existe aún.
            if (!wav.isFile) runCatching {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    com.vozclara.app.motores.audio.PreparadorAsr.preparar(contexto, archivos.absoluta(audio.rutaOriginal), wav, {}, { false })
                }
            }
            if (!wav.isFile) { avisar(R.string.voz_sin_audio); return@launch }
            val r = runCatching {
                val tramos = segs.sortedByDescending { it.finMs - it.inicioMs }.map { it.inicioMs to it.finMs }
                val huella = hablantes.huellaDeTramos(wav, tramos)
                val vozId = hablanteDao.insertarVoz(
                    VozConocida(
                        nombre = limpio, huella = VocesConocidas.codificar(huella),
                        modelo = modelos.huella?.id.orEmpty(), muestraRuta = audio.nombre, muestraMs = minOf(voz, 30_000),
                    ),
                )
                // Por el cerrojo de la edición: el historial guardado no conoce la voz, así que se vacía.
                cerrojo.withLock { hablanteDao.asociarVoz(h.id, vozId, limpio); historial.vaciar(); cache = null; _deshacer.value = false to false }
            }
            avisar(if (r.isSuccess) R.string.voz_guardada else R.string.voz_error)
        }
    }

    // ── Marcadores y notas ──

    fun añadirMarcador(tiempoMs: Long, nota: String) {
        val id = estado.value?.audio?.id ?: return
        viewModelScope.launch { marcadorDao.insertar(Marcador(audioId = id, tiempoMs = tiempoMs.coerceAtLeast(0), nota = nota.trim().take(500))) }
    }

    fun editarMarcador(m: Marcador, nota: String) = viewModelScope.launch { marcadorDao.actualizar(m.copy(nota = nota.trim().take(500))) }
    fun borrarMarcador(m: Marcador) = viewModelScope.launch { marcadorDao.borrar(m) }

    // ── Versiones ──

    fun usarVersion(t: Transcripcion) = viewModelScope.launch { dao.usarVersion(t.id, t.audioId) }
    fun borrarVersion(t: Transcripcion) = viewModelScope.launch {
        dao.borrarVersion(t)
        // Sus notas parciales de resumen (contenido del audio) no deben quedarse en disco.
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { com.vozclara.app.resumen.ParcialesGuardados.deTranscripcion(contexto.filesDir, t.id).borrar() }
    }

    private val _comparacion = MutableStateFlow<Pair<Transcripcion, List<TrozoDiferencia>>?>(null)
    /** Comparación de la versión activa con otra (null = cerrada). */
    val comparacion: StateFlow<Pair<Transcripcion, List<TrozoDiferencia>>?> = _comparacion.asStateFlow()

    fun comparar(otra: Transcripcion) {
        val e = estado.value ?: return
        viewModelScope.launch {
            val otraTexto = dao.segmentos(otra.id).joinToString(" ") { it.texto.trim() }
            val activa = e.documento.segmentos.joinToString(" ") { it.texto.trim() }
            _comparacion.value = otra to kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { Diferencias.palabras(otraTexto, activa) }
        }
    }

    fun cerrarComparacion() { _comparacion.value = null }

    // ── Copiar, compartir y exportar ──

    private fun contenido(e: EstadoTexto) = ContenidoExport(
        titulo = e.audio.nombre,
        subtitulo = contexto.getString(R.string.exportar_subtitulo, Formato.fecha(e.audio.creadoEn), Formato.duracion(e.audio.duracionMs)),
        documento = e.documento,
        desconocido = contexto.getString(R.string.hablante_desconocido),
    )

    /** Texto plano (sin título) para copiar o compartir. */
    fun textoPlano(conHablantes: Boolean): String {
        val e = estado.value ?: return ""
        val c = contenido(e)
        val o = OpcionesExport(conHablantes = conHablantes)
        val turnos = conHablantes && e.documento.conHablantes
        return c.bloques(o).joinToString("\n\n") { b -> (if (turnos) c.nombre(b) + ": " else "") + b.texto }
    }

    /** Escribe el archivo en la caché (para compartirlo); null si falla. */
    suspend fun exportarACache(formato: FormatoExport, o: OpcionesExport): File? {
        val e = estado.value ?: return null
        return runCatching { exportador.aCache(contenido(e), formato, o) }.getOrNull().also { if (it == null) avisar(R.string.exportar_error) }
    }

    /** Escribe el archivo en el destino elegido con el selector de archivos del sistema. */
    fun exportarA(uri: Uri, formato: FormatoExport, o: OpcionesExport) {
        val e = estado.value ?: return
        viewModelScope.launch {
            val ok = runCatching { exportador.escribir(contenido(e), formato, o, uri) }.isSuccess
            if (ok) avisar(R.string.exportar_hecho, formato.name) else avisar(R.string.exportar_error)
        }
    }

    /**
     * Solo en depuración: exporta los 6 formatos (con hablantes y tiempos) a `Android/data/<app>/files/exportes/`
     * para comprobarlos desde el PC con adb (prueba de aceptación de la fase 09).
     */
    fun exportarPrueba() {
        val e = estado.value ?: return
        val carpeta = contexto.getExternalFilesDir(ExportadorTexto.CARPETA) ?: return
        viewModelScope.launch {
            val r = runCatching { exportador.todos(contenido(e), OpcionesExport(conHablantes = true, conTiempos = true), carpeta) }
            if (r.isSuccess) avisar(R.string.lab_exportar_hecho, r.getOrThrow().size) else avisar(R.string.exportar_error)
        }
    }

    fun nombreArchivo(formato: FormatoExport): String = ExportadorTexto.nombreArchivo(estado.value?.audio?.nombre.orEmpty(), formato)

    companion object {
        const val VOZ_MINIMA_MS = 10_000L
        private const val TAG = "VozClaraTexto"
    }
}
