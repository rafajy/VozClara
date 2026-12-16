package com.vozclara.app.tratamiento

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Deselect
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.SlowMotionVideo
import androidx.compose.material.icons.rounded.Undo
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconToggleButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vozclara.app.R
import com.vozclara.app.comun.ModoUso
import com.vozclara.app.comun.ui.PantallaSinAudioActivo
import com.vozclara.app.datos.bd.OperacionTratamiento
import com.vozclara.app.reproductor.VersionAudio
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun PantallaTratamiento(alElegirAudio: () -> Unit, alGrabarImportar: () -> Unit, vm: TratamientoViewModel = hiltViewModel()) {
    PantallaSinAudioActivo(
        icono = Icons.Rounded.GraphicEq,
        texto = stringResource(R.string.vacio_tratar),
        alElegirAudio = alElegirAudio,
        alGrabarImportar = alGrabarImportar,
    ) { _ -> ContenidoTratar(vm) }
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_STOP) { vm.prePausar() }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ColumnScope.ContenidoTratar(vm: TratamientoViewModel) {
    val d = vm.datos.collectAsStateWithLifecycle().value ?: return
    val modo by vm.modo.collectAsStateWithLifecycle()
    val vista by vm.vista.collectAsStateWithLifecycle()
    val onda by vm.onda.collectAsStateWithLifecycle()
    val sel by vm.seleccion.collectAsStateWithLifecycle()
    // El cabezal y la posición de la pre-escucha se leen solo en la capa del cabezal (no recomponen la pantalla).
    val cabezalEstado = vm.cabezal.collectAsStateWithLifecycle()
    val prePosicion = vm.prePosicion.collectAsStateWithLifecycle()
    val pre by vm.pre.collectAsStateWithLifecycle()
    val preSonando by vm.preSonando.collectAsStateWithLifecycle()
    val resaltado by vm.resaltado.collectAsStateWithLifecycle()
    val aislar by vm.aislarVoz.collectAsStateWithLifecycle()
    val rep by vm.reproductor.collectAsStateWithLifecycle()
    val iman by vm.iman.collectAsStateWithLifecycle()
    val trabajo by vm.trabajo.collectAsStateWithLifecycle()
    val contexto = LocalContext.current
    val avisoSel = stringResource(R.string.tratar_aviso_seleccion)
    val avisoAnalisis = stringResource(R.string.tratar_aviso_analisis)
    val avisoDuracion = stringResource(R.string.tratar_aviso_duracion)
    val avisoPendiente = stringResource(R.string.tratar_aviso_pendiente)
    val recursos = androidx.compose.ui.platform.LocalResources.current
    LaunchedEffect(Unit) {
        vm.importados.collect { n -> Toast.makeText(contexto, recursos.getString(R.string.perfil_importados, n), Toast.LENGTH_LONG).show() }
    }
    LaunchedEffect(Unit) {
        vm.avisos.collect { a ->
            val t = when (a) {
                AvisoTratar.NECESITA_SELECCION -> avisoSel
                AvisoTratar.ANALISIS_FALLO -> avisoAnalisis
                AvisoTratar.CAMBIA_DURACION -> avisoDuracion
                AvisoTratar.PENDIENTE_DURACION -> avisoPendiente
                AvisoTratar.SIN_CAMBIOS -> return@collect
                AvisoTratar.PERFIL_GUARDADO -> recursos.getString(R.string.perfil_guardado)
                AvisoTratar.PERFIL_EXPORTADO -> recursos.getString(R.string.perfil_exportado)
                AvisoTratar.PERFIL_IMPORTAR_ERROR -> recursos.getString(R.string.perfil_importar_error)
                AvisoTratar.PREESCUCHA_ERROR -> recursos.getString(R.string.pre_error)
                AvisoTratar.PREESCUCHA_DURACION -> recursos.getString(R.string.pre_duracion)
            }
            Toast.makeText(contexto, t, Toast.LENGTH_LONG).show()
        }
    }
    val duracion = vm.duracionVista(d, vista)
    val vistaOnda = remember(d.audio.id) { VistaOnda(duracion) }
    val renderizando = trabajo?.activo == true

    // ── Todo desplazable: la onda no deja desplazar la página mientras se toca (consume sus gestos) ──
    LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp, 8.dp, 16.dp, 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item(key = "editor") { Column {
            if (d.version != null) {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(bottom = 4.dp)) {
                    listOf(VersionAudio.ORIGINAL to R.string.vista_original, VersionAudio.TRATADO to R.string.vista_tratado).forEachIndexed { i, (v, res) ->
                        SegmentedButton(
                            selected = vista == v, onClick = { vm.cambiarVista(v) },
                            shape = SegmentedButtonDefaults.itemShape(i, 2), label = { Text(stringResource(res)) },
                        )
                    }
                }
            }
            EditorOnda(
                onda = onda, duracionMs = duracion,
                cabezalMs = { pre?.let { it.ventana.first + prePosicion.value } ?: cabezalEstado.value },
                reproduciendo = if (pre != null) preSonando else rep?.reproduciendo == true,
                velocidad = rep?.velocidad ?: 1f, seleccion = sel, tratado = vista == VersionAudio.TRATADO,
                altura = if (modo == ModoUso.SIMPLE) 160.dp else 200.dp, iman = iman && modo == ModoUso.AVANZADO, vista = vistaOnda,
                alMoverCabezal = vm::moverCabezal, alCambiarSeleccion = vm::cambiarSeleccion, alSeleccionarTodo = vm::seleccionarTodo,
                resaltado = resaltado, ventana = pre?.ventana,
                alMoverVentana = if (pre != null && modo != ModoUso.SIMPLE) vm::preMoverVentana else null,
            )
            FilaSeleccion(sel, modo, duracion, vm)
            FilaControles(modo, if (pre != null) preSonando else rep?.reproduciendo == true, sel != null, vm)
            pre?.let { TarjetaPreEscucha(it, modo, vm) }
            if (renderizando) {
                val t = trabajo!!
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(t.etapa.ifBlank { stringResource(R.string.tratar_en_cola) }, style = MaterialTheme.typography.bodySmall)
                        LinearProgressIndicator(progress = { t.progreso.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                    }
                    TextButton(onClick = vm::cancelarRender) { Text(stringResource(R.string.cancelar)) }
                }
            } else if (trabajo?.estado == com.vozclara.app.datos.bd.Trabajo.ERROR) {
                com.vozclara.app.comun.ui.TarjetaError(
                    stringResource(R.string.tratar_error_render), trabajo?.error?.takeIf { it != stringResource(R.string.tratar_error_render) },
                    alReintentar = null, conDetalles = modo == ModoUso.AVANZADO,
                )
            }
        } }
        item { SelectorAmbito(vm, sel != null) }
        if (modo == ModoUso.SIMPLE) {
            item { TarjetaSimple(vm, d.operaciones.any { it.activa }, renderizando) }
        } else {
            item { TarjetaAnalisis(vm) }
            item(key = "perfiles") { TarjetaPerfiles(vm, renderizando) }
            if (modo == ModoUso.AVANZADO) item { TarjetaCadena(vm) }
            items(Herramienta.entries.filter { (modo == ModoUso.AVANZADO || !it.soloAvanzado) && (!it.laboratorio || aislar) }, key = { it.name }) { h ->
                TarjetaHerramienta(h, modo, vm)
            }
            if (modo == ModoUso.AVANZADO) item { TarjetaAjustesAvanzados(vm) }
            item(key = "registro") { TarjetaRegistro(d.operaciones, modo, vm) { BotonesDeshacer(vm, d.operaciones.any { it.activa }) } }
        }
    }
}

@Composable
private fun FilaSeleccion(sel: Pair<Long, Long>?, modo: ModoUso, duracion: Long, vm: TratamientoViewModel) {
    var editar by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        val texto = sel?.let {
            stringResource(R.string.sel_datos, tiempoDecimas(it.first), tiempoDecimas(it.second),
                String.format(Locale.getDefault(), "%.1f", (it.second - it.first) / 1000f))
        } ?: stringResource(R.string.sel_ninguna)
        Text(
            texto, style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.weight(1f).then(
                if (sel != null && modo != ModoUso.SIMPLE) Modifier.clickable(role = Role.Button) { editar = true }.heightIn(min = 48.dp).padding(vertical = 14.dp) else Modifier,
            ),
        )
        IconButton(onClick = vm::seleccionarTodo) { Icon(Icons.Rounded.SelectAll, stringResource(R.string.sel_todo)) }
        IconButton(onClick = vm::quitarSeleccion, enabled = sel != null) { Icon(Icons.Rounded.Deselect, stringResource(R.string.sel_quitar)) }
    }
    if (editar && sel != null) DialogoTiempos(sel, duracion, modo, vm) { editar = false }
}

/** Inicio y fin de la selección con ajuste fino (Medio: ±0,1 s; Avanzado también ±10 ms). */
@Composable
private fun DialogoTiempos(sel: Pair<Long, Long>, duracion: Long, modo: ModoUso, vm: TratamientoViewModel, alCerrar: () -> Unit) {
    var ini by remember { mutableLongStateOf(sel.first) }
    var fin by remember { mutableLongStateOf(sel.second) }
    val pasos = if (modo == ModoUso.AVANZADO) listOf(-100L, -10L, 10L, 100L) else listOf(-100L, 100L)
    var pulsaciones by remember { mutableIntStateOf(0) }
    AlertDialog(
        onDismissRequest = alCerrar,
        title = { Text(stringResource(R.string.sel_editar)) },
        text = {
            Column {
                listOf(R.string.sel_inicio to true, R.string.sel_fin to false).forEach { (res, esInicio) ->
                    val v = if (esInicio) ini else fin
                    Text(stringResource(res, tiempoMilis(v)), style = MaterialTheme.typography.titleSmall)
                    // Tiempo escrito a mano (pendiente de la fase 10); se aplica en cuanto se entiende.
                    var texto by remember(esInicio, pulsaciones) { mutableStateOf(tiempoMilis(v)) }
                    val leido = leerTiempo(texto)
                    androidx.compose.material3.OutlinedTextField(
                        value = texto,
                        onValueChange = { t ->
                            texto = t
                            leerTiempo(t)?.let { ms ->
                                if (esInicio) ini = ms.coerceIn(0, (fin - 50).coerceAtLeast(0)) else fin = ms.coerceIn(minOf(ini + 50, duracion), duracion)
                            }
                        },
                        singleLine = true,
                        isError = leido == null,
                        label = { Text(stringResource(R.string.sel_escribir)) },
                        supportingText = if (leido == null) ({ Text(stringResource(R.string.sel_tiempo_invalido)) }) else null,
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Text),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row {
                        pasos.forEach { p ->
                            TextButton(onClick = {
                                pulsaciones++
                                if (esInicio) ini = (ini + p).coerceIn(0, (fin - 50).coerceAtLeast(0)) else fin = (fin + p).coerceIn(minOf(ini + 50, duracion), duracion)
                            }) {
                                Text(stringResource(when (p) { -100L -> R.string.paso_menos_01; 100L -> R.string.paso_mas_01; -10L -> R.string.paso_menos_10; else -> R.string.paso_mas_10 }))
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { vm.cambiarSeleccion(ini, fin, true); alCerrar() }) { Text(stringResource(R.string.aceptar)) } },
        dismissButton = { TextButton(onClick = alCerrar) { Text(stringResource(R.string.cancelar)) } },
    )
}

@Composable
private fun FilaControles(modo: ModoUso, sonando: Boolean, haySel: Boolean, vm: TratamientoViewModel) {
    val bucle by vm.bucle.collectAsStateWithLifecycle()
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        IconButton(onClick = vm::irAlInicio) { Icon(Icons.Rounded.SkipPrevious, stringResource(if (haySel) R.string.ctrl_inicio_sel else R.string.ctrl_inicio)) }
        IconButton(onClick = vm::reproducirPausar) {
            Icon(if (sonando) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, stringResource(if (sonando) R.string.pausar else R.string.reproducir))
        }
        if (modo != ModoUso.SIMPLE) {
            OutlinedButton(onClick = vm::reproducirSeleccion, enabled = haySel) {
                Icon(Icons.Rounded.SlowMotionVideo, contentDescription = null)
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.ctrl_reproducir_sel))
            }
            FilledTonalIconToggleButton(checked = bucle, onCheckedChange = vm::cambiarBucle, enabled = haySel) {
                Icon(Icons.Rounded.Repeat, stringResource(R.string.ctrl_bucle))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SelectorAmbito(vm: TratamientoViewModel, haySel: Boolean) {
    val ambito by vm.ambito.collectAsStateWithLifecycle()
    Column {
        Text(stringResource(R.string.ambito_titulo), style = MaterialTheme.typography.labelLarge)
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            SegmentedButton(selected = ambito == Ambito.SELECCION, onClick = { vm.cambiarAmbito(Ambito.SELECCION) }, enabled = haySel,
                shape = SegmentedButtonDefaults.itemShape(0, 2), label = { Text(stringResource(R.string.ambito_seleccion)) })
            SegmentedButton(selected = ambito == Ambito.TODO, onClick = { vm.cambiarAmbito(Ambito.TODO) },
                shape = SegmentedButtonDefaults.itemShape(1, 2), label = { Text(stringResource(R.string.ambito_todo)) })
        }
    }
}

@Composable
private fun TarjetaSimple(vm: TratamientoViewModel, hayOps: Boolean, renderizando: Boolean) {
    val analisis by vm.analisis.collectAsStateWithLifecycle()
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = vm::mejorarAutomaticamente, enabled = !renderizando && analisis !is EstadoAnalisis.Analizando, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
                Icon(Icons.Rounded.AutoFixHigh, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.tratar_mejorar_auto))
            }
            Text(stringResource(R.string.tratar_mejorar_auto_d), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            BotonPreEscuchar(!renderizando && analisis !is EstadoAnalisis.Analizando) { vm.preEscucharAutomatico() }
            (analisis as? EstadoAnalisis.Analizando)?.let {
                Text(stringResource(R.string.analisis_analizando), style = MaterialTheme.typography.bodySmall)
                LinearProgressIndicator(progress = { it.progreso }, modifier = Modifier.fillMaxWidth())
            }
            BotonesDeshacer(vm, hayOps)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BotonesDeshacer(vm: TratamientoViewModel, hayOps: Boolean) {
    var confirmar by remember { mutableStateOf(false) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = vm::deshacerUltimo, enabled = hayOps) {
            Icon(Icons.Rounded.Undo, contentDescription = null); Spacer(Modifier.width(4.dp)); Text(stringResource(R.string.tratar_deshacer_ultimo))
        }
        OutlinedButton(onClick = { confirmar = true }, enabled = hayOps) {
            Icon(Icons.Rounded.Restore, contentDescription = null); Spacer(Modifier.width(4.dp)); Text(stringResource(R.string.tratar_restaurar))
        }
    }
    if (confirmar) {
        AlertDialog(
            onDismissRequest = { confirmar = false },
            title = { Text(stringResource(R.string.tratar_restaurar_titulo)) },
            text = { Text(stringResource(R.string.tratar_restaurar_texto)) },
            confirmButton = { TextButton(onClick = { vm.restaurarOriginal(); confirmar = false }) { Text(stringResource(R.string.tratar_restaurar)) } },
            dismissButton = { TextButton(onClick = { confirmar = false }) { Text(stringResource(R.string.cancelar)) } },
        )
    }
}

@Composable
private fun TarjetaAnalisis(vm: TratamientoViewModel) {
    val a by vm.analisis.collectAsStateWithLifecycle()
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.analisis_titulo), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                FilledTonalButton(onClick = { vm.analizar() }, enabled = a !is EstadoAnalisis.Analizando) { Text(stringResource(R.string.analisis_analizar)) }
            }
            when (val e = a) {
                EstadoAnalisis.Nada -> Text(stringResource(R.string.analisis_desc), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                is EstadoAnalisis.Analizando -> LinearProgressIndicator(progress = { e.progreso }, modifier = Modifier.fillMaxWidth())
                EstadoAnalisis.Error -> Text(stringResource(R.string.tratar_aviso_analisis), color = MaterialTheme.colorScheme.error)
                is EstadoAnalisis.Hecho -> {
                    val r = e.analisis
                    fun f(v: Float) = String.format(Locale.getDefault(), "%.1f", v)
                    Text(stringResource(R.string.analisis_volumen, if (r.lufs > -150) f(r.lufs) else "—", f(r.picoDb)))
                    Text(stringResource(R.string.analisis_ruido, f(r.ruidoDb), f(r.snrDb)))
                    Text(if (r.hayZumbido) stringResource(R.string.analisis_zumbido_si, r.zumbidoHz.roundToInt()) else stringResource(R.string.analisis_zumbido_no))
                    Text(stringResource(R.string.analisis_saturacion, f(r.saturacionPct), f(r.clicsPorMin)))
                    val consejo = AutoMejora.cadena(r).map { stringResource(it.herramienta.titulo) }.joinToString(" · ")
                    Text(stringResource(R.string.analisis_recomendado, consejo), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                    TextButton(onClick = vm::mejorarAutomaticamente) { Text(stringResource(R.string.analisis_aplicar_recomendado)) }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TarjetaHerramienta(h: Herramienta, modo: ModoUso, vm: TratamientoViewModel) {
    var abierta by rememberSaveable(h.name) { mutableStateOf(false) }
    var nivel by rememberSaveable(h.name) { mutableIntStateOf(h.nivelPorDefecto) }
    var valores by remember(h) { mutableStateOf(h.porDefecto) }
    val titulo = stringResource(h.titulo)
    val estadoAbierta = stringResource(if (abierta) R.string.desplegado else R.string.plegado)
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                Modifier.fillMaxWidth().clickable(role = Role.Button) { abierta = !abierta }.heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 8.dp)
                    .semantics { stateDescription = estadoAbierta },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(titulo, style = MaterialTheme.typography.titleSmall)
                    Text(stringResource(h.descripcion), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Icon(if (abierta) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, contentDescription = null)
            }
            if (!abierta) return@Column
            Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    h.niveles.forEachIndexed { i, n ->
                        FilterChip(selected = nivel == i, onClick = { nivel = i; valores = n.valores.copyOf() }, label = { Text(stringResource(n.etiqueta)) })
                    }
                }
                if (modo == ModoUso.AVANZADO || h.ajustesEnMedio) {
                    h.parametros.forEachIndexed { i, p ->
                        ControlParametro(p, valores.getOrElse(i) { p.min }) { v -> valores = valores.copyOf().also { it[i] = v }; nivel = -1 }
                    }
                }
                if (h.necesitaSeleccion) Text(stringResource(R.string.tratar_necesita_sel), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                val detalle = if (nivel in h.niveles.indices) stringResource(h.niveles[nivel].etiqueta) else stringResource(R.string.nivel_personalizado)
                var confirmar by remember { mutableStateOf(false) }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { if (h.cambiaDuracion) confirmar = true else vm.aplicar(h, valores.copyOf(), detalle) }) { Text(stringResource(R.string.tratar_aplicar)) }
                    if (!h.cambiaDuracion && !h.necesitaSeleccion) {
                        BotonPreEscuchar(true) { vm.preEscuchar(listOf(OperacionPendiente(0, h, valores.copyOf(), detalle))) }
                    }
                    if (modo == ModoUso.AVANZADO) OutlinedButton(onClick = { vm.anadirACadena(h, valores, detalle) }) { Text(stringResource(R.string.tratar_a_cadena)) }
                }
                if (confirmar) DialogoCambiaDuracion({ vm.aplicar(h, valores.copyOf(), detalle) }) { confirmar = false }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ControlParametro(p: Parametro, valor: Float, alCambiar: (Float) -> Unit) {
    val etiqueta = if (p.banda > 0) stringResource(R.string.p_de_banda, p.banda, stringResource(p.etiqueta)) else stringResource(p.etiqueta)
    if (p.opciones.isNotEmpty()) {
        Text(etiqueta, style = MaterialTheme.typography.labelMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            p.opciones.forEachIndexed { i, res ->
                FilterChip(selected = valor.roundToInt() == i, onClick = { alCambiar(i.toFloat()) }, label = { Text(stringResource(res)) })
            }
        }
        return
    }
    val texto = formatoValor(valor, p.paso) + if (p.unidad != 0) " " + stringResource(p.unidad) else ""
    Text(stringResource(R.string.parametro_valor, etiqueta, texto), style = MaterialTheme.typography.labelMedium)
    val pasos = ((p.max - p.min) / p.paso).roundToInt() - 1
    Slider(
        value = valor.coerceIn(p.min, p.max), onValueChange = { v -> alCambiar((((v - p.min) / p.paso).roundToInt() * p.paso + p.min).coerceIn(p.min, p.max)) },
        valueRange = p.min..p.max, steps = if (pasos in 1..200) pasos else 0,
        modifier = Modifier.semantics { contentDescription = etiqueta; stateDescription = texto },
    )
}

private fun formatoValor(v: Float, paso: Float): String =
    if (paso >= 1f) v.roundToInt().toString() else String.format(Locale.getDefault(), if (paso >= 0.1f) "%.1f" else "%.2f", v)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TarjetaCadena(vm: TratamientoViewModel) {
    val cadena by vm.cadena.collectAsStateWithLifecycle()
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.cadena_titulo), style = MaterialTheme.typography.titleMedium)
            if (cadena.isEmpty()) Text(stringResource(R.string.cadena_vacia), style = MaterialTheme.typography.bodySmall)
            cadena.forEachIndexed { i, p ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${i + 1}. " + stringResource(p.herramienta.titulo) + " · " + p.detalle, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    IconButton(onClick = { vm.moverEnCadena(p.clave, -1) }, enabled = i > 0) { Icon(Icons.Rounded.ArrowUpward, stringResource(R.string.cadena_subir)) }
                    IconButton(onClick = { vm.moverEnCadena(p.clave, 1) }, enabled = i < cadena.size - 1) { Icon(Icons.Rounded.ArrowDownward, stringResource(R.string.cadena_bajar)) }
                    IconButton(onClick = { vm.quitarDeCadena(p.clave) }) { Icon(Icons.Rounded.Close, stringResource(R.string.cadena_quitar)) }
                }
            }
            var confirmar by remember { mutableStateOf(false) }
            var guardar by remember { mutableStateOf(false) }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { if (cadena.any { it.herramienta.cambiaDuracion }) confirmar = true else vm.aplicarCadena() }, enabled = cadena.isNotEmpty()) {
                    Text(stringResource(R.string.cadena_aplicar))
                }
                BotonPreEscuchar(cadena.isNotEmpty()) { vm.preEscucharCadena() }
                OutlinedButton(onClick = { guardar = true }, enabled = cadena.any { !it.herramienta.necesitaSeleccion }) { Text(stringResource(R.string.cadena_guardar_perfil)) }
            }
            if (confirmar) DialogoCambiaDuracion(vm::aplicarCadena) { confirmar = false }
            if (guardar) DialogoNombre(stringResource(R.string.perfil_guardar_titulo), "", alCerrar = { guardar = false }) { n -> vm.guardarPerfil(n, vm.pasosDeLaCadena()) }
        }
    }
}

@Composable
private fun TarjetaAjustesAvanzados(vm: TratamientoViewModel) {
    val fundido by vm.fundidoMs.collectAsStateWithLifecycle()
    val iman by vm.iman.collectAsStateWithLifecycle()
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.padding(16.dp)) {
            val texto = stringResource(R.string.avanzado_fundido, fundido)
            Text(texto, style = MaterialTheme.typography.labelMedium)
            Slider(value = fundido.toFloat(), onValueChange = { vm.cambiarFundido(it.roundToInt()) }, valueRange = 5f..200f,
                modifier = Modifier.semantics { contentDescription = texto })
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Switch) { vm.cambiarIman(!iman) }, verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.avanzado_iman))
                    Text(stringResource(R.string.avanzado_iman_d), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = iman, onCheckedChange = null)
            }
        }
    }
}
