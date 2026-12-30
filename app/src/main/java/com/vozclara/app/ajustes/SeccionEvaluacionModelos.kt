package com.vozclara.app.ajustes

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material.icons.rounded.Replay5
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.Icons
import androidx.compose.material3.IconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.OutlinedTextField
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.Job
import androidx.lifecycle.viewModelScope
import android.media.MediaPlayer
import android.media.AudioAttributes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.width
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vozclara.app.R
import com.vozclara.app.comun.CampoSelectorModelo
import com.vozclara.app.comun.Formato
import com.vozclara.app.comun.OpcionModelo
import com.vozclara.app.comun.TextosModelo
import com.vozclara.app.datos.bd.Audio
import com.vozclara.app.datos.bd.GestionDao
import com.vozclara.app.motores.laboratorio.EstadoLab
import com.vozclara.app.motores.laboratorio.LaboratorioModelos
import com.vozclara.app.motores.laboratorio.ModoVivoLab
import com.vozclara.app.motores.laboratorio.PeticionLab
import com.vozclara.app.motores.laboratorio.ResultadoLab
import com.vozclara.app.motores.modelos.GestorModelos
import com.vozclara.app.motores.modelos.ModeloWhisper
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.Locale
import javax.inject.Inject

@HiltViewModel
class EvaluacionViewModel @Inject constructor(
    private val lab: LaboratorioModelos,
    private val modelos: GestorModelos,
    private val gestion: GestionDao,
) : ViewModel() {
    val estado = lab.estado
    suspend fun grabaciones(): List<Audio> = gestion.recientes(100)
    /** Modelos para transcribir grabaciones descargados (whisper y sherpa-onnx). */
    fun deGrabacion(): List<ModeloWhisper> = modelos.instalados()
    /** Modelos en vivo descargados: los de streaming y whisper. */
    fun deVivo(): List<ModeloWhisper> = modelos.instaladosVivo()
    fun empezar(p: PeticionLab) { soltarReproductor(); lab.empezar(p) }
    fun parar() = lab.parar()
    fun registro(): String = lab.leerRegistro()
    fun borrarRegistro() = lab.borrarRegistro()
    fun reevaluar(referencia: String) = lab.reevaluar(referencia.trim())

    // c29: escuchar el trozo de la última evaluación (MediaPlayer propio: no toca el reproductor global ni su cola).
    val reproductor = ReproductorLab(lab::archivoTrozo, viewModelScope)
    val sonido: StateFlow<EstadoSonido> get() = reproductor.sonido
    fun hayTrozo(): Boolean = reproductor.hayTrozo()
    fun alternar() = reproductor.alternar()
    fun ir(ms: Long) = reproductor.ir(ms)
    fun soltarReproductor() = reproductor.soltar()

    override fun onCleared() { soltarReproductor() }
}

data class EstadoSonido(val sonando: Boolean = false, val posicionMs: Long = 0, val duracionMs: Long = 0)

/**
 * Reproductor del trozo evaluado de un laboratorio (MediaPlayer propio: no toca el reproductor global ni su cola).
 * Corrección 14: compartido por los laboratorios de transcripción y de hablantes.
 */
class ReproductorLab(private val archivo: () -> java.io.File, private val ambito: kotlinx.coroutines.CoroutineScope) {
    private var reproductor: MediaPlayer? = null
    private var sondeo: Job? = null
    private val _sonido = MutableStateFlow(EstadoSonido(duracionMs = duracionTrozo()))
    val sonido: StateFlow<EstadoSonido> = _sonido.asStateFlow()

    /** Duración del WAV del trozo (16 kHz, 16 bits, mono) sin abrir el reproductor: para no mostrar «0:00 / 0:00». */
    private fun duracionTrozo(): Long = ((archivo().length() - 44).coerceAtLeast(0) / 32)
    fun hayTrozo(): Boolean = archivo().length() > 44

    private fun preparado(): MediaPlayer? = reproductor ?: runCatching {
        MediaPlayer().apply {
            setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            setDataSource(archivo().path)
            prepare()
            setOnCompletionListener { _sonido.value = _sonido.value.copy(sonando = false, posicionMs = 0); runCatching { seekTo(0) } }
        }
    }.getOrNull()?.also { reproductor = it; _sonido.value = _sonido.value.copy(duracionMs = it.duration.toLong()) }

    fun alternar() {
        val r = preparado() ?: return
        if (r.isPlaying) { r.pause(); _sonido.value = _sonido.value.copy(sonando = false); return }
        r.start()
        _sonido.value = _sonido.value.copy(sonando = true)
        sondeo?.cancel()
        sondeo = ambito.launch {
            while (true) {
                val p = reproductor ?: break
                _sonido.value = _sonido.value.copy(posicionMs = runCatching { p.currentPosition.toLong() }.getOrDefault(0L))
                if (!_sonido.value.sonando) break
                delay(200)
            }
        }
    }

    fun ir(ms: Long) {
        val r = preparado() ?: return
        val destino = ms.coerceIn(0L, _sonido.value.duracionMs)
        r.seekTo(destino.toInt())
        _sonido.value = _sonido.value.copy(posicionMs = destino)
    }

    /** Tras una evaluación nueva el trozo cambia: se suelta el reproductor para cargar el nuevo. */
    fun soltar() {
        sondeo?.cancel()
        reproductor?.release(); reproductor = null
        _sonido.value = EstadoSonido(duracionMs = duracionTrozo())
    }
}

/**
 * Ajustes › Laboratorio de modelos. Corrección 14: tres laboratorios en pestañas: transcripción (corrección 11),
 * hablantes y resúmenes. Los tres siguen en marcha (servicio en primer plano) aunque se salga de la pantalla.
 */
@Composable
fun SeccionEvaluacionModelos() {
    var pestana by rememberSaveable { mutableStateOf(0) }
    Column(Modifier.fillMaxSize()) {
        androidx.compose.material3.PrimaryTabRow(selectedTabIndex = pestana) {
            listOf(R.string.lab_pestana_transcripcion, R.string.lab_pestana_hablantes, R.string.lab_pestana_resumenes).forEachIndexed { k, t ->
                androidx.compose.material3.Tab(selected = pestana == k, onClick = { pestana = k }, text = { Text(stringResource(t)) },
                    modifier = Modifier.heightIn(min = 48.dp))
            }
        }
        Column(Modifier.weight(1f)) {
            when (pestana) {
                0 -> LabTranscripcion()
                1 -> LabHablantes()
                else -> LabResumenes()
            }
        }
    }
}

/**
 * Ajustes › Laboratorio de modelos (corrección 11): elegir una grabación, la duración y los modelos (de grabación y en
 * vivo), y evaluarlos con un trozo al azar con voz continua. Muestra velocidad, error frente a la referencia, retraso del
 * vivo y temperaturas; todo queda en el registro (que se puede ver y compartir).
 */
@Composable
private fun LabTranscripcion(vm: EvaluacionViewModel = hiltViewModel()) {
    // El trozo deja de sonar al salir del laboratorio (el ViewModel puede seguir vivo, sobre todo en el PC).
    androidx.compose.runtime.DisposableEffect(vm) { onDispose { vm.soltarReproductor() } }
    val estado by vm.estado.collectAsStateWithLifecycle()
    val sonido by vm.sonido.collectAsStateWithLifecycle()
    var grabaciones by remember { mutableStateOf<List<Audio>>(emptyList()) }
    LaunchedEffect(Unit) { grabaciones = vm.grabaciones() }
    val deGrabacion = remember { vm.deGrabacion() }
    val deVivo = remember { vm.deVivo() }
    var audioId by rememberSaveable { mutableStateOf<Long?>(null) }
    var duracion by rememberSaveable { mutableStateOf(60) }
    val elegidosGrab = remember { mutableStateListOf<String>().apply { addAll(deGrabacion.map { it.id }.filter { !it.startsWith("ggml-large") }) } }
    val elegidosVivo = remember { mutableStateListOf<String>().apply { addAll(deVivo.filter { it.esVivo }.map { it.id }) } }
    var modoVivo by rememberSaveable { mutableStateOf(ModoVivoLab.DIRECTO) }
    var repaso by rememberSaveable { mutableStateOf(true) }
    var kleidiai by rememberSaveable { mutableStateOf(false) }
    // Corrección 16: referencia elegida, matriz de errores y transcripción fusionada.
    var referencia by rememberSaveable { mutableStateOf<String?>(null) }
    var matriz by rememberSaveable { mutableStateOf(false) }
    var fusion by rememberSaveable { mutableStateOf(false) }
    val audio = grabaciones.firstOrNull { it.id == audioId } ?: grabaciones.firstOrNull()
    val lista = rememberLazyListState()
    // c28: al empezar, la lista baja hasta el trozo elegido y los resultados (antes quedaban fuera de la vista y parecía
    // que «Evaluar» no hacía nada).
    LaunchedEffect(estado.enCurso) {
        if (estado.enCurso) lista.animateScrollToItem((lista.layoutInfo.totalItemsCount - 2).coerceAtLeast(0))
        // Al terminar, el trozo es otro: se vuelve a leer su duración (el reproductor se abre al pulsar ▶).
        else if (!vm.sonido.value.sonando) vm.soltarReproductor()
    }
    LaunchedEffect(estado.resultados.size) {
        if (estado.resultados.isNotEmpty()) lista.animateScrollToItem((lista.layoutInfo.totalItemsCount - 2).coerceAtLeast(0))
    }

    Column(Modifier.fillMaxSize()) {
    LazyColumn(Modifier.fillMaxWidth().weight(1f), state = lista) {
        item {
            Text(stringResource(R.string.eval_desc), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(16.dp))
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (grabaciones.isEmpty()) Text(stringResource(R.string.eval_sin_grabaciones), color = MaterialTheme.colorScheme.error)
                else CampoSelectorModelo(
                    stringResource(R.string.eval_grabacion),
                    grabaciones.map { OpcionModelo(it.id.toString(), it.nombre, Formato.duracion(it.duracionMs)) },
                    audio?.id?.toString(),
                ) { id -> audioId = id?.toLongOrNull() }
                Text(stringResource(R.string.eval_duracion), style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LaboratorioModelos.DURACIONES_S.forEach { s ->
                        FilterChip(selected = duracion == s, onClick = { duracion = s },
                            label = { Text(if (s < 60) stringResource(R.string.eval_segundos, s) else stringResource(R.string.eval_minutos, s / 60)) },
                            modifier = Modifier.heightIn(min = 48.dp))
                    }
                }
            }
            CabeceraEval(stringResource(R.string.eval_modelos_grabacion))
            if (deGrabacion.isEmpty()) Text(stringResource(R.string.eval_sin_modelos), modifier = Modifier.padding(horizontal = 16.dp))
        }
        items(deGrabacion, key = { "g_" + it.id }) { m -> FilaCasilla(m, m.id in elegidosGrab) { if (it) elegidosGrab += m.id else elegidosGrab -= m.id } }
        item {
            // KleidiAI son rutinas para procesadores ARM: en el PC no hay nada que comparar.
            if (!com.vozclara.app.comun.Plataforma.PC) FilaInterruptorEval(stringResource(R.string.eval_kleidiai), stringResource(R.string.eval_kleidiai_desc), kleidiai) { kleidiai = it }
            if (elegidosGrab.isNotEmpty()) CampoSelectorModelo(
                stringResource(R.string.eval_referencia_elegir),
                listOf(OpcionModelo(null, stringResource(R.string.eval_referencia_auto))) +
                    deGrabacion.filter { it.id in elegidosGrab }.map { OpcionModelo(it.id, it.nombre, TextosModelo.detalle(it)) },
                referencia?.takeIf { it in elegidosGrab },
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            ) { referencia = it }
            FilaInterruptorEval(stringResource(R.string.eval_matriz), stringResource(R.string.eval_matriz_desc), matriz) { matriz = it }
            FilaInterruptorEval(stringResource(R.string.eval_fusion), stringResource(R.string.eval_fusion_desc), fusion) { fusion = it }
            CabeceraEval(stringResource(R.string.eval_modelos_vivo))
            if (deVivo.isEmpty()) Text(stringResource(R.string.eval_sin_modelos), modifier = Modifier.padding(horizontal = 16.dp))
        }
        items(deVivo, key = { "v_" + it.id }) { m -> FilaCasilla(m, m.id in elegidosVivo) { if (it) elegidosVivo += m.id else elegidosVivo -= m.id } }
        item {
            Text(stringResource(R.string.eval_simulacion), style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(start = 16.dp, top = 8.dp))
            listOf(ModoVivoLab.DIRECTO to R.string.eval_sim_directo, ModoVivoLab.ALTAVOZ to R.string.eval_sim_altavoz).forEach { (v, t) ->
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(modoVivo == v, role = Role.RadioButton) { modoVivo = v }.padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = modoVivo == v, onClick = null)
                    Text(stringResource(t), modifier = Modifier.padding(start = 12.dp))
                }
            }
            // Corrección 14: el primer plano del laboratorio no lleva el tipo micrófono; Android lo silencia al salir.
            if (modoVivo == ModoVivoLab.ALTAVOZ) Text(
                stringResource(R.string.eval_sim_altavoz_aviso), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp),
            )
            FilaInterruptorEval(stringResource(R.string.eval_repaso), stringResource(R.string.eval_repaso_desc), repaso) { repaso = it }
        }
        item(key = "trozo") {
            if (estado.ventana.isNotEmpty()) Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                CabeceraEval(stringResource(R.string.eval_resultados))
                Text(stringResource(R.string.eval_ventana, estado.ventana), style = MaterialTheme.typography.bodyMedium)
                estado.referencia?.let { Text(stringResource(R.string.eval_referencia, it), style = MaterialTheme.typography.bodySmall) }
                // c29: escuchar el trozo y corregir el texto de referencia para volver a calcular la precisión de todos.
                if (!estado.enCurso && estado.resultados.isNotEmpty()) {
                    if (vm.hayTrozo()) ReproductorTrozo(sonido, vm::alternar, vm::ir)
                    EditorReferencia(estado, vm::reevaluar)
                }
            }
        }
        items(estado.resultados, key = { "r_${it.modelo}_${it.tipo}" }) { r -> TarjetaResultado(r) }
        estado.matriz?.let { m -> item(key = "matriz") { TablaMatriz(m) } }
        item { RegistroLabUi(vm::registro, vm::borrarRegistro) }
    }
    // Barra fija: el botón, el paso en curso, el progreso y los errores siempre a la vista.
    BarraEvaluacion(
        estado = estado,
        puedeEmpezar = audio != null && (elegidosGrab.isNotEmpty() || elegidosVivo.isNotEmpty()),
        alEmpezar = {
            audio?.let { a -> vm.empezar(PeticionLab(a, duracion, elegidosGrab.toList(), elegidosVivo.toList(), modoVivo, repaso, kleidiai,
                referencia = referencia?.takeIf { it in elegidosGrab }, matriz = matriz, fusion = fusion)) }
        },
        alParar = vm::parar,
    )
    }
}

/**
 * Corrección 16: matriz de errores. Las filas llevan el nombre y su número; las columnas, el número (las tablas anchas
 * se desplazan de lado). La última fila es el error medio de cada modelo frente a los demás.
 */
@Composable
private fun TablaMatriz(m: com.vozclara.app.motores.laboratorio.MatrizErrores) {
    val celda = Modifier.width(56.dp).padding(vertical = 4.dp)
    val medias = m.medias()
    val sinDato = stringResource(R.string.eval_matriz_sin_dato)
    val mejor = medias.withIndex().filter { it.value != null }.minByOrNull { it.value!! }?.index
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        CabeceraEval(stringResource(R.string.eval_matriz_titulo))
        Text(stringResource(R.string.eval_matriz_ayuda), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        m.nombres.forEachIndexed { i, n -> Text(stringResource(R.string.eval_matriz_fila, i + 1, n), style = MaterialTheme.typography.bodySmall) }
        Row(Modifier.horizontalScroll(androidx.compose.foundation.rememberScrollState())) {
            Column {
                Row { Text("", modifier = celda); m.nombres.indices.forEach { Text("${it + 1}", modifier = celda, fontFamily = FontFamily.Monospace, textAlign = TextAlign.End) } }
                m.errores.forEachIndexed { i, fila ->
                    Row(Modifier.semantics(mergeDescendants = true) {}) {
                        Text("${i + 1}", modifier = celda, fontFamily = FontFamily.Monospace)
                        fila.forEach { e ->
                            Text(e?.let { "%.1f".format(Locale.getDefault(), it * 100) } ?: sinDato, modifier = celda,
                                fontFamily = FontFamily.Monospace, textAlign = TextAlign.End, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                Row {
                    Text(stringResource(R.string.eval_matriz_media), modifier = celda, style = MaterialTheme.typography.labelMedium)
                    medias.forEachIndexed { j, e ->
                        Text(e?.let { "%.1f".format(Locale.getDefault(), it * 100) } ?: sinDato, modifier = celda,
                            fontFamily = FontFamily.Monospace, textAlign = TextAlign.End, style = MaterialTheme.typography.labelMedium,
                            color = if (j == mejor) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                    }
                }
            }
        }
    }
}

@Composable
internal fun ReproductorTrozo(s: EstadoSonido, alAlternar: () -> Unit, alIr: (Long) -> Unit) {
    Text(stringResource(R.string.eval_escuchar), style = MaterialTheme.typography.labelLarge)
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = alAlternar, modifier = Modifier.size(48.dp)) {
            Icon(if (s.sonando) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                contentDescription = stringResource(if (s.sonando) R.string.eval_pausar_trozo else R.string.eval_escuchar_trozo))
        }
        IconButton(onClick = { alIr(s.posicionMs - 5_000) }, modifier = Modifier.size(48.dp)) {
            Icon(Icons.Rounded.Replay5, contentDescription = stringResource(R.string.eval_atras_5))
        }
        // Se salta al soltar la barra (no en cada movimiento: cada salto reabre el audio).
        var arrastre by remember { mutableStateOf<Float?>(null) }
        Slider(
            value = arrastre ?: if (s.duracionMs > 0) s.posicionMs.toFloat() / s.duracionMs else 0f,
            onValueChange = { arrastre = it },
            onValueChangeFinished = { arrastre?.let { alIr((it * s.duracionMs).toLong()) }; arrastre = null },
            modifier = Modifier.weight(1f),
        )
        Text("${Formato.duracion(s.posicionMs)} / ${Formato.duracion(s.duracionMs)}", style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(start = 8.dp))
    }
}

@Composable
private fun EditorReferencia(estado: EstadoLab, alReevaluar: (String) -> Unit) {
    // Se reinicia con cada evaluación nueva o reevaluación (clave: el texto vigente).
    var texto by rememberSaveable(estado.textoReferencia, estado.ventana) { mutableStateOf(estado.textoReferencia.orEmpty()) }
    Text(stringResource(R.string.eval_referencia_editable, estado.referencia ?: "—"), style = MaterialTheme.typography.labelLarge)
    Text(stringResource(R.string.eval_referencia_ayuda), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    OutlinedTextField(
        value = texto, onValueChange = { texto = it },
        label = { Text(stringResource(R.string.eval_texto_referencia)) },
        modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp),
        textStyle = MaterialTheme.typography.bodyMedium,
    )
    if (estado.referenciaOriginal != null && estado.textoReferencia != estado.referenciaOriginal)
        Text(stringResource(R.string.eval_referencia_corregida), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { alReevaluar(texto) }, enabled = texto.isNotBlank(), modifier = Modifier.heightIn(min = 48.dp)) {
            Text(stringResource(R.string.eval_reevaluar))
        }
        estado.referenciaOriginal?.let { orig ->
            TextButton(onClick = { texto = orig }, enabled = texto != orig, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(R.string.eval_restaurar_referencia))
            }
        }
    }
}

@Composable
private fun BarraEvaluacion(estado: EstadoLab, puedeEmpezar: Boolean, alEmpezar: () -> Unit, alParar: () -> Unit) =
    BarraLab(estado.enCurso, estado.paso, estado.progreso, estado.error, estado.resultados.size, puedeEmpezar, alEmpezar, alParar)

/** Barra fija de un laboratorio: el botón, el paso en curso, el progreso y los errores siempre a la vista. */
@Composable
internal fun BarraLab(
    enCurso: Boolean, paso: String, progreso: Float, error: String?, resultados: Int, puedeEmpezar: Boolean,
    alEmpezar: () -> Unit, alParar: () -> Unit,
) {
    Surface(tonalElevation = 3.dp, shadowElevation = 3.dp, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp).semantics { liveRegion = LiveRegionMode.Polite }) {
            if (enCurso) {
                val p = if (paso == LaboratorioModelos.PREPARANDO) stringResource(R.string.eval_preparando) else paso
                Text(stringResource(R.string.eval_evaluando, p), style = MaterialTheme.typography.bodyMedium)
                LinearProgressIndicator(progress = { progreso }, modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp))
            } else {
                error?.let { Text(stringResource(R.string.eval_fallo, it), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
                if (error == null && resultados > 0)
                    Text(pluralStringResource(R.plurals.eval_terminada, resultados, resultados), style = MaterialTheme.typography.bodyMedium)
                if (!puedeEmpezar) Text(stringResource(R.string.eval_elige), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                if (enCurso) OutlinedButton(onClick = alParar, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.eval_parar)) }
                else Button(onClick = alEmpezar, enabled = puedeEmpezar, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.eval_empezar)) }
            }
        }
    }
}

/** Registro de un laboratorio: verlo, compartirlo y borrarlo. */
@Composable
internal fun RegistroLabUi(leer: () -> String, borrar: () -> Unit) {
    val contexto = LocalContext.current
    var verRegistro by rememberSaveable { mutableStateOf(false) }
    var textoRegistro by remember { mutableStateOf("") }
    CabeceraEval(stringResource(R.string.eval_registro))
    FlowRow(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { verRegistro = !verRegistro; textoRegistro = leer() }, modifier = Modifier.heightIn(min = 48.dp)) {
            Text(stringResource(if (verRegistro) R.string.eval_ocultar_registro else R.string.eval_ver_registro))
        }
        OutlinedButton(onClick = {
            val t = leer().takeLast(200_000)
            runCatching {
                contexto.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, t), null)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.eval_compartir)) }
        TextButton(onClick = { borrar(); textoRegistro = "" }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.borrar)) }
    }
    if (verRegistro) Text(
        textoRegistro.takeLast(40_000).ifEmpty { stringResource(R.string.eval_registro_vacio) },
        style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, modifier = Modifier.padding(16.dp),
    )
}

@Composable
internal fun CabeceraEval(t: String) = Text(
    t, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp).semantics { heading() },
)

@Composable
private fun FilaCasilla(m: ModeloWhisper, marcado: Boolean, alCambiar: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).toggleable(marcado, role = Role.Checkbox, onValueChange = alCambiar).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = marcado, onCheckedChange = null)
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(m.nombre, style = MaterialTheme.typography.bodyLarge)
            Text(TextosModelo.detalle(m), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
internal fun FilaInterruptorEval(titulo: String, desc: String, valor: Boolean, alCambiar: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).toggleable(valor, role = Role.Switch, onValueChange = alCambiar).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(titulo, style = MaterialTheme.typography.bodyLarge)
            Text(desc, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = valor, onCheckedChange = null)
    }
}

@Composable
private fun TarjetaResultado(r: ResultadoLab) {
    var abierta by rememberSaveable(r.modelo + r.tipo) { mutableStateOf(false) }
    val l = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(r.nombre, style = MaterialTheme.typography.titleMedium)
            Text(r.tipo, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            val partes = buildList {
                r.error?.let { add(stringResource(R.string.eval_error_motor, it)) }
                if (r.velocidad > 0f) add(stringResource(R.string.eval_velocidad, "%.1f".format(l, r.velocidad)))
                add(stringResource(R.string.eval_tiempo, "%.1f".format(l, r.segundos)))
                r.wer?.let { add(stringResource(R.string.eval_wer, "%.1f".format(l, it * 100))) }
                r.retrasoMs?.let { add(stringResource(R.string.eval_retraso, "%.1f".format(l, it / 1000f))) }
                r.repasadas?.let { add(stringResource(R.string.eval_repasadas, it, r.frases ?: 0)) }
                r.descartadoMs?.takeIf { it > 0 }?.let { add(stringResource(R.string.eval_descartado, "%.1f".format(l, it / 1000f))) }
            }
            Text(partes.joinToString(" · "), style = MaterialTheme.typography.bodyMedium,
                color = if (r.error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
            if (r.temperaturas.isNotBlank()) Text(r.temperaturas.removePrefix(" · "), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (r.palabrasNuevas.isNotEmpty()) Text(stringResource(R.string.eval_palabras_nuevas, r.palabrasNuevas.joinToString(", ")),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
            TextButton(onClick = { abierta = !abierta }, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(if (abierta) R.string.eval_ocultar_texto else R.string.eval_ver_texto))
            }
            if (abierta) Text(r.texto.ifBlank { "—" }, style = MaterialTheme.typography.bodyMedium)
        }
    }
}
