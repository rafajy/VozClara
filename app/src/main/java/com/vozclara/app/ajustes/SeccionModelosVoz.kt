package com.vozclara.app.ajustes

import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.vozclara.app.R
import com.vozclara.app.captura.FilaChips
import com.vozclara.app.comun.EstadoGlobal
import com.vozclara.app.comun.Formato
import com.vozclara.app.comun.ModoUso
import com.vozclara.app.comun.alMenos
import com.vozclara.app.motores.modelos.CalidadAsr
import com.vozclara.app.motores.modelos.CatalogoModelos
import com.vozclara.app.motores.modelos.EstadoModelo
import com.vozclara.app.motores.modelos.GestorModelos
import com.vozclara.app.motores.modelos.ModeloWhisper
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.launch
import javax.inject.Inject
import com.vozclara.app.datos.bd.HablanteDao
import com.vozclara.app.datos.bd.VozConocida

@HiltViewModel
class ModelosVozViewModel @Inject constructor(
    private val gestor: GestorModelos,
    private val global: EstadoGlobal,
    private val hablantes: HablanteDao,
    private val llmLocal: com.vozclara.app.motores.llm.MotorLlmLocal,
    private val parakeet: com.vozclara.app.motores.asr.MotorParakeetLocal,
) : ViewModel() {
    /** Huella de voz para reconocer hablantes (fase 08). */
    val huella: ModeloWhisper? get() = gestor.huella
    /** Corrección 14: todas las huellas y segmentaciones del catálogo; se elige cuál usar. */
    val huellas: List<ModeloWhisper> get() = com.vozclara.app.motores.modelos.CatalogoModelos.huellas(gestor.catalogo)
    val segmentaciones: List<ModeloWhisper> get() = com.vozclara.app.motores.modelos.CatalogoModelos.segmentaciones(gestor.catalogo)
    fun segmentacionActual(): String? = gestor.segmentacion?.id
    fun usarHuella(id: String) = global.cambiarTranscripcion { it.copy(hablantes = it.hablantes.copy(huella = id)) }
    fun usarSegmentacion(id: String?) = global.cambiarTranscripcion { it.copy(hablantes = it.hablantes.copy(segmentacion = id)) }
    val voces = hablantes.observarVoces()
    fun borrarVoz(v: VozConocida) { viewModelScope.launch { hablantes.borrarVoz(v.id) } }

    val estados = gestor.estados
    val ajustes = global.ajustes
    val modoUso = global.modoUso
    val catalogo get() = gestor.catalogo.whisper
    /** Modelos en streaming para el texto en vivo (corrección 10). */
    val vivo get() = gestor.catalogo.vivo
    /** Modelos de mejora de voz por IA descargables (fase 11). */
    val mejora get() = gestor.catalogo.mejora

    init { gestor.refrescar() }

    fun descargar(id: String) = gestor.descargar(id)
    fun cancelar(id: String) = gestor.cancelar(id)
    /** Un modelo de Gemma cargado se descarga antes de borrar su archivo (si no, el espacio no se libera). */
    fun borrar(id: String) {
        viewModelScope.launch {
            if (gestor.catalogo.llm.any { it.id == id }) llmLocal.liberar()
            if (gestor.catalogo.whisper.any { it.id == id && !it.esWhisper }) parakeet.liberar()
            gestor.borrar(id)
        }
    }
    fun ocupado(): Long = gestor.bytesOcupados()

    /** El predeterminado fija el modelo exacto; si es el de una calidad, también cambia la calidad. */
    fun hacerPredeterminado(m: ModeloWhisper) = global.cambiarTranscripcion { it.copy(modelo = m.id, calidad = m.calidad) }
    /** Modelo de la transcripción en vivo (null = el más rápido descargado). */
    fun cambiarModeloVivo(id: String?) = global.cambiarGrabacion { it.copy(vivoModelo = id) }
    fun predeterminadoDe(modelo: String?): String = modelo ?: CatalogoModelos.predeterminado(gestor.catalogo).id

    // ── Modelos de resumen (Gemma, fase 12) ──
    val llm: List<ModeloWhisper> get() = gestor.catalogo.llm
    fun llmPredeterminadoDe(modelo: String?): String? = modelo ?: CatalogoModelos.llmPredeterminado(gestor.catalogo)?.id
    fun hacerLlmPredeterminado(m: ModeloWhisper) = global.cambiarResumen { it.copy(modeloLocal = m.id) }
}

/** [soloHablantes]: Ajustes › Modelos de hablantes (huella de voz y voces conocidas, sin Whisper ni nube). */
@Composable
fun SeccionModelosVoz(vm: ModelosVozViewModel = hiltViewModel(), nubeVm: NubeViewModel = hiltViewModel(), soloHablantes: Boolean = false) {
    val nube by nubeVm.ajustes.collectAsStateWithLifecycle()
    val configurados by nubeVm.configurados.collectAsStateWithLifecycle()
    val usos by nubeVm.usos.collectAsStateWithLifecycle()
    var asistente by rememberSaveable { mutableStateOf(false) }
    val estados by vm.estados.collectAsStateWithLifecycle()
    val ajustes by vm.ajustes.collectAsStateWithLifecycle()
    val modo by vm.modoUso.collectAsStateWithLifecycle()
    val predeterminado = vm.predeterminadoDe(ajustes?.transcripcion?.modelo)
    var borrar by remember { mutableStateOf<ModeloWhisper?>(null) }
    var borrarVoz by remember { mutableStateOf<VozConocida?>(null) }
    val voces by vm.voces.collectAsStateWithLifecycle(emptyList())
    val contexto = LocalContext.current
    // Solo se recalcula cuando cambia algún estado (no en cada recomposición).
    val ocupado = remember(estados) { vm.ocupado() }
    val modelos = vm.catalogo.filter { !it.soloAvanzado || modo.alMenos(ModoUso.AVANZADO) || estados[it.id] is EstadoModelo.Descargado }

    // Corrección 11: pestañas (grabaciones, vivo, mejora, nube), filtro «solo descargados» y fichas plegables.
    var pestana by rememberSaveable { mutableStateOf(0) }
    var soloDescargados by rememberSaveable { mutableStateOf(false) }
    fun filtrar(l: List<ModeloWhisper>) = l.filter { !soloDescargados || estados[it.id] !is EstadoModelo.NoDescargado }
    val grabacion = filtrar(modelos)
    val vivoLista = filtrar(vm.vivo.filter { !it.soloAvanzado || modo.alMenos(ModoUso.AVANZADO) || estados[it.id] is EstadoModelo.Descargado })
    val mejoraLista = filtrar(vm.mejora)
    @Composable
    fun ficha(m: ModeloWhisper, predeterminado: Boolean, conPredeterminado: Boolean, detalle: String? = null) = TarjetaModelo(
        m = m, estado = estados[m.id] ?: EstadoModelo.NoDescargado, esPredeterminado = predeterminado, esHuella = !conPredeterminado,
        alDescargar = { vm.descargar(m.id) }, alCancelar = { vm.cancelar(m.id) }, alBorrar = { borrar = m },
        alPredeterminado = { vm.hacerPredeterminado(m) }, detalle = detalle ?: com.vozclara.app.comun.TextosModelo.detalle(m),
        plegable = true, notas = com.vozclara.app.comun.TextosModelo.notas(m),
    )

    LazyColumn(Modifier.fillMaxWidth()) {
        if (!soloHablantes) item {
            Text(
                stringResource(R.string.modelos_local_desc, Formato.tamano(contexto, ocupado)),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
            androidx.compose.material3.PrimaryScrollableTabRow(selectedTabIndex = pestana, edgePadding = 8.dp) {
                listOf(R.string.modelos_pestana_grabacion, R.string.modelos_pestana_vivo, R.string.modelos_pestana_mejora, R.string.modelos_pestana_nube)
                    .forEachIndexed { k, t ->
                        androidx.compose.material3.Tab(selected = pestana == k, onClick = { pestana = k }, text = { Text(stringResource(t)) },
                            modifier = Modifier.heightIn(min = 48.dp))
                    }
            }
            if (pestana < 3) Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                androidx.compose.material3.FilterChip(
                    selected = soloDescargados, onClick = { soloDescargados = !soloDescargados },
                    label = { Text(stringResource(R.string.selector_modelo_solo_disponibles)) }, modifier = Modifier.heightIn(min = 48.dp),
                )
            }
        }
        if (!soloHablantes && pestana == 0) {
            item {
                Text(stringResource(R.string.modelos_grabacion_desc), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
            }
            items(grabacion, key = { it.id }) { m -> ficha(m, m.id == predeterminado, true) }
        }
        if (!soloHablantes && pestana == 1) {
            item {
                Text(stringResource(R.string.modelos_vivo_desc), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
                // El vivo usa los modelos en streaming y whisper.cpp: Parakeet y los demás de archivos no se ofrecen aquí.
                val instalados = (vm.vivo + modelos.filter { it.esWhisper }).filter { estados[it.id] is EstadoModelo.Descargado }
                Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    com.vozclara.app.comun.CampoSelectorModelo(
                        stringResource(R.string.ajustes_modelo_vivo),
                        listOf(com.vozclara.app.comun.OpcionModelo(null, stringResource(R.string.vivo_modelo_auto))) +
                            instalados.map { com.vozclara.app.comun.TextosModelo.opcion(it, true) },
                        ajustes?.grabacion?.vivoModelo?.takeIf { id -> instalados.any { it.id == id } },
                    ) { vm.cambiarModeloVivo(it) }
                    Text(
                        stringResource(R.string.ajustes_modelo_vivo_detalle),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
            items(vivoLista, key = { "vivo_" + it.id }) { m -> ficha(m, false, false) }
        }
        if (!soloHablantes && pestana == 2) {
            item {
                Text(stringResource(R.string.modelos_mejora_desc), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
            }
            items(mejoraLista, key = { "mejora_${it.id}" }) { m ->
                ficha(m, false, false, stringResource(R.string.modelo_huella_detalle, Formato.tamano(contexto, m.bytes)))
            }
        }
        if (soloHablantes) {
            item {
                Text(
                    stringResource(R.string.modelos_hablantes_titulo),
                    style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp).semantics { heading() },
                )
                Text(
                    stringResource(R.string.modelos_hablantes_desc),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
            // Corrección 14: varias huellas de voz; la marcada como predeterminada es la que se usa (si está descargada).
            val huellaActual = vm.huella?.id
            items(vm.huellas, key = { "huella_" + it.id }) { h ->
                TarjetaModelo(
                    m = h, estado = estados[h.id] ?: EstadoModelo.NoDescargado, esPredeterminado = h.id == huellaActual && ajustes != null,
                    alDescargar = { vm.descargar(h.id) }, alCancelar = { vm.cancelar(h.id) }, alBorrar = { borrar = h },
                    alPredeterminado = { vm.usarHuella(h.id) }, detalle = com.vozclara.app.comun.TextosModelo.detalle(h),
                    plegable = true, notas = com.vozclara.app.comun.TextosModelo.notas(h),
                )
            }
            item {
                Text(
                    stringResource(R.string.modelos_segmentacion_titulo),
                    style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp).semantics { heading() },
                )
                Text(
                    stringResource(R.string.modelos_segmentacion_desc),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
                val incluida = vm.segmentacionActual() == null && ajustes != null
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 56.dp).selectable(incluida, role = Role.RadioButton) { vm.usarSegmentacion(null) }
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = incluida, onClick = null)
                    Column(Modifier.padding(start = 12.dp)) {
                        Text(stringResource(R.string.labh_pyannote), style = MaterialTheme.typography.bodyLarge)
                        Text(stringResource(R.string.labh_pyannote_detalle), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            val segActual = vm.segmentacionActual()
            items(vm.segmentaciones, key = { "seg_" + it.id }) { sg ->
                TarjetaModelo(
                    m = sg, estado = estados[sg.id] ?: EstadoModelo.NoDescargado, esPredeterminado = sg.id == segActual,
                    alDescargar = { vm.descargar(sg.id) }, alCancelar = { vm.cancelar(sg.id) }, alBorrar = { borrar = sg },
                    alPredeterminado = { vm.usarSegmentacion(sg.id) }, detalle = com.vozclara.app.comun.TextosModelo.detalle(sg),
                    plegable = true, notas = com.vozclara.app.comun.TextosModelo.notas(sg),
                )
            }
            item {
                Text(
                    stringResource(R.string.voces_conocidas_titulo),
                    style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp).semantics { heading() },
                )
                Text(
                    stringResource(if (voces.isEmpty()) R.string.voces_conocidas_vacio else R.string.voces_conocidas_desc),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
            items(voces, key = { "voz_${it.id}" }) { v ->
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(v.nombre, style = MaterialTheme.typography.bodyLarge)
                        Text(stringResource(R.string.voz_conocida_detalle, v.muestraRuta, Formato.duracion(v.muestraMs)),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TextButton(onClick = { borrarVoz = v }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.borrar)) }
                }
            }
        }
        if (!soloHablantes && pestana == 3) ListaNube(nubeVm, nube, modo, configurados, usos) { asistente = true }
    }
    borrarVoz?.let { v ->
        AlertDialog(
            onDismissRequest = { borrarVoz = null },
            title = { Text(stringResource(R.string.voz_borrar_titulo, v.nombre)) },
            text = { Text(stringResource(R.string.voz_borrar_texto)) },
            confirmButton = { TextButton(onClick = { vm.borrarVoz(v); borrarVoz = null }) { Text(stringResource(R.string.borrar)) } },
            dismissButton = { TextButton(onClick = { borrarVoz = null }) { Text(stringResource(R.string.cancelar)) } },
        )
    }
    if (asistente) AsistenteConectarGratis(nubeVm, alCerrar = { asistente = false })

    borrar?.let { m ->
        AlertDialog(
            onDismissRequest = { borrar = null },
            title = { Text(stringResource(R.string.modelo_borrar_titulo, m.nombre)) },
            text = { Text(stringResource(R.string.modelo_borrar_texto, Formato.tamano(contexto, m.bytes))) },
            confirmButton = { TextButton(onClick = { vm.borrar(m.id); borrar = null }) { Text(stringResource(R.string.borrar)) } },
            dismissButton = { TextButton(onClick = { borrar = null }) { Text(stringResource(R.string.cancelar)) } },
        )
    }
}

@Composable
internal fun TarjetaModelo(
    m: ModeloWhisper, estado: EstadoModelo, esPredeterminado: Boolean, esHuella: Boolean = false,
    alDescargar: () -> Unit, alCancelar: () -> Unit, alBorrar: () -> Unit, alPredeterminado: () -> Unit,
    /** Texto de detalle propio (modelos de resumen); null = el de Whisper o el de huella. */
    detalle: String? = null,
    /** Corrección 11: plegada solo muestra nombre, detalle y estado; al tocarla, avisos y botones. */
    plegable: Boolean = false,
    notas: List<String> = emptyList(),
) {
    val contexto = LocalContext.current
    var abierta by rememberSaveable(m.id) { mutableStateOf(!plegable) }
    val ocupada = estado is EstadoModelo.Descargando || estado is EstadoModelo.EnCola || estado == EstadoModelo.Verificando || estado is EstadoModelo.Error
    Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = if (plegable) 4.dp else 6.dp)) {
        Column(Modifier.padding(if (plegable) 12.dp else 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (plegable) {
                val desc = stringResource(if (abierta) R.string.modelo_cerrar_ficha else R.string.modelo_abrir_ficha, m.nombre)
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .clickable(onClickLabel = desc) { abierta = !abierta },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(m.nombre, style = MaterialTheme.typography.titleMedium)
                        Text(detalle.orEmpty(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        notas.firstOrNull()?.takeIf { !abierta }?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall,
                                color = if ("aviso_inventa" in m.notas) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.tertiary)
                        }
                    }
                    when {
                        estado == EstadoModelo.Descargado -> Text(
                            stringResource(if (esPredeterminado) R.string.modelo_estado_predeterminado else R.string.modelo_estado_descargado),
                            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(horizontal = 8.dp),
                        )
                        estado is EstadoModelo.Descargando -> Text("${(estado.fraccion * 100).toInt()} %", style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.padding(horizontal = 8.dp))
                        else -> Unit
                    }
                    androidx.compose.material3.Icon(
                        if (abierta) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = null,
                    )
                }
                if (!abierta && !ocupada) return@Column
                notas.takeIf { abierta }?.forEach {
                    Text("• $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else Text(m.nombre, style = MaterialTheme.typography.titleMedium)
            if (!plegable) Text(
                detalle ?: if (esHuella) stringResource(R.string.modelo_huella_detalle, Formato.tamano(contexto, m.bytes))
                else stringResource(
                    R.string.modelo_detalle, stringResource(nombreCalidad(m.calidad)), Formato.tamano(contexto, m.bytes),
                    puntos(m.precision), puntos(m.velocidad),
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            when (estado) {
                is EstadoModelo.Descargando -> {
                    LinearProgressIndicator(progress = { estado.fraccion }, modifier = Modifier.fillMaxWidth())
                    Text(stringResource(R.string.modelo_progreso, Formato.tamano(contexto, estado.leidos), Formato.tamano(contexto, estado.total)),
                        style = MaterialTheme.typography.bodySmall)
                }
                is EstadoModelo.EnCola -> Text(stringResource(R.string.modelo_en_cola), style = MaterialTheme.typography.bodySmall)
                EstadoModelo.Verificando -> {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text(stringResource(R.string.modelo_verificando), style = MaterialTheme.typography.bodySmall)
                }
                is EstadoModelo.Error -> Text(estado.mensaje.ifBlank { stringResource(R.string.modelo_error_red) },
                    color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                else -> Unit
            }
            if (abierta || !plegable) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                when (estado) {
                    EstadoModelo.Descargado -> {
                        if (!esHuella) Row(
                            Modifier.heightIn(min = 48.dp).selectable(esPredeterminado, role = Role.RadioButton, onClick = alPredeterminado),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = esPredeterminado, onClick = null)
                            Text(stringResource(R.string.modelo_predeterminado), Modifier.padding(start = 8.dp, end = 8.dp))
                        }
                        OutlinedButton(onClick = alBorrar, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.borrar)) }
                    }
                    is EstadoModelo.Descargando, is EstadoModelo.EnCola, EstadoModelo.Verificando ->
                        OutlinedButton(onClick = alCancelar, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.cancelar)) }
                    else -> FilledTonalButton(onClick = alDescargar, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(stringResource(if (estado is EstadoModelo.Error) R.string.modelo_reintentar else R.string.modelo_descargar))
                    }
                }
            }
        }
    }
}

fun nombreCalidad(c: CalidadAsr): Int = when (c) {
    CalidadAsr.RAPIDO -> R.string.calidad_rapido
    CalidadAsr.EQUILIBRADO -> R.string.calidad_equilibrado
    CalidadAsr.PRECISO -> R.string.calidad_preciso
}

/** Nota de 1 a 5 (se lee bien con TalkBack). */
private fun puntos(n: Int): Int = n.coerceIn(1, 5)
