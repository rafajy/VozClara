package com.vozclara.app.resumen

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.vozclara.app.R
import com.vozclara.app.comun.EstadoGlobal
import com.vozclara.app.comun.Formato
import com.vozclara.app.comun.ModoUso
import com.vozclara.app.datos.bd.Audio
import com.vozclara.app.datos.bd.AudioDao
import com.vozclara.app.datos.bd.HablanteDao
import com.vozclara.app.datos.bd.Resumen
import com.vozclara.app.datos.bd.ResumenDao
import com.vozclara.app.datos.bd.Trabajo
import com.vozclara.app.datos.bd.Transcripcion
import com.vozclara.app.datos.bd.TranscripcionDao
import com.vozclara.app.exportar.FormatoExport
import com.vozclara.app.motores.modelos.CatalogoModelos
import com.vozclara.app.motores.modelos.GestorModelos
import com.vozclara.app.motores.nube.AjustesNube
import com.vozclara.app.motores.nube.EstadoUso
import com.vozclara.app.motores.nube.GestorNube
import com.vozclara.app.motores.nube.LogicaCupos
import com.vozclara.app.motores.nube.Proveedor
import com.vozclara.app.reproductor.ControlReproductor
import com.vozclara.app.texto.Documento
import com.vozclara.app.trabajos.ColaTrabajos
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
import kotlinx.serialization.json.Json
import java.io.File
import javax.inject.Inject

/** Lo que muestra Resumir para el audio activo. */
data class EstadoResumen(
    val audio: Audio,
    val transcripcion: Transcripcion?,
    /** Resúmenes por lote (el más reciente primero); cada lote son las pestañas de una petición. */
    val lotes: List<List<Resumen>>,
    val trabajos: Map<String, Trabajo>,
)

/** Estimación de Avanzado: tokens de la transcripción, partes y cupo. */
data class Estimacion(val tokens: Int, val partes: Int, val cupo: String?)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class ResumenViewModel @Inject constructor(
    private val global: EstadoGlobal,
    private val audios: AudioDao,
    private val resumenes: ResumenDao,
    private val transcripciones: TranscripcionDao,
    private val hablantes: HablanteDao,
    private val cola: ColaTrabajos,
    private val modelos: GestorModelos,
    private val nube: GestorNube,
    private val control: ControlReproductor,
    private val exportador: ExportadorResumen,
    private val local: com.vozclara.app.motores.llm.MotorLlmLocal,
    @ApplicationContext private val contexto: Context,
) : ViewModel() {
    val modo: StateFlow<ModoUso> = global.modoUso
    val ajustes: StateFlow<AjustesResumen> = global.ajustes.map { it?.resumen ?: AjustesResumen() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, AjustesResumen())
    private val ajustesNube: StateFlow<AjustesNube> = global.ajustes.map { it?.nube ?: AjustesNube() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, AjustesNube())
    private val usos: StateFlow<Map<String, EstadoUso>> = nube.usos().stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())
    private val configurados: StateFlow<Set<String>> = nube.claves.guardadas.map { nube.configurados(it) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, nube.configurados(nube.claves.guardadas.value))

    private val audioId = global.ajustes.map { it?.audioActivoId }.distinctUntilChanged()

    val estado: StateFlow<EstadoResumen?> = audioId.flatMapLatest { id ->
        if (id == null) flowOf(null)
        else combine(audios.observar(id), transcripciones.observarActiva(id), resumenes.observarDe(id), cola.activos) { a, t, rs, ts ->
            a?.let { EstadoResumen(it, t, rs.groupBy { r -> r.lote }.values.sortedByDescending { l -> l.first().lote }, ts.associateBy { x -> x.id }) }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Plantillas predefinidas (ids de `assets/plantillas_resumen.json`). */
    val plantillas: List<String> by lazy { runCatching { Prompts.leer(contexto).plantillas.map { it.id } }.getOrDefault(listOf(AjustesResumen.PLANTILLA_AUTO)) }

    /** Proveedores de resumen visibles para «modelo exacto» (Avanzado). */
    fun proveedores(): List<Proveedor> = SelectorResumen.ordenar(nube.catalogo, ajustesNube.value).filter { it.id in configurados.value }

    fun modelosDe(p: Proveedor): List<String> = p.modelos
    fun modeloElegido(p: Proveedor): String = ajustesNube.value.modelos[SelectorResumen.clave(p.id)]?.takeIf { it.isNotBlank() } ?: p.modelos.first()
    fun elegirModeloNube(p: Proveedor, m: String) = global.cambiarNube { it.copy(modelos = it.modelos + (SelectorResumen.clave(p.id) to m)) }
    val modelosLocales get() = modelos.catalogo.llm
    fun instalado(id: String) = modelos.instalado(id)

    fun cambiar(cambio: (AjustesResumen) -> AjustesResumen) = global.cambiarResumen(cambio)

    fun eleccion(): EleccionResumen = SelectorResumen.elegir(
        modo.value, ajustes.value, nube.catalogo, ajustesNube.value, configurados.value, usos.value, hayRed(),
        (listOfNotNull(CatalogoModelos.llmPredeterminado(modelos.catalogo)) + modelos.catalogo.llm).firstOrNull { modelos.instalado(it.id) }?.id
            ?: CatalogoModelos.llmPredeterminado(modelos.catalogo)?.id,
        modelos::instalado,
    )

    /** «Se usará Gemma 4 E2B en el móvil» / «Se usará Groq (gratis)». */
    fun descripcionMotor(e: EleccionResumen): String = when (e) {
        is EleccionResumen.Local -> contexto.getString(R.string.resumen_usara_local, modelos.modelo(e.modelo)?.nombre ?: e.modelo)
        is EleccionResumen.Nube -> contexto.getString(R.string.resumen_usara_nube, e.cadena.firstOrNull()?.let { nube.proveedor(it)?.nombre } ?: "—")
        else -> ""
    }

    /** Aceptados en esta pantalla (DataStore tarda un instante en reflejarlos). */
    private val aceptadosAhora = mutableSetOf<String>()

    /**
     * Primer proveedor **de toda la cadena** (el cambio automático puede llegar a cualquiera) que entrena con los datos
     * y cuyo aviso aún no se aceptó. null = se puede enviar ya.
     */
    fun avisoPendiente(e: EleccionResumen): Proveedor? {
        val cadena = (e as? EleccionResumen.Nube)?.cadena.orEmpty().mapNotNull { nube.catalogo.deResumen(it) }
        cadena.firstOrNull { it.entrenaConDatos && it.id !in ajustesNube.value.avisosAceptados && it.id !in aceptadosAhora }?.let { return it }
        // Ajustes › Privacidad › «Avisar antes de enviar a la nube»: una confirmación por pantalla con cualquier servicio.
        return if (global.ajustes.value?.privacidad?.avisarNube == true) cadena.firstOrNull()?.takeIf { it.id !in aceptadosAhora } else null
    }

    /** Nombres de los proveedores de la cadena que entrenan con los datos (aviso permanente). */
    fun queEntrenan(e: EleccionResumen): List<String> = (e as? EleccionResumen.Nube)?.cadena.orEmpty()
        .mapNotNull { nube.catalogo.deResumen(it) }.filter { it.entrenaConDatos }.map { it.nombre }

    /**
     * Guarda una plantilla propia con las opciones actuales (tipo, extensión) o, con [editar], la actualiza (nombre,
     * instrucciones y las opciones actuales) y la deja elegida.
     */
    fun guardarPlantilla(editar: PlantillaPropia?, nombre: String, instrucciones: String) = cambiar { x ->
        val tipo = x.tipos.firstOrNull() ?: TipoResumen.IDEAS.name
        if (editar == null) {
            val id = "propia_" + System.currentTimeMillis()
            x.copy(plantilla = id, plantillasPropias = x.plantillasPropias + PlantillaPropia(id, nombre, tipo, x.extension, x.instrucciones))
        } else {
            val nueva = editar.copy(nombre = nombre, tipo = tipo, extension = x.extension, instrucciones = instrucciones)
            x.copy(plantilla = editar.id, instrucciones = instrucciones,
                plantillasPropias = x.plantillasPropias.map { if (it.id == editar.id) nueva else it })
        }
    }

    fun borrarPlantilla(p: PlantillaPropia) = cambiar { x ->
        x.copy(
            plantillasPropias = x.plantillasPropias.filterNot { it.id == p.id },
            plantilla = if (x.plantilla == p.id) AjustesResumen.PLANTILLA_AUTO else x.plantilla,
        )
    }

    fun aceptarAviso(p: Proveedor) {
        aceptadosAhora += p.id
        if (p.entrenaConDatos) global.cambiarNube { it.copy(avisosAceptados = it.avisosAceptados + p.id) }
    }

    fun estimar(t: Transcripcion?): Estimacion? {
        t ?: return null
        val e = eleccion()
        return Estimacion(tokensDe(t), partes(t, e), cupo(e))
    }

    private val cacheTokens = HashMap<Long, Int>()
    private fun tokensDe(t: Transcripcion): Int = cacheTokens[t.id] ?: 0

    /** Calcula (una vez) los tokens de la transcripción activa para la estimación de Avanzado. */
    fun prepararEstimacion(t: Transcripcion) {
        if (cacheTokens.containsKey(t.id)) return
        viewModelScope.launch {
            val l = Prompts.lineas(Documento(transcripciones.segmentos(t.id), hablantes.deTranscripcion(t.id)))
            cacheTokens[t.id] = l.sumOf { Prompts.tokens(it.texto) + 1 }
            _version.value++
        }
    }
    private val _version = MutableStateFlow(0)
    val version: StateFlow<Int> = _version.asStateFlow()

    private fun limiteDe(e: EleccionResumen): Int = when (e) {
        is EleccionResumen.Local -> local.maxTokensEntrada(e.modelo)
        // El troceado se calcula para quien responde: la estimación, para el primero de la cadena.
        is EleccionResumen.Nube -> e.cadena.firstOrNull()?.let { nube.catalogo.deResumen(it)?.maxTokensEntrada?.takeIf { m -> m > 0 } } ?: 30_000
        else -> local.maxTokensEntrada(null)
    }

    private fun partes(t: Transcripcion, e: EleccionResumen): Int {
        val tokens = tokensDe(t)
        val limite = Resumidor(Prompts.leer(contexto), limiteDe(e)) { _, _ -> "" }.limite(peticionBase(TipoResumen.IDEAS))
        return if (tokens <= limite) 1 else (tokens + limite - 1) / limite + 1
    }

    private fun cupo(e: EleccionResumen): String? {
        val p = (e as? EleccionResumen.Nube)?.cadena?.firstOrNull()?.let { nube.catalogo.deResumen(it) } ?: return null
        val u = usos.value[SelectorResumen.clave(p.id)] ?: EstadoUso()
        val l = p.limites
        return when {
            l.peticionesDia != null -> contexto.getString(R.string.resumen_cupo_peticiones, p.nombre, (l.peticionesDia - u.dia.peticiones).coerceAtLeast(0))
            l.tokensDia != null -> contexto.getString(R.string.resumen_cupo_tokens, p.nombre, Formato.miles((l.tokensDia - u.dia.tokens).coerceAtLeast(0)))
            else -> LogicaCupos.fraccionUsada(p, u)?.let { contexto.getString(R.string.resumen_cupo_fraccion, p.nombre, (it * 100).toInt()) }
        }
    }

    /** Red apta para la nube (respeta «Usar la nube solo con Wi‑Fi» de Ajustes › Rendimiento). */
    private fun hayRed(): Boolean = com.vozclara.app.comun.Red.nubeDisponible(contexto, global.ajustes.value?.rendimiento?.nubeSoloWifi == true)

    /** Petición de un tipo con las opciones actuales (Simple: plantilla automática, Medio, Ideas y conclusiones). */
    private fun peticionBase(tipo: TipoResumen): PeticionResumen {
        val a = ajustes.value
        val propia = a.plantillasPropias.firstOrNull { it.id == a.plantilla }
        return when (modo.value) {
            ModoUso.SIMPLE -> PeticionResumen(
                plantilla = AjustesResumen.PLANTILLA_AUTO, tipo = TipoResumen.IDEAS.name, extension = ExtensionResumen.MEDIO.name,
                elementos = listOf(ElementoResumen.PUNTOS_CLAVE.name),
            )
            ModoUso.MEDIO -> PeticionResumen(a.plantilla, tipo.name, a.extension, a.instrucciones, a.elementos, propia = propia)
            ModoUso.AVANZADO -> PeticionResumen(
                a.plantilla, tipo.name, a.extension, a.instrucciones, a.elementos, a.temperatura, a.promptSistema, a.tokensTrozo, propia = propia,
            )
        }
    }

    private fun conMotor(p: PeticionResumen, e: EleccionResumen): PeticionResumen? = when (e) {
        is EleccionResumen.Local -> p.copy(local = e.modelo)
        is EleccionResumen.Nube -> p.copy(nube = e.cadena, modelosNube = e.modelos, respaldoLocal = e.respaldoLocal)
        else -> null
    }

    /** Tipos que se generarán (Simple: solo Ideas y conclusiones). */
    fun tiposElegidos(): List<TipoResumen> =
        if (modo.value == ModoUso.SIMPLE) listOf(TipoResumen.IDEAS)
        else ajustes.value.tipos.map { TipoResumen.de(it) }.distinct().ifEmpty { listOf(TipoResumen.IDEAS) }

    /** Encola un resumen por cada tipo elegido (un lote = un grupo de pestañas). */
    fun resumir(e: EleccionResumen) {
        val est = estado.value ?: return
        val t = est.transcripcion ?: return
        viewModelScope.launch {
            val lote = System.currentTimeMillis()
            for (tipo in tiposElegidos()) {
                val p = conMotor(peticionBase(tipo), e) ?: return@launch
                val id = resumenes.insertar(
                    Resumen(
                        audioId = est.audio.id, transcripcionId = t.id, lote = lote, plantilla = p.plantilla, tipo = p.tipo,
                        extension = p.extension, instrucciones = p.instrucciones, peticionJson = json.encodeToString(PeticionResumen.serializer(), p),
                    ),
                )
                cola.encolarResumen(id, est.audio.id)
            }
        }
    }

    /**
     * Vuelve a generar un resumen con sus opciones y el motor que toque ahora. Se crea uno nuevo en el mismo lote y el
     * anterior **solo se borra cuando el nuevo termina bien**: si falla o se cancela, no se pierde nada.
     */
    fun regenerar(r: Resumen) {
        val e = eleccion()
        viewModelScope.launch {
            val anterior = runCatching { json.decodeFromString(PeticionResumen.serializer(), r.peticionJson) }.getOrDefault(PeticionResumen())
            val p = conMotor(anterior.copy(local = null, nube = emptyList(), modelosNube = emptyMap(), respaldoLocal = null), e)?.copy(
                // Un reintento tras un error sustituye al fallido; regenerar uno bueno, al bueno.
                sustituye = r.id,
            ) ?: run { avisar(R.string.resumen_sin_motor); return@launch }
            if (r.estado != Resumen.HECHO) resumenes.borrar(r.id)
            val id = resumenes.insertar(
                r.copy(
                    id = 0, contenidoMd = "", estado = Resumen.EN_CURSO, error = null, trabajoId = null, editado = false, motor = "", modelo = "",
                    duracionProcesoMs = 0, peticionJson = json.encodeToString(PeticionResumen.serializer(), p), creadoEn = System.currentTimeMillis(),
                ),
            )
            cola.encolarResumen(id, r.audioId)
        }
    }

    /** Si el trabajo aún no había empezado, el worker no llega a ejecutarse: el resumen se marca aquí. */
    fun cancelar(r: Resumen) {
        viewModelScope.launch {
            val enCurso = r.trabajoId?.let { cola.cancelar(it) } ?: false
            if (!enCurso) resumenes.fallar(r.id, Resumen.CANCELADO, null)
        }
    }
    fun editar(r: Resumen, md: String) { viewModelScope.launch { resumenes.editar(r.id, md) } }
    fun borrar(r: Resumen) { viewModelScope.launch { r.trabajoId?.let { runCatching { cola.cancelar(it) } }; resumenes.borrar(r.id) } }

    fun nombreMotor(r: Resumen): String = when (r.motor) {
        Resumen.MOTOR_LOCAL -> modelos.modelo(r.modelo)?.nombre ?: r.modelo
        "" -> ""
        else -> "${nube.proveedor(r.motor)?.nombre ?: r.motor} · ${r.modelo}"
    }

    /** Salta al instante [ms] del audio activo (abre el mini-reproductor si hace falta). */
    fun saltar(ms: Long) {
        val a = estado.value?.audio ?: return
        val e = control.estado.value
        if (e?.audioId == a.id) control.irA(ms) else control.reproducir(a, desdeMs = ms)
    }

    // ── Exportar ──

    suspend fun exportarACache(r: Resumen, f: FormatoExport): File? = runCatching { exportador.aCache(titulo(r), r.contenidoMd, f) }
        .onFailure { avisar(R.string.aviso_error_compartir_texto) }.getOrNull()

    fun exportarA(r: Resumen, uri: Uri, f: FormatoExport) {
        viewModelScope.launch {
            runCatching { exportador.escribir(titulo(r), r.contenidoMd, f, uri) }
                .onSuccess { avisar(R.string.resumen_exportado) }
                .onFailure { avisar(R.string.aviso_error_compartir_texto) }
        }
    }

    fun titulo(r: Resumen): String = "${estado.value?.audio?.nombre.orEmpty()} · ${contexto.getString(TipoResumen.de(r.tipo).titulo)}"

    private val _mensaje = MutableStateFlow<String?>(null)
    val mensaje: StateFlow<String?> = _mensaje.asStateFlow()
    fun mensajeVisto() { _mensaje.value = null }
    private fun avisar(res: Int, vararg args: Any) { _mensaje.value = contexto.getString(res, *args) }

    private companion object { val json = Json { ignoreUnknownKeys = true; encodeDefaults = true } }
}
