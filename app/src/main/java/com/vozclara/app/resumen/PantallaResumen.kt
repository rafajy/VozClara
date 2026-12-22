package com.vozclara.app.resumen

import androidx.compose.ui.semantics.contentDescription

import kotlin.math.roundToInt

import android.content.ClipData
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Article
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.QuestionAnswer
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Summarize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vozclara.app.R
import com.vozclara.app.comun.Formato
import com.vozclara.app.comun.ModoUso
import com.vozclara.app.comun.ui.AccionVacio
import com.vozclara.app.comun.ui.EstadoVacio
import com.vozclara.app.comun.ui.LocalAvisos
import com.vozclara.app.comun.ui.PantallaSinAudioActivo
import com.vozclara.app.datos.bd.Resumen
import com.vozclara.app.datos.bd.Trabajo
import com.vozclara.app.exportar.FormatoExport
import com.vozclara.app.motores.asr.MotivoSinNube
import com.vozclara.app.motores.nube.Proveedor
import kotlinx.coroutines.launch

@Composable
fun PantallaResumen(
    alElegirAudio: () -> Unit,
    alGrabarImportar: () -> Unit,
    alTranscribir: () -> Unit = {},
    alAjustesResumen: () -> Unit = {},
    alPreguntar: () -> Unit = {},
) {
    PantallaSinAudioActivo(
        icono = Icons.Rounded.Summarize,
        texto = stringResource(R.string.vacio_resumir),
        alElegirAudio = alElegirAudio,
        alGrabarImportar = alGrabarImportar,
    ) { _ -> ContenidoResumen(hiltViewModel(), alTranscribir, alAjustesResumen, alPreguntar) }
}

private sealed interface DialogoResumen {
    data class Editar(val r: Resumen) : DialogoResumen
    data class Exportar(val r: Resumen) : DialogoResumen
    data class Borrar(val r: Resumen) : DialogoResumen
    /** [regenerar] != null: el aviso se pidió al regenerar ese resumen. */
    data class Privacidad(val p: Proveedor, val regenerar: Resumen? = null) : DialogoResumen
    data class RegenerarEditado(val r: Resumen) : DialogoResumen
    data object Historial : DialogoResumen
    /** [editar] != null: se edita esa plantilla propia; si no, se guarda una nueva con las opciones actuales. */
    data class GuardarPlantilla(val editar: PlantillaPropia? = null) : DialogoResumen
    data class BorrarPlantilla(val p: PlantillaPropia) : DialogoResumen
}

@Composable
private fun ColumnScope.ContenidoResumen(vm: ResumenViewModel, alTranscribir: () -> Unit, alAjustes: () -> Unit, alPreguntar: () -> Unit) {
    val estado by vm.estado.collectAsStateWithLifecycle()
    val e = estado ?: return
    val modo by vm.modo.collectAsStateWithLifecycle()
    val a by vm.ajustes.collectAsStateWithLifecycle()
    vm.version.collectAsStateWithLifecycle().value
    val avisos = LocalAvisos.current
    val mensaje by vm.mensaje.collectAsStateWithLifecycle()
    mensaje?.let { m -> LaunchedEffect(m) { avisos.mostrar(m); vm.mensajeVisto() } }
    if (e.transcripcion == null && e.lotes.isEmpty()) {
        EstadoVacio(
            icono = Icons.AutoMirrored.Rounded.Article,
            titulo = stringResource(R.string.resumen_sin_texto),
            texto = stringResource(R.string.resumen_sin_texto_desc),
            modifier = Modifier.weight(1f),
            acciones = listOf(AccionVacio(stringResource(R.string.accion_transcribir), alTranscribir)),
        )
        return
    }
    var loteElegido by rememberSaveable(e.audio.id) { mutableStateOf<Long?>(null) }
    var dialogo by remember { mutableStateOf<DialogoResumen?>(null) }
    val lote = e.lotes.firstOrNull { it.first().lote == loteElegido } ?: e.lotes.firstOrNull()
    // Al pedir un lote nuevo, se muestra ese (rememberSaveable: girar la pantalla no pisa el elegido en el historial).
    val ultimoLote = e.lotes.firstOrNull()?.first()?.lote
    var ultimoVisto by rememberSaveable(e.audio.id) { mutableStateOf<Long?>(null) }
    LaunchedEffect(ultimoLote) { if (ultimoLote != ultimoVisto) { ultimoVisto = ultimoLote; loteElegido = ultimoLote } }
    // Antes de enviar a la nube: un aviso por cada proveedor de la cadena que entrena con los datos y no se aceptó.
    fun enviar(el: EleccionResumen, regenerar: Resumen?) {
        val p = vm.avisoPendiente(el)
        dialogo = when {
            p != null -> DialogoResumen.Privacidad(p, regenerar)
            regenerar != null -> { vm.regenerar(regenerar); null }
            else -> { vm.resumir(el); null }
        }
    }
    val alRegenerar: (Resumen) -> Unit = { r -> if (r.editado) dialogo = DialogoResumen.RegenerarEditado(r) else enviar(vm.eleccion(), r) }

    LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
        item(key = "form") {
            FormularioResumen(vm, modo, a, e, alAjustes, alPedir = { el -> enviar(el, null) }, alDialogo = { dialogo = it }, alPreguntar = alPreguntar)
        }
        if (lote != null) {
            item(key = "lote") { Lote(vm, lote, e.trabajos, modo, alDialogo = { dialogo = it }, alRegenerar = alRegenerar) }
        }
        if (e.lotes.size > 1) {
            item(key = "historial") {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.resumen_historial)) },
                    supportingContent = { Text(stringResource(R.string.resumen_historial_desc, e.lotes.size)) },
                    leadingContent = { Icon(Icons.Rounded.History, null) },
                    modifier = Modifier.clickable { dialogo = DialogoResumen.Historial },
                )
            }
        }
    }

    when (val d = dialogo) {
        is DialogoResumen.Editar -> DialogoEditar(d.r, alGuardar = { vm.editar(d.r, it); dialogo = null }, alCerrar = { dialogo = null })
        is DialogoResumen.Exportar -> DialogoExportar(vm, d.r) { dialogo = null }
        is DialogoResumen.Borrar -> AlertDialog(
            onDismissRequest = { dialogo = null },
            title = { Text(stringResource(R.string.resumen_borrar_titulo)) },
            text = { Text(stringResource(R.string.resumen_borrar_desc)) },
            confirmButton = { TextButton(onClick = { vm.borrar(d.r); dialogo = null }) { Text(stringResource(R.string.borrar)) } },
            dismissButton = { TextButton(onClick = { dialogo = null }) { Text(stringResource(R.string.cancelar)) } },
        )
        is DialogoResumen.Privacidad -> AlertDialog(
            onDismissRequest = { dialogo = null },
            title = { Text(stringResource(R.string.resumen_privacidad_titulo, d.p.nombre)) },
            text = { Text(stringResource(if (d.p.entrenaConDatos) R.string.resumen_privacidad_desc else R.string.privacidad_aviso_envio_texto, d.p.nombre)) },
            confirmButton = {
                TextButton(onClick = { vm.aceptarAviso(d.p); enviar(vm.eleccion(), d.regenerar) }) { Text(stringResource(R.string.resumen_privacidad_aceptar)) }
            },
            dismissButton = { TextButton(onClick = { dialogo = null }) { Text(stringResource(R.string.cancelar)) } },
        )
        is DialogoResumen.RegenerarEditado -> AlertDialog(
            onDismissRequest = { dialogo = null },
            title = { Text(stringResource(R.string.resumen_regenerar_editado_titulo)) },
            text = { Text(stringResource(R.string.resumen_regenerar_editado_desc)) },
            confirmButton = { TextButton(onClick = { enviar(vm.eleccion(), d.r) }) { Text(stringResource(R.string.resumen_regenerar)) } },
            dismissButton = { TextButton(onClick = { dialogo = null }) { Text(stringResource(R.string.cancelar)) } },
        )
        DialogoResumen.Historial -> AlertDialog(
            onDismissRequest = { dialogo = null },
            title = { Text(stringResource(R.string.resumen_historial)) },
            text = {
                LazyColumn {
                    items(e.lotes, key = { it.first().lote }) { l ->
                        ListItem(
                            headlineContent = { Text(Formato.fecha(l.first().creadoEn)) },
                            supportingContent = { Text(l.joinToString(" · ") { r -> stringTipo(vm, r) }) },
                            modifier = Modifier.clickable { loteElegido = l.first().lote; dialogo = null },
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { dialogo = null }) { Text(stringResource(R.string.cerrar)) } },
        )
        is DialogoResumen.GuardarPlantilla -> DialogoGuardarPlantilla(d.editar, alGuardar = { nombre, instrucciones ->
            vm.guardarPlantilla(d.editar, nombre, instrucciones)
            dialogo = null
        }, alCerrar = { dialogo = null })
        is DialogoResumen.BorrarPlantilla -> AlertDialog(
            onDismissRequest = { dialogo = null },
            title = { Text(stringResource(R.string.resumen_plantilla_borrar_titulo, d.p.nombre)) },
            text = { Text(stringResource(R.string.resumen_plantilla_borrar_desc)) },
            confirmButton = { TextButton(onClick = { vm.borrarPlantilla(d.p); dialogo = null }) { Text(stringResource(R.string.borrar)) } },
            dismissButton = { TextButton(onClick = { dialogo = null }) { Text(stringResource(R.string.cancelar)) } },
        )
        null -> Unit
    }
}

private fun stringTipo(vm: ResumenViewModel, r: Resumen): String = vm.titulo(r).substringAfterLast(" · ")

/** Formulario: en Simple solo «Resumir»; en Medio y Avanzado todas las opciones (E §7). */
@Composable
private fun FormularioResumen(
    vm: ResumenViewModel, modo: ModoUso, a: AjustesResumen, e: EstadoResumen, alAjustes: () -> Unit,
    alPedir: (EleccionResumen) -> Unit, alDialogo: (DialogoResumen) -> Unit, alPreguntar: () -> Unit,
) {
    val medio = modo != ModoUso.SIMPLE
    val avanzado = modo == ModoUso.AVANZADO
    Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.resumen_nuevo), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            if (!medio) Text(stringResource(R.string.resumen_simple_desc), style = MaterialTheme.typography.bodyMedium)
            if (medio) {
                Titulo(R.string.resumen_plantilla)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    vm.plantillas.forEach { id ->
                        FilterChip(selected = a.plantilla == id, onClick = { vm.cambiar { it.copy(plantilla = id) } }, label = { Text(stringResource(nombrePlantilla(id))) })
                    }
                    a.plantillasPropias.forEach { p ->
                        FilterChip(selected = a.plantilla == p.id, onClick = {
                            vm.cambiar { it.copy(plantilla = p.id, tipos = listOf(p.tipo), extension = p.extension, instrucciones = p.instrucciones) }
                        }, label = { Text(p.nombre) })
                    }
                }
                // Plantillas propias desde Medio: guardar las opciones actuales, editar o borrar la elegida.
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val propia = a.plantillasPropias.firstOrNull { it.id == a.plantilla }
                    TextButton(onClick = { alDialogo(DialogoResumen.GuardarPlantilla()) }, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.resumen_guardar_plantilla))
                    }
                    if (propia != null) {
                        TextButton(onClick = { alDialogo(DialogoResumen.GuardarPlantilla(propia)) }, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text(stringResource(R.string.resumen_plantilla_editar))
                        }
                        TextButton(onClick = { alDialogo(DialogoResumen.BorrarPlantilla(propia)) }, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text(stringResource(R.string.resumen_plantilla_borrar))
                        }
                    }
                }
                Titulo(R.string.resumen_extension)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ExtensionResumen.entries.forEach { x ->
                        FilterChip(selected = a.extension == x.name, onClick = { vm.cambiar { it.copy(extension = x.name) } }, label = { Text(stringResource(x.titulo)) })
                    }
                }
                Titulo(R.string.resumen_tipos)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TipoResumen.entries.forEach { t ->
                        val sel = t.name in a.tipos
                        FilterChip(selected = sel, onClick = {
                            vm.cambiar { x -> x.copy(tipos = if (sel) (x.tipos - t.name).ifEmpty { listOf(t.name) } else x.tipos + t.name) }
                        }, label = { Text(stringResource(t.titulo)) })
                    }
                }
                Titulo(R.string.resumen_elementos)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ElementoResumen.entries.forEach { el ->
                        val sel = el.name in a.elementos
                        FilterChip(selected = sel, onClick = {
                            vm.cambiar { x -> x.copy(elementos = if (sel) x.elementos - el.name else x.elementos + el.name) }
                        }, label = { Text(stringResource(el.titulo)) })
                    }
                }
                var instr by rememberSaveable(a.plantilla) { mutableStateOf(a.instrucciones) }
                OutlinedTextField(
                    value = instr, onValueChange = { instr = it; vm.cambiar { x -> x.copy(instrucciones = it) } },
                    label = { Text(stringResource(R.string.resumen_instrucciones)) },
                    placeholder = { Text(stringResource(R.string.resumen_instrucciones_ej)) },
                    modifier = Modifier.fillMaxWidth(), minLines = 2,
                )
                Titulo(R.string.resumen_motor)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MotorResumenElegido.entries.forEach { m ->
                        FilterChip(selected = a.motor == m.name, onClick = { vm.cambiar { it.copy(motor = m.name) } }, label = { Text(stringResource(m.titulo)) })
                    }
                }
            }
            if (avanzado) OpcionesAvanzadas(vm, a, e)
            val el = remember(a, modo, e) { vm.eleccion() }
            Motor(vm, el, alAjustes)
            val n = vm.tiposElegidos().size
            Button(
                onClick = { alPedir(el) },
                enabled = e.transcripcion != null && (el is EleccionResumen.Local || el is EleccionResumen.Nube),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) {
                Icon(Icons.Rounded.Summarize, null); Spacer(Modifier.width(8.dp))
                Text(if (n > 1) stringResource(R.string.resumen_boton_varios, n) else stringResource(R.string.resumen_boton))
            }
            // Chat con el audio (E §9.1).
            OutlinedButton(onClick = alPreguntar, enabled = e.transcripcion != null, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Icon(Icons.Rounded.QuestionAnswer, null); Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.chat_preguntar_audio))
            }
        }
    }
}

@Composable
private fun Titulo(res: Int) {
    Text(stringResource(res), style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 4.dp))
}

fun nombrePlantilla(id: String): Int = when (id) {
    "reunion" -> R.string.resumen_pl_reunion
    "clase" -> R.string.resumen_pl_clase
    "entrevista" -> R.string.resumen_pl_entrevista
    "llamada" -> R.string.resumen_pl_llamada
    "podcast" -> R.string.resumen_pl_podcast
    "nota" -> R.string.resumen_pl_nota
    "ideas" -> R.string.resumen_pl_ideas
    else -> R.string.resumen_pl_auto
}

/** Qué motor se usará, o por qué no se puede resumir (con el botón para arreglarlo). */
@Composable
private fun Motor(vm: ResumenViewModel, el: EleccionResumen, alAjustes: () -> Unit) {
    val (texto, accion) = when (el) {
        is EleccionResumen.Local, is EleccionResumen.Nube -> vm.descripcionMotor(el) to null
        is EleccionResumen.FaltaModelo -> stringResource(R.string.resumen_falta_modelo) to R.string.resumen_ir_ajustes
        is EleccionResumen.NubeNoDisponible -> stringResource(
            when (el.motivo) {
                MotivoSinNube.SIN_CLAVES -> R.string.resumen_nube_sin_claves
                MotivoSinNube.AGOTADOS -> R.string.resumen_nube_agotados
                MotivoSinNube.SOLO_LOCAL -> R.string.resumen_nube_solo_local
                MotivoSinNube.SIN_RED -> R.string.resumen_nube_sin_red
            },
        ) to R.string.resumen_ir_ajustes
    }
    val problema = accion != null
    Surface(
        color = if (problema) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceVariant,
        shape = MaterialTheme.shapes.small, modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(12.dp).semantics { liveRegion = LiveRegionMode.Polite }) {
            Text(texto, style = MaterialTheme.typography.bodyMedium,
                color = if (problema) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurfaceVariant)
            if (accion != null) TextButton(onClick = alAjustes, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(accion)) }
            // Aviso permanente (E §7): servicios de la cadena que pueden usar el texto para entrenar.
            vm.queEntrenan(el).takeIf { it.isNotEmpty() }?.let { nombres ->
                Text(stringResource(R.string.resumen_aviso_entrena, nombres.joinToString(", ")), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun OpcionesAvanzadas(vm: ResumenViewModel, a: AjustesResumen, e: EstadoResumen) {
    HorizontalDivider(Modifier.padding(vertical = 4.dp))
    when (a.motor) {
        MotorResumenElegido.NUBE.name -> {
            val provs = vm.proveedores()
            if (provs.isNotEmpty()) {
                // Corrección 11: campos con hoja en vez de filas de chips.
                com.vozclara.app.comun.CampoSelectorModelo(
                    stringResource(R.string.resumen_proveedor),
                    listOf(com.vozclara.app.comun.OpcionModelo(null, stringResource(R.string.resumen_motor_auto))) +
                        provs.map { com.vozclara.app.comun.OpcionModelo(it.id, it.nombre) },
                    a.proveedor, modifier = Modifier.padding(vertical = 4.dp),
                ) { id -> vm.cambiar { it.copy(proveedor = id) } }
                provs.firstOrNull { it.id == a.proveedor }?.let { p ->
                    com.vozclara.app.comun.CampoSelectorModelo(
                        stringResource(R.string.resumen_modelo),
                        p.modelos.map { com.vozclara.app.comun.OpcionModelo(it, it) },
                        vm.modeloElegido(p), modifier = Modifier.padding(vertical = 4.dp),
                    ) { m -> if (m != null) vm.elegirModeloNube(p, m) }
                }
            }
        }
        else -> {
            val contexto = androidx.compose.ui.platform.LocalContext.current
            com.vozclara.app.comun.CampoSelectorModelo(
                stringResource(R.string.resumen_modelo_local),
                vm.modelosLocales.map { m ->
                    com.vozclara.app.comun.OpcionModelo(m.id, m.nombre, com.vozclara.app.comun.Formato.tamano(contexto, m.bytes), disponible = vm.instalado(m.id))
                },
                a.modeloLocal ?: vm.modelosLocales.firstOrNull { it.predeterminado }?.id, modifier = Modifier.padding(vertical = 4.dp),
            ) { id -> if (id != null && vm.instalado(id)) vm.cambiar { it.copy(modeloLocal = id) } }
        }
    }
    Titulo(R.string.resumen_temperatura)
    Row(verticalAlignment = Alignment.CenterVertically) {
        FilterChip(selected = a.temperatura == null, onClick = { vm.cambiar { it.copy(temperatura = if (it.temperatura == null) 0.3f else null) } },
            label = { Text(stringResource(R.string.resumen_motor_auto)) })
        Spacer(Modifier.width(8.dp))
        // Se guarda al soltar (no en cada movimiento).
        var temp by remember(a.temperatura) { mutableFloatStateOf(a.temperatura ?: 0.3f) }
        val etiquetaTemp = stringResource(R.string.resumen_temperatura)
        Slider(
            value = temp, onValueChange = { temp = (it * 20).roundToInt() / 20f },
            onValueChangeFinished = { vm.cambiar { it.copy(temperatura = temp) } },
            valueRange = 0f..1f, enabled = a.temperatura != null,
            modifier = Modifier.weight(1f).semantics { contentDescription = etiquetaTemp },
        )
        Text("%.2f".format(temp), modifier = Modifier.padding(start = 8.dp))
    }
    Titulo(R.string.resumen_trozo)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(0, 2_000, 4_000, 8_000, 16_000, 32_000).forEach { t ->
            FilterChip(selected = a.tokensTrozo == t, onClick = { vm.cambiar { it.copy(tokensTrozo = t) } },
                label = { Text(if (t == 0) stringResource(R.string.resumen_motor_auto) else stringResource(R.string.resumen_tokens, Formato.miles(t.toLong()))) })
        }
    }
    var sistema by rememberSaveable { mutableStateOf(a.promptSistema) }
    OutlinedTextField(
        value = sistema, onValueChange = { sistema = it; vm.cambiar { x -> x.copy(promptSistema = it) } },
        label = { Text(stringResource(R.string.resumen_prompt_sistema)) },
        placeholder = { Text(stringResource(R.string.resumen_prompt_sistema_ej)) },
        modifier = Modifier.fillMaxWidth(), minLines = 2,
    )
    e.transcripcion?.let { t ->
        LaunchedEffect(t.id) { vm.prepararEstimacion(t) }
        vm.estimar(t)?.takeIf { it.tokens > 0 }?.let { est ->
            Text(
                stringResource(R.string.resumen_estimacion, Formato.miles(est.tokens.toLong()), est.partes) + (est.cupo?.let { "\n$it" } ?: ""),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Pestañas de un lote (un resumen por tipo pedido a la vez). */
@Composable
private fun Lote(
    vm: ResumenViewModel, lote: List<Resumen>, trabajos: Map<String, Trabajo>, modo: ModoUso,
    alDialogo: (DialogoResumen) -> Unit, alRegenerar: (Resumen) -> Unit,
) {
    var pestana by rememberSaveable(lote.first().lote) { mutableIntStateOf(0) }
    val actual = lote.getOrNull(pestana) ?: lote.first()
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        if (lote.size > 1) {
            PrimaryScrollableTabRow(selectedTabIndex = lote.indexOf(actual).coerceAtLeast(0), edgePadding = 16.dp) {
                lote.forEachIndexed { i, r ->
                    Tab(selected = r.id == actual.id, onClick = { pestana = i }, text = { Text(stringResource(TipoResumen.de(r.tipo).titulo)) })
                }
            }
        } else {
            Text(stringResource(TipoResumen.de(actual.tipo).titulo), style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 16.dp).semantics { heading() })
        }
        VistaResumen(vm, actual, actual.trabajoId?.let { trabajos[it] }, modo, alDialogo, alRegenerar)
    }
}

@Composable
private fun VistaResumen(
    vm: ResumenViewModel, r: Resumen, t: Trabajo?, modo: ModoUso, alDialogo: (DialogoResumen) -> Unit, alRegenerar: (Resumen) -> Unit,
) {
    val contexto = LocalContext.current
    val recursos = LocalResources.current
    val portapapeles = LocalClipboard.current
    val alcance = rememberCoroutineScope()
    val avisos = LocalAvisos.current
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when (r.estado) {
            Resumen.EN_CURSO -> {
                Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
                    Text(t?.etapa?.takeIf { it.isNotBlank() } ?: stringResource(R.string.resumen_en_cola), style = MaterialTheme.typography.bodyMedium)
                    if (t != null && t.estado == Trabajo.EN_CURSO && t.progreso > 0f) LinearProgressIndicator(progress = { t.progreso }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
                    else LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 4.dp))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { vm.cancelar(r) }, modifier = Modifier.heightIn(min = 48.dp)) {
                        Icon(Icons.Rounded.Close, null); Spacer(Modifier.width(8.dp)); Text(stringResource(R.string.cancelar))
                    }
                    // Por si el trabajo se perdió (cierre del proceso): siempre se puede quitar.
                    OutlinedButton(onClick = { alDialogo(DialogoResumen.Borrar(r)) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.borrar)) }
                }
                if (r.contenidoMd.isNotBlank()) Markdown(r.contenidoMd, vm::saltar)
            }
            Resumen.ERROR, Resumen.CANCELADO -> {
                Text(
                    if (r.estado == Resumen.ERROR) r.error ?: stringResource(R.string.resumen_error_generico) else stringResource(R.string.resumen_cancelado),
                    color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { alRegenerar(r) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.resumen_reintentar)) }
                    OutlinedButton(onClick = { alDialogo(DialogoResumen.Borrar(r)) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.borrar)) }
                }
            }
            else -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = {
                        alcance.launch {
                            portapapeles.setClipEntry(ClipEntry(ClipData.newPlainText(recursos.getString(R.string.app_name), textoPlano(r.contenidoMd))))
                            avisos.mostrar(recursos.getString(R.string.texto_copiado))
                        }
                    }) { Icon(Icons.Rounded.ContentCopy, stringResource(R.string.copiar)) }
                    IconButton(onClick = {
                        val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, textoPlano(r.contenidoMd))
                        contexto.startActivity(Intent.createChooser(i, null))
                    }) { Icon(Icons.Rounded.Share, stringResource(R.string.compartir)) }
                    IconButton(onClick = { alDialogo(DialogoResumen.Exportar(r)) }) { Icon(Icons.Rounded.FileDownload, stringResource(R.string.exportar)) }
                    IconButton(onClick = { alDialogo(DialogoResumen.Editar(r)) }) { Icon(Icons.Rounded.Edit, stringResource(R.string.resumen_editar)) }
                    IconButton(onClick = { alRegenerar(r) }) { Icon(Icons.Rounded.Refresh, stringResource(R.string.resumen_regenerar)) }
                    IconButton(onClick = { alDialogo(DialogoResumen.Borrar(r)) }) { Icon(Icons.Rounded.Delete, stringResource(R.string.borrar)) }
                }
                Markdown(r.contenidoMd, vm::saltar)
                val origen = listOfNotNull(
                    vm.nombreMotor(r).takeIf { it.isNotBlank() },
                    Formato.fecha(r.creadoEn),
                    r.duracionProcesoMs.takeIf { it > 0 && modo != ModoUso.SIMPLE }?.let { Formato.duracion(it) },
                    stringResource(R.string.resumen_editado).takeIf { r.editado },
                ).joinToString(" · ")
                Text(origen, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

private fun textoPlano(md: String): String = MarkdownResumen.bloques(md).joinToString("\n") { it.textoPlano() }

/** Markdown con títulos, viñetas, negrita y marcas de tiempo tocables (saltan a ese instante del audio). */
@Composable
fun Markdown(md: String, alMarca: (Long) -> Unit) {
    val bloques = remember(md) { MarkdownResumen.bloques(md) }
    val enlace = MaterialTheme.colorScheme.primary
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        bloques.forEach { b ->
            val texto = remember(b, enlace) { MarkdownResumen.anotado(b.texto, enlace, alMarca) }
            when (b.tipo) {
                BloqueMd.Tipo.TITULO -> Text(
                    texto,
                    style = when (b.nivel) { 1 -> MaterialTheme.typography.titleLarge; 2 -> MaterialTheme.typography.titleMedium; else -> MaterialTheme.typography.titleSmall },
                    fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 6.dp).semantics { heading() },
                )
                BloqueMd.Tipo.VINETA, BloqueMd.Tipo.NUMERO -> Row(Modifier.padding(start = (b.nivel * 16).dp)) {
                    Text(if (b.tipo == BloqueMd.Tipo.VINETA) "•" else b.numero, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.width(24.dp))
                    Text(texto, style = MaterialTheme.typography.bodyLarge)
                }
                BloqueMd.Tipo.CITA -> Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = MaterialTheme.shapes.small) {
                    Text(texto, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(8.dp))
                }
                BloqueMd.Tipo.SEPARADOR -> HorizontalDivider()
                BloqueMd.Tipo.PARRAFO -> Text(texto, style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}

@Composable
private fun DialogoEditar(r: Resumen, alGuardar: (String) -> Unit, alCerrar: () -> Unit) {
    var texto by rememberSaveable(r.id) { mutableStateOf(r.contenidoMd) }
    Dialog(onDismissRequest = alCerrar, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = alCerrar) { Icon(Icons.Rounded.Close, stringResource(R.string.cerrar)) }
                    Text(stringResource(R.string.resumen_editar), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    TextButton(onClick = { alGuardar(texto) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.guardar)) }
                }
                OutlinedTextField(value = texto, onValueChange = { texto = it }, modifier = Modifier.fillMaxWidth().weight(1f),
                    label = { Text(stringResource(R.string.resumen_editar_md)) })
            }
        }
    }
}

@Composable
private fun DialogoGuardarPlantilla(editar: PlantillaPropia?, alGuardar: (String, String) -> Unit, alCerrar: () -> Unit) {
    var nombre by rememberSaveable { mutableStateOf(editar?.nombre.orEmpty()) }
    var instrucciones by rememberSaveable { mutableStateOf(editar?.instrucciones.orEmpty()) }
    AlertDialog(
        onDismissRequest = alCerrar,
        title = { Text(stringResource(if (editar != null) R.string.resumen_plantilla_editar else R.string.resumen_guardar_plantilla)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = nombre, onValueChange = { nombre = it }, label = { Text(stringResource(R.string.resumen_nombre_plantilla)) },
                    singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text))
                if (editar != null) {
                    OutlinedTextField(value = instrucciones, onValueChange = { instrucciones = it }, label = { Text(stringResource(R.string.resumen_instrucciones)) }, minLines = 2)
                }
                Text(stringResource(R.string.resumen_plantilla_guarda_desc), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton(onClick = { alGuardar(nombre.trim(), instrucciones) }, enabled = nombre.isNotBlank()) { Text(stringResource(R.string.guardar)) } },
        dismissButton = { TextButton(onClick = alCerrar) { Text(stringResource(R.string.cancelar)) } },
    )
}

@Composable
private fun DialogoExportar(vm: ResumenViewModel, r: Resumen, alCerrar: () -> Unit) {
    val contexto = LocalContext.current
    val recursos = LocalResources.current
    val avisos = LocalAvisos.current
    val alcance = rememberCoroutineScope()
    var pendiente by rememberSaveable { mutableStateOf<String?>(null) }
    val guardarComo = rememberLauncherForActivityResult(object : ActivityResultContracts.CreateDocument("*/*") {
        override fun createIntent(context: android.content.Context, input: String): Intent =
            super.createIntent(context, input).setType(pendiente?.let { FormatoExport.valueOf(it).mime } ?: "*/*")
    }) { uri -> val f = pendiente?.let { FormatoExport.valueOf(it) }; if (uri != null && f != null) vm.exportarA(r, uri, f); pendiente = null; alCerrar() }
    AlertDialog(
        onDismissRequest = alCerrar,
        title = { Text(stringResource(R.string.exportar)) },
        text = {
            Column {
                ExportadorResumen.FORMATOS.forEach { f ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text(f.extension.uppercase(), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                        TextButton(onClick = {
                            alcance.launch {
                                val archivo = vm.exportarACache(r, f) ?: return@launch
                                val uri = FileProvider.getUriForFile(contexto, contexto.packageName + ".archivos", archivo)
                                val i = Intent(Intent.ACTION_SEND).setType(f.mime).putExtra(Intent.EXTRA_STREAM, uri)
                                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).apply { clipData = ClipData.newRawUri(archivo.name, uri) }
                                runCatching { contexto.startActivity(Intent.createChooser(i, null)) }
                                    .onFailure { avisos.mostrar(recursos.getString(R.string.aviso_error_compartir_texto)) }
                            }
                        }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.compartir)) }
                        TextButton(onClick = {
                            pendiente = f.name
                            guardarComo.launch(com.vozclara.app.exportar.ExportadorTexto.nombreArchivo(vm.titulo(r), f))
                        }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.resumen_guardar_como)) }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = alCerrar) { Text(stringResource(R.string.cerrar)) } },
    )
}
