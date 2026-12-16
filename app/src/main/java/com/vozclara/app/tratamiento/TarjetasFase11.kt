package com.vozclara.app.tratamiento

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vozclara.app.R
import com.vozclara.app.comun.ModoUso
import com.vozclara.app.datos.bd.OperacionTratamiento
import java.text.DateFormat
import java.util.Date

// ── Pre-escucha ──

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun TarjetaPreEscucha(e: EstadoPreEscucha, modo: ModoUso, vm: TratamientoViewModel) {
    val sonando by vm.preSonando.collectAsStateWithLifecycle()
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Headphones, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.pre_titulo), style = MaterialTheme.typography.titleMedium)
                    Text(
                        stringResource(R.string.pre_ventana, tiempoDecimas(e.ventana.first), tiempoDecimas(e.ventana.second)),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                IconButton(onClick = vm::preReproducirPausar, enabled = !e.calculando) {
                    Icon(if (sonando) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, stringResource(if (sonando) R.string.pausar else R.string.reproducir))
                }
            }
            if (e.calculando) {
                Text(stringResource(R.string.pre_calculando), style = MaterialTheme.typography.bodySmall)
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                SegmentedButton(selected = !e.despues, onClick = { vm.preCambiarAB(false) }, shape = SegmentedButtonDefaults.itemShape(0, 2),
                    label = { Text(stringResource(R.string.pre_a)) })
                SegmentedButton(selected = e.despues, onClick = { vm.preCambiarAB(true) }, shape = SegmentedButtonDefaults.itemShape(1, 2),
                    label = { Text(stringResource(R.string.pre_b)) })
            }
            if (modo != ModoUso.SIMPLE) Text(stringResource(R.string.pre_arrastrar), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onTertiaryContainer)
            if (modo == ModoUso.AVANZADO) {
                if (e.pasos.isNotEmpty()) {
                    Text(stringResource(R.string.pre_bypass), style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        e.pasos.forEachIndexed { i, p ->
                            val activo = i !in e.bypass
                            FilterChip(
                                selected = activo, onClick = { vm.preAlternarBypass(i) },
                                label = { Text(stringResource(p.herramienta.titulo)) },
                            )
                        }
                    }
                }
                e.espectroAntes?.let { VistaEspectro(it, stringResource(R.string.pre_espectro_antes)) }
                e.espectroDespues?.let { VistaEspectro(it, stringResource(R.string.pre_espectro_despues)) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = vm::preAplicar, enabled = !e.calculando) { Text(stringResource(R.string.pre_aplicar)) }
                OutlinedButton(onClick = vm::cerrarPreEscucha) { Text(stringResource(R.string.pre_descartar)) }
            }
        }
    }
}

@Composable
private fun VistaEspectro(e: Espectrograma, titulo: String) {
    val bajo = MaterialTheme.colorScheme.surfaceContainerLowest.toArgb()
    val alto = MaterialTheme.colorScheme.primary.toArgb()
    val imagen = remember(e, bajo, alto) {
        val pix = IntArray(e.columnas * e.filas)
        for (c in 0 until e.columnas) for (r in 0 until e.filas) {
            val v = e.valores[c * e.filas + r]
            pix[(e.filas - 1 - r) * e.columnas + c] = mezclar(bajo, alto, v)
        }
        Bitmap.createBitmap(pix, e.columnas, e.filas, Bitmap.Config.ARGB_8888).asImageBitmap()
    }
    Text(titulo, style = MaterialTheme.typography.labelMedium)
    Image(imagen, contentDescription = titulo, contentScale = ContentScale.FillBounds, modifier = Modifier.fillMaxWidth().height(72.dp))
}

private fun mezclar(a: Int, b: Int, t: Float): Int {
    fun c(x: Int, s: Int) = (x shr s) and 0xff
    fun m(s: Int) = (c(a, s) + (c(b, s) - c(a, s)) * t).toInt().coerceIn(0, 255)
    return (0xff shl 24) or (m(16) shl 16) or (m(8) shl 8) or m(0)
}

// ── Perfiles ──

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TarjetaPerfiles(vm: TratamientoViewModel, renderizando: Boolean) {
    val propios by vm.perfilesPropios.collectAsStateWithLifecycle()
    var elegido by remember { mutableStateOf<String?>(null) }
    var renombrar by remember { mutableStateOf<Perfil?>(null) }
    var duplicar by remember { mutableStateOf<Pair<Perfil, String>?>(null) }
    var borrar by remember { mutableStateOf<Perfil?>(null) }
    var exportar by remember { mutableStateOf<Pair<Perfil, String>?>(null) }
    val contexto = LocalContext.current
    val recursos = LocalResources.current
    val sinNombre = stringResource(R.string.perfil_sin_nombre)
    val importar = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { vm.importarPerfiles(it, contexto.contentResolver, sinNombre) } }
    val guardarComo = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val e = exportar
        if (uri != null && e != null) vm.exportarPerfil(e.first, e.second, uri, contexto.contentResolver)
        exportar = null
    }
    fun nombre(p: Perfil) = if (p.predefinido) recursos.getString(p.nombreRes) else p.nombre
    val todos = PerfilesPredefinidos.todos + propios
    val actual = todos.firstOrNull { it.id == elegido }
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.perfiles_titulo), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                TextButton(onClick = { importar.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.perfil_importar))
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PerfilesPredefinidos.todos.forEach { p ->
                    FilterChip(selected = elegido == p.id, onClick = { elegido = if (elegido == p.id) null else p.id }, label = { Text(nombre(p)) })
                }
            }
            Text(stringResource(R.string.perfiles_propios), style = MaterialTheme.typography.labelLarge)
            if (propios.isEmpty()) Text(stringResource(R.string.perfiles_vacio_propios), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                propios.forEach { p ->
                    FilterChip(selected = elegido == p.id, onClick = { elegido = if (elegido == p.id) null else p.id }, label = { Text(p.nombre) })
                }
            }
            actual?.let { p ->
                val n = nombre(p)
                if (p.predefinido) Text(stringResource(p.descripcionRes), style = MaterialTheme.typography.bodyMedium)
                Text(
                    stringResource(R.string.perfil_pasos, p.operaciones().joinToString(" · ") { (h, _) -> recursos.getString(h.titulo) }),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Button(onClick = { vm.aplicarPerfil(p, n) }, enabled = !renderizando) { Text(stringResource(R.string.perfil_aplicar)) }
                    FilledTonalButton(onClick = { vm.preEscucharPerfil(p, n) }) { Text(stringResource(R.string.pre_boton)) }
                    OutlinedButton(onClick = { duplicar = p to recursos.getString(R.string.perfil_copia, n) }) { Text(stringResource(R.string.perfil_duplicar)) }
                    OutlinedButton(onClick = { exportar = p to n; guardarComo.launch("$n.vozclara.json") }) { Text(stringResource(R.string.perfil_exportar)) }
                    if (!p.predefinido) {
                        OutlinedButton(onClick = { renombrar = p }) { Text(stringResource(R.string.perfil_renombrar)) }
                        OutlinedButton(onClick = { borrar = p }) { Text(stringResource(R.string.perfil_borrar)) }
                    }
                }
            }
        }
    }
    duplicar?.let { (p, n) ->
        DialogoNombre(stringResource(R.string.perfil_duplicar), n, alCerrar = { duplicar = null }) { nuevo -> vm.guardarPerfil(nuevo, p.pasos) }
    }
    renombrar?.let { p ->
        DialogoNombre(stringResource(R.string.perfil_renombrar), p.nombre, alCerrar = { renombrar = null }) { nuevo -> vm.renombrarPerfil(p, nuevo) }
    }
    borrar?.let { p ->
        AlertDialog(
            onDismissRequest = { borrar = null },
            title = { Text(stringResource(R.string.perfil_borrar_titulo, p.nombre)) },
            confirmButton = { TextButton(onClick = { vm.borrarPerfil(p); if (elegido == p.id) elegido = null; borrar = null }) { Text(stringResource(R.string.borrar)) } },
            dismissButton = { TextButton(onClick = { borrar = null }) { Text(stringResource(R.string.cancelar)) } },
        )
    }
}

@Composable
fun DialogoNombre(titulo: String, inicial: String, alCerrar: () -> Unit, alGuardar: (String) -> Unit) {
    var texto by remember { mutableStateOf(inicial) }
    AlertDialog(
        onDismissRequest = alCerrar,
        title = { Text(titulo) },
        text = {
            OutlinedTextField(value = texto, onValueChange = { texto = it.take(60) }, singleLine = true, label = { Text(stringResource(R.string.perfil_nombre)) })
        },
        confirmButton = { TextButton(onClick = { alGuardar(texto); alCerrar() }, enabled = texto.isNotBlank()) { Text(stringResource(R.string.perfil_guardar)) } },
        dismissButton = { TextButton(onClick = alCerrar) { Text(stringResource(R.string.cancelar)) } },
    )
}

// ── Registro de cambios ──

/**
 * Registro (E §4 › Registro). Medio: casilla por operación (deshacer o rehacer una sola) y tocar = resaltar su tramo.
 * Avanzado: además, pulsación larga = selección múltiple, deshacer cada grupo (perfil, automático, cadena) y guardar
 * la cadena activa como perfil.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TarjetaRegistro(ops: List<OperacionTratamiento>, modo: ModoUso, vm: TratamientoViewModel, botonesDeshacer: @Composable () -> Unit) {
    val resaltada by vm.resaltada.collectAsStateWithLifecycle()
    var seleccion by remember { mutableStateOf(setOf<Long>()) }
    var guardar by remember { mutableStateOf(false) }
    val recursos = LocalResources.current
    val formato = remember { DateFormat.getTimeInstance(DateFormat.SHORT) }
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
        Column(Modifier.padding(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(stringResource(R.string.registro_titulo), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 16.dp))
            if (ops.isEmpty()) Text(stringResource(R.string.registro_vacio), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp))
            if (ops.isNotEmpty()) Text(
                stringResource(if (modo == ModoUso.AVANZADO) R.string.registro_ayuda_avanzado else R.string.registro_ayuda),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp),
            )
            ops.sortedBy { it.orden }.forEach { op ->
                val h = Herramienta.de(op.tipo)
                val tramo = vm.tramoTexto(op) ?: stringResource(R.string.registro_todo)
                val titulo = h?.let { stringResource(it.titulo) } ?: op.tipo
                val enSeleccion = op.id in seleccion
                val estado = stringResource(if (op.activa) R.string.registro_aplicada else R.string.registro_deshecha)
                Row(
                    Modifier.fillMaxWidth()
                        .combinedClickable(
                            role = Role.Button,
                            onLongClick = if (modo == ModoUso.AVANZADO) ({ seleccion = if (enSeleccion) seleccion - op.id else seleccion + op.id }) else null,
                        ) {
                            if (seleccion.isNotEmpty()) seleccion = if (enSeleccion) seleccion - op.id else seleccion + op.id else vm.resaltar(op)
                        }
                        .heightIn(min = 56.dp).padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(
                        checked = if (seleccion.isNotEmpty()) enSeleccion else op.activa,
                        onCheckedChange = { if (seleccion.isNotEmpty()) seleccion = if (enSeleccion) seleccion - op.id else seleccion + op.id else vm.alternarOperacion(op) },
                        modifier = Modifier.semantics { contentDescription = titulo; stateDescription = estado },
                    )
                    Column(Modifier.weight(1f)) {
                        Text(
                            listOfNotNull(titulo, op.detalle.ifBlank { null }).joinToString(" · "),
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (op.activa) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            listOfNotNull(tramo, formato.format(Date(op.creadaEn)), if (!op.activa) estado else null, if (resaltada == op.id) recursos.getString(R.string.registro_resaltado) else null).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                            color = if (resaltada == op.id) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (seleccion.isNotEmpty()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { vm.deshacerVarias(seleccion); seleccion = emptySet() }) {
                            Text(stringResource(R.string.registro_deshacer_sel, seleccion.size))
                        }
                        IconButton(onClick = { seleccion = emptySet() }) { Icon(Icons.Rounded.Close, stringResource(R.string.registro_quitar_sel)) }
                    }
                }
                if (modo == ModoUso.AVANZADO) {
                    val grupos = ops.mapNotNull { it.grupoId }.distinct()
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        grupos.forEach { g ->
                            val etiqueta = when (val t = Registro.grupo(g)) {
                                is Registro.Grupo.DePerfil -> stringResource(R.string.registro_deshacer_perfil, t.nombre)
                                Registro.Grupo.Automatico -> stringResource(R.string.registro_deshacer_auto)
                                else -> stringResource(R.string.registro_deshacer_cadena)
                            }
                            OutlinedButton(onClick = { vm.deshacerGrupo(g) }) { Text(etiqueta) }
                        }
                    }
                    if (ops.any { it.activa }) {
                        TextButton(onClick = { guardar = true }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.registro_guardar_perfil)) }
                    }
                }
                botonesDeshacer()
            }
        }
    }
    if (guardar) {
        DialogoNombre(stringResource(R.string.perfil_guardar_titulo), "", alCerrar = { guardar = false }) { n -> vm.guardarPerfil(n, vm.pasosDelRegistro()) }
    }
}

/** Botón «Pre-escuchar» de una herramienta o de la cadena. */
@Composable
fun BotonPreEscuchar(habilitado: Boolean, alPulsar: () -> Unit) {
    FilledTonalButton(onClick = alPulsar, enabled = habilitado) {
        Icon(Icons.Rounded.Headphones, contentDescription = null)
        Spacer(Modifier.width(4.dp))
        Text(stringResource(R.string.pre_boton))
    }
}

/** Confirmación antes de aplicar algo que cambia la duración (pendiente de la fase 10: avisar antes, no después). */
@Composable
fun DialogoCambiaDuracion(alAceptar: () -> Unit, alCerrar: () -> Unit) {
    AlertDialog(
        onDismissRequest = alCerrar,
        title = { Text(stringResource(R.string.duracion_titulo)) },
        text = { Text(stringResource(R.string.tratar_aviso_duracion)) },
        confirmButton = { TextButton(onClick = { alAceptar(); alCerrar() }) { Text(stringResource(R.string.tratar_aplicar)) } },
        dismissButton = { TextButton(onClick = alCerrar) { Text(stringResource(R.string.cancelar)) } },
    )
}
