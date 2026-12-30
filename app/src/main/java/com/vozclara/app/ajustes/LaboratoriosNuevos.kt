package com.vozclara.app.ajustes

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.vozclara.app.R
import com.vozclara.app.comun.CampoSelectorModelo
import com.vozclara.app.comun.EstadoGlobal
import com.vozclara.app.comun.Formato
import com.vozclara.app.comun.OpcionModelo
import com.vozclara.app.comun.TextosModelo
import com.vozclara.app.datos.bd.Audio
import com.vozclara.app.datos.bd.GestionDao
import com.vozclara.app.datos.bd.TranscripcionDao
import com.vozclara.app.motores.hablantes.ColoresHablantes
import com.vozclara.app.motores.hablantes.MotorHablantesLocal
import com.vozclara.app.motores.hablantes.PreajusteHablantes
import com.vozclara.app.motores.laboratorio.LaboratorioHablantes
import com.vozclara.app.motores.laboratorio.LaboratorioResumenes
import com.vozclara.app.motores.laboratorio.PeticionLabHablantes
import com.vozclara.app.motores.laboratorio.PeticionLabResumenes
import com.vozclara.app.motores.laboratorio.ResultadoHablantesLab
import com.vozclara.app.motores.laboratorio.ResultadoResumenLab
import com.vozclara.app.motores.laboratorio.TramoHablante
import com.vozclara.app.motores.modelos.CatalogoModelos
import com.vozclara.app.motores.modelos.GestorModelos
import com.vozclara.app.motores.nube.GestorNube
import com.vozclara.app.resumen.ExtensionResumen
import com.vozclara.app.resumen.SelectorResumen
import com.vozclara.app.resumen.TipoResumen
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.first
import javax.inject.Inject

/** Una opción marcable de los laboratorios (id interno, nombre y una línea de detalle). */
data class OpcionLab(val id: String, val nombre: String, val detalle: String = "", val modelo: com.vozclara.app.motores.modelos.ModeloWhisper? = null)

// ───────────────────────────── Laboratorio de hablantes ─────────────────────────────

@HiltViewModel
class LabHablantesViewModel @Inject constructor(
    private val lab: LaboratorioHablantes,
    private val modelos: GestorModelos,
    private val gestion: GestionDao,
) : ViewModel() {
    val estado = lab.estado
    val reproductor = ReproductorLab(lab::archivoTrozo, viewModelScope)
    suspend fun grabaciones(): List<Audio> = gestion.recientes(100)

    /** Huellas de voz descargadas. */
    fun huellas(): List<OpcionLab> = CatalogoModelos.huellas(modelos.catalogo).filter { modelos.instalado(it.id) }
        .map { OpcionLab(it.id, it.nombre, modelo = it) }

    /** Segmentaciones: la de la app y las descargadas. */
    fun segmentaciones(incluida: String, detalleIncluida: String): List<OpcionLab> =
        listOf(OpcionLab(MotorHablantesLocal.SEGMENTACION_INCLUIDA, incluida, detalleIncluida)) +
            CatalogoModelos.segmentaciones(modelos.catalogo).filter { modelos.instalado(it.id) }.map { OpcionLab(it.id, it.nombre, modelo = it) }

    fun empezar(p: PeticionLabHablantes) { reproductor.soltar(); lab.empezar(p) }
    fun parar() = lab.parar()
    fun usarReferencia(i: Int) = lab.usarReferencia(i)
    fun registro(): String = lab.leerRegistro()
    fun borrarRegistro() = lab.borrarRegistro()
    override fun onCleared() { reproductor.soltar() }
}

@Composable
internal fun LabHablantes(vm: LabHablantesViewModel = hiltViewModel()) {
    androidx.compose.runtime.DisposableEffect(vm) { onDispose { vm.reproductor.soltar() } }
    val estado by vm.estado.collectAsStateWithLifecycle()
    val sonido by vm.reproductor.sonido.collectAsStateWithLifecycle()
    var grabaciones by remember { mutableStateOf<List<Audio>>(emptyList()) }
    LaunchedEffect(Unit) { grabaciones = vm.grabaciones() }
    val huellas = remember { vm.huellas() }
    val textoIncluida = stringResource(R.string.labh_pyannote)
    val detalleIncluida = stringResource(R.string.labh_pyannote_detalle)
    val segmentaciones = remember { vm.segmentaciones(textoIncluida, detalleIncluida) }
    var audioId by rememberSaveable { mutableStateOf<Long?>(null) }
    var duracion by rememberSaveable { mutableStateOf(120) }
    var reales by rememberSaveable { mutableStateOf(0) }
    var fijar by rememberSaveable { mutableStateOf(false) }
    var preajuste by rememberSaveable { mutableStateOf(PreajusteHablantes.EQUILIBRADO) }
    var conTranscripcion by rememberSaveable { mutableStateOf(true) }
    val elegidasH = remember { mutableStateListOf<String>().apply { addAll(huellas.map { it.id }) } }
    val elegidasS = remember { mutableStateListOf<String>().apply { addAll(segmentaciones.map { it.id }) } }
    val audio = grabaciones.firstOrNull { it.id == audioId } ?: grabaciones.firstOrNull()
    val lista = rememberLazyListState()
    LaunchedEffect(estado.enCurso) {
        if (estado.enCurso) lista.animateScrollToItem((lista.layoutInfo.totalItemsCount - 2).coerceAtLeast(0))
        else if (!vm.reproductor.sonido.value.sonando) vm.reproductor.soltar()
    }
    LaunchedEffect(estado.resultados.size) {
        if (estado.resultados.isNotEmpty()) lista.animateScrollToItem((lista.layoutInfo.totalItemsCount - 2).coerceAtLeast(0))
    }
    Column(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxWidth().weight(1f), state = lista) {
            item {
                Text(stringResource(R.string.labh_desc), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp))
                Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (grabaciones.isEmpty()) Text(stringResource(R.string.eval_sin_grabaciones), color = MaterialTheme.colorScheme.error)
                    else CampoSelectorModelo(
                        stringResource(R.string.eval_grabacion),
                        grabaciones.map { OpcionModelo(it.id.toString(), it.nombre, Formato.duracion(it.duracionMs)) },
                        audio?.id?.toString(),
                    ) { id -> audioId = id?.toLongOrNull() }
                    Text(stringResource(R.string.eval_duracion), style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        LaboratorioHablantes.DURACIONES_S.forEach { s ->
                            FilterChip(selected = duracion == s, onClick = { duracion = s },
                                label = { Text(stringResource(R.string.eval_minutos, s / 60)) }, modifier = Modifier.heightIn(min = 48.dp))
                        }
                    }
                    Text(stringResource(R.string.labh_reales), style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        (0..6).forEach { n ->
                            FilterChip(selected = reales == n, onClick = { reales = n; if (n == 0) fijar = false },
                                label = { Text(if (n == 0) stringResource(R.string.labh_no_se) else n.toString()) }, modifier = Modifier.heightIn(min = 48.dp))
                        }
                    }
                }
                if (reales > 0) FilaInterruptorEval(stringResource(R.string.labh_fijar), stringResource(R.string.labh_fijar_desc), fijar) { fijar = it }
                Text(stringResource(R.string.labh_preajuste), style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(start = 16.dp, top = 8.dp))
                FlowRow(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        PreajusteHablantes.REDUCIR to R.string.preajuste_reducir, PreajusteHablantes.EQUILIBRADO to R.string.preajuste_equilibrado,
                        PreajusteHablantes.SEPARAR to R.string.preajuste_separar,
                    ).forEach { (v, t) ->
                        FilterChip(selected = preajuste == v, onClick = { preajuste = v }, label = { Text(stringResource(t)) }, modifier = Modifier.heightIn(min = 48.dp))
                    }
                }
                FilaInterruptorEval(stringResource(R.string.labh_ref_switch), stringResource(R.string.labh_ref_switch_desc), conTranscripcion) { conTranscripcion = it }
                CabeceraEval(stringResource(R.string.labh_huellas))
                if (huellas.isEmpty()) Text(stringResource(R.string.labh_sin_huellas), modifier = Modifier.padding(horizontal = 16.dp))
            }
            itemsIndexed(huellas, key = { _, o -> "h_" + o.id }) { _, o -> FilaOpcion(o, o.id in elegidasH) { if (it) elegidasH += o.id else elegidasH -= o.id } }
            item { CabeceraEval(stringResource(R.string.labh_segmentaciones)) }
            itemsIndexed(segmentaciones, key = { _, o -> "s_" + o.id }) { _, o -> FilaOpcion(o, o.id in elegidasS) { if (it) elegidasS += o.id else elegidasS -= o.id } }
            item(key = "trozo") {
                if (estado.ventana.isNotEmpty()) Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    CabeceraEval(stringResource(R.string.eval_resultados))
                    Text(stringResource(R.string.eval_ventana, estado.ventana), style = MaterialTheme.typography.bodyMedium)
                    if (estado.reales > 0) Text(stringResource(R.string.labh_reales_valor, estado.reales), style = MaterialTheme.typography.bodySmall)
                    estado.referencia?.let { Text(stringResource(R.string.labh_referencia, it), style = MaterialTheme.typography.bodySmall) }
                    if (estado.tramosReferencia.isNotEmpty()) {
                        LineaHablantes(estado.tramosReferencia, estado.desdeMs, estado.hastaMs, stringResource(R.string.labh_ref_transcripcion))
                        if (estado.indiceReferencia >= 0 && !estado.enCurso)
                            TextButton(onClick = { vm.usarReferencia(-1) }, modifier = Modifier.heightIn(min = 48.dp)) {
                                Text(stringResource(R.string.labh_volver_transcripcion))
                            }
                    }
                    if (!estado.enCurso && vm.reproductor.hayTrozo()) ReproductorTrozo(sonido, vm.reproductor::alternar, vm.reproductor::ir)
                }
            }
            itemsIndexed(estado.resultados, key = { i, r -> "r_${i}_${r.huella}_${r.segmentacion}" }) { i, r ->
                TarjetaHablantes(r, estado.reales, estado.desdeMs, estado.hastaMs, i == estado.indiceReferencia, !estado.enCurso) { vm.usarReferencia(i) }
            }
            item { RegistroLabUi(vm::registro, vm::borrarRegistro) }
        }
        BarraLab(
            estado.enCurso, estado.paso, estado.progreso, estado.error, estado.resultados.size,
            puedeEmpezar = audio != null && elegidasH.isNotEmpty() && elegidasS.isNotEmpty(),
            alEmpezar = {
                audio?.let { a ->
                    vm.empezar(PeticionLabHablantes(a, duracion, elegidasH.toList(), elegidasS.toList(), reales, fijar && reales > 0, preajuste, conTranscripcion))
                }
            },
            alParar = vm::parar,
        )
    }
}

@Composable
private fun TarjetaHablantes(
    r: ResultadoHablantesLab, reales: Int, desde: Long, hasta: Long, esReferencia: Boolean, puedeMarcar: Boolean, alMarcar: () -> Unit,
) {
    val l = LocalConfiguration.current.locales[0]
    Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(r.nombre, style = MaterialTheme.typography.titleMedium)
            val partes = buildList {
                r.error?.let { add(stringResource(R.string.eval_error_motor, it)) }
                if (r.error == null) {
                    add(if (reales > 0) stringResource(R.string.labh_hablantes_de, r.hablantes, reales) else stringResource(R.string.labh_hablantes, r.hablantes))
                    add(stringResource(R.string.labh_turnos, r.turnos))
                    if (r.velocidad > 0f) add(stringResource(R.string.eval_velocidad, "%.1f".format(l, r.velocidad)))
                    add(stringResource(R.string.eval_tiempo, "%.1f".format(l, r.segundos)))
                    if (esReferencia) add(stringResource(R.string.labh_es_referencia))
                    else r.discrepancia?.let { add(stringResource(R.string.labh_discrepancia, "%.1f".format(l, it * 100))) }
                }
            }
            Text(partes.joinToString(" · "), style = MaterialTheme.typography.bodyMedium,
                color = if (r.error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
            if (r.error == null) LineaHablantes(r.tramos, desde, hasta, r.nombre)
            if (r.temperaturas.isNotBlank()) Text(r.temperaturas.removePrefix(" · "), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (r.error == null && !esReferencia && puedeMarcar) TextButton(onClick = alMarcar, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(R.string.labh_usar_referencia))
            }
        }
    }
}

/** Línea de tiempo de los hablantes del trozo: un color por hablante. */
@Composable
private fun LineaHablantes(tramos: List<TramoHablante>, desde: Long, hasta: Long, descripcion: String) {
    val fondo = MaterialTheme.colorScheme.surfaceVariant
    val hablantes = tramos.map { it.hablante }.distinct().size
    val texto = stringResource(R.string.labh_linea_desc, descripcion, hablantes)
    Canvas(Modifier.fillMaxWidth().height(20.dp).semantics { contentDescription = texto }) {
        drawRect(fondo)
        val total = (hasta - desde).coerceAtLeast(1).toFloat()
        for (t in tramos) {
            val x0 = (t.inicioMs - desde) / total * size.width
            val x1 = (t.finMs - desde) / total * size.width
            drawRect(Color(ColoresHablantes.color(t.hablante)), Offset(x0.coerceIn(0f, size.width), 0f),
                Size((x1 - x0).coerceAtLeast(1f).coerceAtMost(size.width), size.height))
        }
    }
}

@Composable
private fun FilaOpcion(o: OpcionLab, marcado: Boolean, alCambiar: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).toggleable(marcado, role = Role.Checkbox, onValueChange = alCambiar).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = marcado, onCheckedChange = null)
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(o.nombre, style = MaterialTheme.typography.bodyLarge)
            val detalle = o.modelo?.let { TextosModelo.detalle(it) } ?: o.detalle
            if (detalle.isNotBlank()) Text(detalle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

// ───────────────────────────── Laboratorio de resúmenes ─────────────────────────────

@HiltViewModel
class LabResumenesViewModel @Inject constructor(
    private val lab: LaboratorioResumenes,
    private val modelos: GestorModelos,
    private val gestion: GestionDao,
    private val transcripciones: TranscripcionDao,
    private val nube: GestorNube,
    private val global: EstadoGlobal,
) : ViewModel() {
    val estado = lab.estado

    /** Grabaciones con una transcripción terminada (el laboratorio resume su texto). */
    suspend fun grabaciones(): List<Audio> = gestion.recientes(100).filter { a ->
        transcripciones.observarActiva(a.id).first()?.let { !it.enCurso } == true
    }

    /** Modelos del móvil descargados y proveedores de nube con clave. */
    fun locales(): List<OpcionLab> = modelos.catalogo.llm.filter { modelos.instalado(it.id) }
        .map { OpcionLab(LaboratorioResumenes.LOCAL + it.id, it.nombre, modelo = it) }

    fun deNube(detalle: String): List<OpcionLab> {
        val ajustes = global.ajustes.value?.nube ?: com.vozclara.app.motores.nube.AjustesNube()
        if (ajustes.soloLocal) return emptyList()
        val configurados = nube.configurados(nube.claves.guardadas.value)
        // Cada modelo de cada proveedor configurado (p. ej. Gemini Flash y Flash-Lite), para compararlos entre sí.
        return SelectorResumen.ordenar(nube.catalogo, ajustes).filter { it.id in configurados }.flatMap { p ->
            (listOf(nube.modelo(p, ajustes)) + p.modelos).distinct().map { m ->
                val id = "${LaboratorioResumenes.NUBE}${p.id}/$m"
                OpcionLab(id, lab.nombre(id), detalle)
            }
        }
    }

    fun empezar(p: PeticionLabResumenes) = lab.empezar(p)
    fun parar() = lab.parar()
    fun valorar(i: Int, e: Int) = lab.valorar(i, e)
    fun registro(): String = lab.leerRegistro()
    fun borrarRegistro() = lab.borrarRegistro()
}

@Composable
internal fun LabResumenes(vm: LabResumenesViewModel = hiltViewModel()) {
    val estado by vm.estado.collectAsStateWithLifecycle()
    var grabaciones by remember { mutableStateOf<List<Audio>>(emptyList()) }
    LaunchedEffect(Unit) { grabaciones = vm.grabaciones() }
    val locales = remember { vm.locales() }
    val detalleNube = stringResource(R.string.labr_nube_detalle)
    val deNube = remember { vm.deNube(detalleNube) }
    var audioId by rememberSaveable { mutableStateOf<Long?>(null) }
    var minutos by rememberSaveable { mutableStateOf(10) }
    var tipo by rememberSaveable { mutableStateOf(TipoResumen.IDEAS) }
    var extension by rememberSaveable { mutableStateOf(ExtensionResumen.MEDIO) }
    var juez by rememberSaveable { mutableStateOf<String?>(null) }
    val elegidos = remember { mutableStateListOf<String>().apply { addAll(locales.map { it.id }) } }
    val audio = grabaciones.firstOrNull { it.id == audioId } ?: grabaciones.firstOrNull()
    val lista = rememberLazyListState()
    LaunchedEffect(estado.enCurso) {
        if (estado.enCurso) lista.animateScrollToItem((lista.layoutInfo.totalItemsCount - 2).coerceAtLeast(0))
    }
    LaunchedEffect(estado.resultados.size) {
        if (estado.resultados.isNotEmpty()) lista.animateScrollToItem((lista.layoutInfo.totalItemsCount - 2).coerceAtLeast(0))
    }
    Column(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxWidth().weight(1f), state = lista) {
            item {
                Text(stringResource(R.string.labr_desc), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp))
                Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (grabaciones.isEmpty()) Text(stringResource(R.string.labr_sin_grabaciones), color = MaterialTheme.colorScheme.error)
                    else CampoSelectorModelo(
                        stringResource(R.string.eval_grabacion),
                        grabaciones.map { OpcionModelo(it.id.toString(), it.nombre, Formato.duracion(it.duracionMs)) },
                        audio?.id?.toString(),
                    ) { id -> audioId = id?.toLongOrNull() }
                    Text(stringResource(R.string.labr_minutos), style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        LaboratorioResumenes.MINUTOS.forEach { m ->
                            FilterChip(selected = minutos == m, onClick = { minutos = m },
                                label = { Text(if (m == 0) stringResource(R.string.labr_entera) else stringResource(R.string.eval_minutos, m)) },
                                modifier = Modifier.heightIn(min = 48.dp))
                        }
                    }
                    Text(stringResource(R.string.labr_tipo), style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TipoResumen.entries.forEach { t ->
                            FilterChip(selected = tipo == t, onClick = { tipo = t }, label = { Text(stringResource(t.titulo)) }, modifier = Modifier.heightIn(min = 48.dp))
                        }
                    }
                    Text(stringResource(R.string.labr_extension), style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ExtensionResumen.entries.forEach { e ->
                            FilterChip(selected = extension == e, onClick = { extension = e }, label = { Text(stringResource(e.titulo)) },
                                modifier = Modifier.heightIn(min = 48.dp))
                        }
                    }
                }
                CabeceraEval(stringResource(R.string.labr_locales))
                if (locales.isEmpty()) Text(stringResource(R.string.labr_sin_locales), modifier = Modifier.padding(horizontal = 16.dp))
            }
            itemsIndexed(locales, key = { _, o -> "l_" + o.id }) { _, o -> FilaOpcion(o, o.id in elegidos) { if (it) elegidos += o.id else elegidos -= o.id } }
            item {
                CabeceraEval(stringResource(R.string.labr_nube))
                Text(stringResource(if (deNube.isEmpty()) R.string.labr_sin_nube else R.string.labr_nube_aviso), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp))
            }
            itemsIndexed(deNube, key = { _, o -> "n_" + o.id }) { _, o -> FilaOpcion(o, o.id in elegidos) { if (it) elegidos += o.id else elegidos -= o.id } }
            item {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    CampoSelectorModelo(
                        stringResource(R.string.labr_juez),
                        listOf(OpcionModelo(null, stringResource(R.string.labr_sin_juez))) + (locales + deNube).map { OpcionModelo(it.id, it.nombre, it.modelo?.let { m -> TextosModelo.detalle(m) } ?: it.detalle) },
                        juez,
                    ) { juez = it }
                    Text(stringResource(R.string.labr_juez_desc), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            item(key = "trozo") {
                if (estado.ventana.isNotEmpty()) Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    CabeceraEval(stringResource(R.string.eval_resultados))
                    Text(stringResource(R.string.eval_ventana, estado.ventana), style = MaterialTheme.typography.bodyMedium)
                    if (estado.terminos.isNotEmpty()) Text(stringResource(R.string.labr_terminos, estado.terminos.joinToString(", ")),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            itemsIndexed(estado.resultados, key = { i, r -> "r_${i}_${r.id}" }) { i, r -> TarjetaResumen(r, !estado.enCurso) { vm.valorar(i, it) } }
            item { RegistroLabUi(vm::registro, vm::borrarRegistro) }
        }
        BarraLab(
            estado.enCurso, estado.paso, estado.progreso, estado.error, estado.resultados.size,
            puedeEmpezar = audio != null && elegidos.isNotEmpty(),
            alEmpezar = { audio?.let { a -> vm.empezar(PeticionLabResumenes(a, minutos, elegidos.toList(), tipo, extension, juez)) } },
            alParar = vm::parar,
        )
    }
}

@Composable
private fun TarjetaResumen(r: ResultadoResumenLab, puedeValorar: Boolean, alValorar: (Int) -> Unit) {
    var abierta by rememberSaveable(r.id + r.texto.length) { mutableStateOf(false) }
    val l = LocalConfiguration.current.locales[0]
    Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(r.nombre, style = MaterialTheme.typography.titleMedium)
            if (r.detalle.isNotBlank()) Text(r.detalle, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            val partes = buildList {
                r.error?.let { add(stringResource(R.string.eval_error_motor, it)) }
                if (r.error == null) {
                    add(stringResource(R.string.eval_tiempo, "%.1f".format(l, r.segundos)))
                    add(stringResource(R.string.labr_llamadas, r.llamadas))
                    r.primerTextoS?.let { add(stringResource(R.string.labr_primer_texto, "%.1f".format(l, it))) }
                    if (r.fichasPorS > 0f) add(stringResource(R.string.labr_fichas, "%.1f".format(l, r.fichasPorS)))
                    add(stringResource(R.string.labr_palabras, r.palabras, r.objetivo))
                    r.cobertura?.let { add(stringResource(R.string.labr_cobertura, "%.0f".format(l, it * 100))) }
                    r.ajena?.let { add(stringResource(R.string.labr_ajena, "%.0f".format(l, it * 100))) }
                }
            }
            Text(partes.joinToString(" · "), style = MaterialTheme.typography.bodyMedium,
                color = if (r.error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
            if (r.notasJuez.isNotEmpty()) Text(
                stringResource(R.string.labr_notas_juez, androidx.compose.ui.platform.LocalContext.current.let { ctx ->
                    r.notasJuez.entries.joinToString(" · ") { (k, v) ->
                        ctx.getString(
                            when (k) {
                                "fidelidad" -> R.string.labr_nota_fidelidad
                                "cobertura" -> R.string.labr_nota_cobertura
                                "claridad" -> R.string.labr_nota_claridad
                                else -> R.string.labr_nota_global
                            }, v,
                        )
                    }
                }),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary,
            )
            if (r.comentarioJuez.isNotBlank()) Text(r.comentarioJuez, style = MaterialTheme.typography.bodySmall)
            if (r.ajenas.isNotEmpty()) Text(stringResource(R.string.labr_ajenas, r.ajenas.joinToString(", ")),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
            if (r.temperaturas.isNotBlank()) Text(r.temperaturas.removePrefix(" · "), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            // FlowRow: con letra grande, las cinco estrellas pasan a la línea siguiente en vez de cortarse.
            if (r.error == null) FlowRow(verticalArrangement = Arrangement.Center) {
                Text(stringResource(R.string.labr_tu_nota), style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.align(Alignment.CenterVertically))
                (1..5).forEach { n ->
                    IconButton(onClick = { alValorar(if (r.estrellas == n) 0 else n) }, enabled = puedeValorar, modifier = Modifier.size(48.dp)) {
                        Icon(if (n <= r.estrellas) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                            contentDescription = stringResource(R.string.labr_estrellas, n), tint = MaterialTheme.colorScheme.primary)
                    }
                }
            }
            if (r.error == null) TextButton(onClick = { abierta = !abierta }, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(if (abierta) R.string.eval_ocultar_texto else R.string.eval_ver_texto))
            }
            // Seleccionable: en el PC se puede copiar un trozo del resumen con el ratón.
            if (abierta) androidx.compose.foundation.text.selection.SelectionContainer {
                Text(r.texto.ifBlank { stringResource(R.string.labr_sin_texto) }, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}
