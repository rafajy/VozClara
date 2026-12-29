package com.vozclara.app.texto

import androidx.compose.ui.focus.focusRequester
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.MergeType
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.vozclara.app.R
import com.vozclara.app.comun.Formato
import com.vozclara.app.datos.bd.Hablante
import com.vozclara.app.datos.bd.Marcador
import com.vozclara.app.datos.bd.Segmento
import com.vozclara.app.datos.bd.Transcripcion
import com.vozclara.app.exportar.FormatoExport
import com.vozclara.app.exportar.OpcionesExport
import com.vozclara.app.motores.hablantes.ColoresHablantes

@Composable
internal fun BarraBusqueda(
    consulta: String, alCambiar: (String) -> Unit,
    reemplazo: String, alCambiarReemplazo: (String) -> Unit,
    mayusculas: Boolean, alCambiarMayusculas: (Boolean) -> Unit,
    total: Int, actual: Int,
    alAnterior: () -> Unit, alSiguiente: () -> Unit,
    alReemplazar: () -> Unit, alReemplazarTodas: () -> Unit,
    alCerrar: () -> Unit,
) {
    var verReemplazo by rememberSaveable { mutableStateOf(false) }
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = consulta, onValueChange = alCambiar, singleLine = true, modifier = Modifier.weight(1f),
                    label = { Text(stringResource(R.string.texto_buscar)) },
                    supportingText = if (consulta.isNotEmpty()) ({ Text(stringResource(R.string.texto_coincidencias, actual, total)) }) else null,
                )
                IconToggleButton(checked = mayusculas, onCheckedChange = alCambiarMayusculas) {
                    Icon(Icons.Rounded.TextFields, stringResource(R.string.texto_mayusculas), tint = if (mayusculas) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton(onClick = alAnterior, enabled = total > 0) { Icon(Icons.Rounded.KeyboardArrowUp, stringResource(R.string.texto_anterior)) }
                IconButton(onClick = alSiguiente, enabled = total > 0) { Icon(Icons.Rounded.KeyboardArrowDown, stringResource(R.string.texto_siguiente)) }
                IconButton(onClick = alCerrar) { Icon(Icons.Rounded.Close, stringResource(R.string.cerrar)) }
            }
            if (!verReemplazo) {
                TextButton(onClick = { verReemplazo = true }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.texto_reemplazar_abrir)) }
            } else {
                OutlinedTextField(value = reemplazo, onValueChange = alCambiarReemplazo, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.texto_reemplazar_por)) })
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = alReemplazar, enabled = total > 0, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.texto_reemplazar)) }
                    OutlinedButton(onClick = alReemplazarTodas, enabled = total > 0, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.texto_reemplazar_todas)) }
                }
            }
        }
    }
}

@Composable
internal fun DialogoEditarSegmento(s: Segmento, alGuardar: (String) -> Unit, alCerrar: () -> Unit) {
    var valor by remember(s.id) { mutableStateOf(androidx.compose.ui.text.input.TextFieldValue(s.texto, androidx.compose.ui.text.TextRange(s.texto.length))) }
    val texto = valor.text
    val foco = remember { androidx.compose.ui.focus.FocusRequester() }
    LaunchedEffect(Unit) { runCatching { foco.requestFocus() } }
    AlertDialog(
        onDismissRequest = alCerrar,
        title = { Text(stringResource(R.string.texto_editar_frase, Formato.duracion(s.inicioMs))) },
        text = {
            // Una frase no lleva saltos de línea: Intro (teclado físico o del PC) guarda; lo pegado con saltos, a espacios.
            OutlinedTextField(
                value = valor,
                onValueChange = { nuevo ->
                    val intro = nuevo.text.length == valor.text.length + 1 && nuevo.text.replaceFirst("\n", "") == valor.text
                    if (intro) { if (valor.text.isNotBlank()) alGuardar(valor.text) }
                    else valor = nuevo.copy(text = nuevo.text.replace('\n', ' '))
                },
                modifier = Modifier.fillMaxWidth().focusRequester(foco), minLines = 3,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = androidx.compose.ui.text.input.ImeAction.Done),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { if (texto.isNotBlank()) alGuardar(texto) }),
            )
        },
        confirmButton = { TextButton(onClick = { alGuardar(texto) }, enabled = texto.isNotBlank()) { Text(stringResource(R.string.guardar)) } },
        dismissButton = { TextButton(onClick = alCerrar) { Text(stringResource(R.string.cancelar)) } },
    )
}

@Composable
private fun FilaAccion(texto: String, alPulsar: () -> Unit) {
    Text(texto, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(onClick = alPulsar).padding(vertical = 12.dp))
}

@Composable
internal fun DialogoMenuSegmento(
    s: Segmento, medio: Boolean, avanzado: Boolean,
    alReproducir: () -> Unit, alEditar: () -> Unit, alCopiar: () -> Unit, alMarcar: () -> Unit,
    alReasignar: () -> Unit, alDividir: () -> Unit, alCerrar: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = alCerrar,
        title = { Text(Formato.duracion(s.inicioMs) + " – " + Formato.duracion(s.finMs)) },
        text = {
            Column {
                Text(s.texto, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3)
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                FilaAccion(stringResource(R.string.texto_reproducir_desde_aqui), alReproducir)
                FilaAccion(stringResource(R.string.texto_copiar_frase), alCopiar)
                if (medio) FilaAccion(stringResource(R.string.texto_editar_texto), alEditar)
                if (medio) FilaAccion(stringResource(R.string.texto_añadir_marcador), alMarcar)
                if (avanzado) FilaAccion(stringResource(R.string.texto_reasignar), alReasignar)
                if (avanzado) FilaAccion(stringResource(R.string.texto_dividir_turno), alDividir)
            }
        },
        confirmButton = { TextButton(onClick = alCerrar) { Text(stringResource(R.string.cerrar)) } },
    )
}

@Composable
internal fun DialogoElegirHablante(hablantes: List<Hablante>, actual: Long?, dividir: Boolean, alElegir: (Long?) -> Unit, alCerrar: () -> Unit) {
    AlertDialog(
        onDismissRequest = alCerrar,
        title = { Text(stringResource(if (dividir) R.string.texto_dividir_turno else R.string.texto_reasignar)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (dividir) Text(stringResource(R.string.texto_dividir_ayuda), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                hablantes.filter { it.id != actual }.forEach { h ->
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { alElegir(h.id) }, verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(12.dp).background(Color(h.colorArgb), CircleShape))
                        Text(h.nombre, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = 12.dp))
                    }
                }
                FilaAccion(stringResource(R.string.texto_hablante_nuevo)) { alElegir(null) }
            }
        },
        confirmButton = { TextButton(onClick = alCerrar) { Text(stringResource(R.string.cancelar)) } },
    )
}

/** Renombrar un hablante, guardar su voz como voz conocida y (Avanzado) cambiar su color o unirlo con otro. */
@Composable
internal fun DialogoHablante(
    h: Hablante, otros: List<Hablante>, avanzado: Boolean, puedeRegistrar: Boolean,
    alRenombrar: (String) -> Unit, alGuardarVoz: (String) -> Unit, alColor: (Int) -> Unit, alUnir: (Hablante) -> Unit, alCerrar: () -> Unit,
) {
    var nombre by rememberSaveable(h.id) { mutableStateOf(h.nombre) }
    var color by rememberSaveable(h.id) { mutableIntStateOf(h.colorArgb) }
    var uniendo by rememberSaveable(h.id) { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = alCerrar,
        title = { Text(stringResource(R.string.hablante_dialogo_titulo)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = nombre, onValueChange = { nombre = it.take(60) }, singleLine = true,
                    label = { Text(stringResource(R.string.hablante_nombre)) },
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words), modifier = Modifier.fillMaxWidth())
                if (h.vozConocidaId == null) {
                    Text(stringResource(if (puedeRegistrar) R.string.hablante_guardar_voz_desc else R.string.hablante_guardar_voz_sin_huella),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (puedeRegistrar && h.vozConocidaId == null) {
                    OutlinedButton(onClick = { alGuardarVoz(nombre) }, enabled = nombre.isNotBlank(), modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.hablante_guardar_voz))
                    }
                }
                if (avanzado) {
                    Text(stringResource(R.string.hablante_color), style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        (0 until 10).map { ColoresHablantes.color(it) }.forEachIndexed { i, c ->
                            val elegido = c == color
                            val descripcion = stringResource(R.string.hablante_color_n, i + 1)
                            Box(
                                Modifier.size(48.dp).selectable(elegido, role = Role.RadioButton) { color = c; alColor(c) }
                                    .semantics { contentDescription = descripcion },
                                contentAlignment = Alignment.Center,
                            ) {
                                Box(Modifier.size(32.dp).background(Color(c), CircleShape)
                                    .then(if (elegido) Modifier.border(3.dp, MaterialTheme.colorScheme.onSurface, CircleShape) else Modifier))
                            }
                        }
                    }
                    if (otros.isNotEmpty()) {
                        OutlinedButton(onClick = { uniendo = !uniendo }, modifier = Modifier.heightIn(min = 48.dp)) {
                            Icon(Icons.AutoMirrored.Rounded.MergeType, contentDescription = null)
                            Text(stringResource(R.string.hablante_unir), Modifier.padding(start = 8.dp))
                        }
                        if (uniendo) {
                            Text(stringResource(R.string.hablante_unir_ayuda, h.nombre), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            otros.forEach { o ->
                                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { alUnir(o) }, verticalAlignment = Alignment.CenterVertically) {
                                    Box(Modifier.size(12.dp).background(Color(o.colorArgb), CircleShape))
                                    Text(o.nombre, Modifier.padding(start = 12.dp))
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { alRenombrar(nombre) }, enabled = nombre.isNotBlank()) { Text(stringResource(R.string.renombrar)) } },
        dismissButton = { TextButton(onClick = alCerrar) { Text(stringResource(R.string.cancelar)) } },
    )
}

@Composable
internal fun DialogoNota(tiempoMs: Long, marcador: Marcador?, alGuardar: (String) -> Unit, alBorrar: () -> Unit, alReproducir: () -> Unit, alCerrar: () -> Unit) {
    var nota by rememberSaveable(marcador?.id, tiempoMs) { mutableStateOf(marcador?.nota.orEmpty()) }
    AlertDialog(
        onDismissRequest = alCerrar,
        title = { Text(stringResource(R.string.texto_marcador_en, Formato.duracion(tiempoMs))) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = nota, onValueChange = { nota = it.take(500) }, modifier = Modifier.fillMaxWidth(), minLines = 2,
                    label = { Text(stringResource(R.string.texto_nota)) },
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = alReproducir, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.texto_reproducir)) }
                    if (marcador != null) OutlinedButton(onClick = alBorrar, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.borrar)) }
                }
            }
        },
        confirmButton = { TextButton(onClick = { alGuardar(nota) }) { Text(stringResource(R.string.guardar)) } },
        dismissButton = { TextButton(onClick = alCerrar) { Text(stringResource(R.string.cancelar)) } },
    )
}

@Composable
internal fun DialogoMarcadores(marcadores: List<Marcador>, alAñadir: () -> Unit, alAbrir: (Marcador) -> Unit, alCerrar: () -> Unit) {
    AlertDialog(
        onDismissRequest = alCerrar,
        title = { Text(stringResource(R.string.texto_marcadores)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (marcadores.isEmpty()) Text(stringResource(R.string.texto_sin_marcadores), style = MaterialTheme.typography.bodyMedium)
                marcadores.forEach { m ->
                    Text(Formato.duracion(m.tiempoMs) + if (m.nota.isNotBlank()) " · ${m.nota}" else "", style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { alAbrir(m) }.padding(vertical = 12.dp))
                }
                TextButton(onClick = alAñadir, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.texto_añadir_marcador_posicion)) }
            }
        },
        confirmButton = { TextButton(onClick = alCerrar) { Text(stringResource(R.string.cerrar)) } },
    )
}

/** Índice de capítulos automáticos (resumen «Capítulos»): tocar uno reproduce desde su inicio. */
@Composable
internal fun DialogoCapitulos(
    capitulos: List<com.vozclara.app.resumen.Capitulo>, actual: Int,
    alElegir: (com.vozclara.app.resumen.Capitulo) -> Unit, alCerrar: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = alCerrar,
        title = { Text(stringResource(R.string.texto_capitulos)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.texto_capitulos_ayuda), style = MaterialTheme.typography.bodyMedium)
                capitulos.forEachIndexed { i, c ->
                    val linea = stringResource(R.string.texto_capitulo_linea, Formato.duracion(c.inicioMs), c.titulo)
                    val escuchar = stringResource(R.string.texto_capitulo_escuchar)
                    Text(
                        if (i == actual) stringResource(R.string.texto_capitulo_actual, linea) else linea,
                        style = MaterialTheme.typography.bodyLarge, fontWeight = if (i == actual) FontWeight.Bold else null,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .clickable(onClickLabel = escuchar, role = Role.Button) { alElegir(c) }.padding(vertical = 12.dp),
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = alCerrar) { Text(stringResource(R.string.cerrar)) } },
    )
}

@Composable
internal fun DialogoVersiones(
    versiones: List<Transcripcion>, activa: Long, nombre: (Transcripcion) -> String,
    alUsar: (Transcripcion) -> Unit, alComparar: (Transcripcion) -> Unit, alBorrar: (Transcripcion) -> Unit, alCerrar: () -> Unit,
) {
    var borrando by rememberSaveable { mutableStateOf<Long?>(null) }
    AlertDialog(
        onDismissRequest = alCerrar,
        title = { Text(stringResource(R.string.texto_versiones)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                versiones.forEach { v ->
                    val esActiva = v.id == activa
                    Column {
                        Row(
                            Modifier.fillMaxWidth().selectable(esActiva, role = Role.RadioButton) { if (!esActiva) alUsar(v) }
                                .semantics(mergeDescendants = true) {},
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = esActiva, onClick = null, modifier = Modifier.padding(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(nombre(v), style = MaterialTheme.typography.bodyLarge, fontWeight = if (esActiva) FontWeight.Bold else null)
                                val detalles = buildList {
                                    add(Formato.fecha(v.creadaEn))
                                    if (v.tipo == Transcripcion.TIPO_VIVO) add(stringResource(R.string.transcripcion_tipo_vivo))
                                    if (v.fragmentoInicioMs != null) add(stringResource(R.string.texto_version_fragmento, Formato.duracion(v.fragmentoInicioMs), Formato.duracion(v.fragmentoFinMs ?: 0)))
                                    if (v.conHablantes) add(stringResource(R.string.texto_ver_hablantes))
                                }
                                Text(detalles.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        if (!esActiva) Row(Modifier.padding(start = 48.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            TextButton(onClick = { alUsar(v) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.texto_version_usar)) }
                            TextButton(onClick = { alComparar(v) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.texto_version_comparar)) }
                            if (borrando == v.id) TextButton(onClick = { alBorrar(v); borrando = null }, modifier = Modifier.heightIn(min = 48.dp)) {
                                Text(stringResource(R.string.texto_version_confirmar_borrar), color = MaterialTheme.colorScheme.error)
                            } else TextButton(onClick = { borrando = v.id }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.borrar)) }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = alCerrar) { Text(stringResource(R.string.cerrar)) } },
    )
}

@Composable
internal fun DialogoComparacion(nombre: String, fecha: String, trozos: List<TrozoDiferencia>, alCerrar: () -> Unit) {
    val quitado = SpanStyle(color = MaterialTheme.colorScheme.error, textDecoration = TextDecoration.LineThrough)
    val añadido = SpanStyle(color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold, textDecoration = TextDecoration.Underline)
    val texto = buildAnnotatedString {
        trozos.forEachIndexed { i, t ->
            if (i > 0) append(' ')
            when (t.tipo) {
                TrozoDiferencia.Tipo.IGUAL -> append(t.texto)
                TrozoDiferencia.Tipo.QUITADO -> withStyle(quitado) { append(t.texto) }
                TrozoDiferencia.Tipo.AÑADIDO -> withStyle(añadido) { append(t.texto) }
            }
        }
    }
    val cambios = trozos.count { it.tipo != TrozoDiferencia.Tipo.IGUAL }
    AlertDialog(
        onDismissRequest = alCerrar,
        title = { Text(stringResource(R.string.texto_comparar_titulo)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.texto_comparar_ayuda, nombre, fecha), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(pluralStringResource(R.plurals.texto_cambios, cambios, cambios), style = MaterialTheme.typography.labelLarge)
                Text(texto, style = MaterialTheme.typography.bodyMedium)
            }
        },
        confirmButton = { TextButton(onClick = alCerrar) { Text(stringResource(R.string.cerrar)) } },
    )
}

@Composable
internal fun DialogoEstadisticas(e: Estadisticas, alCerrar: () -> Unit) {
    AlertDialog(
        onDismissRequest = alCerrar,
        title = { Text(stringResource(R.string.texto_estadisticas)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.estad_palabras, e.palabras))
                Text(stringResource(R.string.estad_duracion, Formato.duracion(e.duracionMs)))
                Text(stringResource(R.string.estad_habla, Formato.duracion(e.habladoMs)))
                Text(stringResource(R.string.estad_ppm, e.palabrasMinuto))
                if (e.reparto.isNotEmpty()) {
                    Text(stringResource(R.string.estad_reparto), style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 8.dp))
                    e.reparto.forEach { (h, f) ->
                        val pct = Math.round(f * 100)
                        Column(Modifier.semantics(mergeDescendants = true) {}) {
                            Text(stringResource(R.string.estad_hablante_pct, h.nombre, pct), style = MaterialTheme.typography.bodyMedium)
                            Box(Modifier.fillMaxWidth().height(12.dp).background(MaterialTheme.colorScheme.surfaceContainerHighest, RoundedCornerShape(6.dp))) {
                                Box(Modifier.fillMaxWidth(f.coerceIn(0.01f, 1f)).height(12.dp).background(Color(h.colorArgb), RoundedCornerShape(6.dp)))
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = alCerrar) { Text(stringResource(R.string.cerrar)) } },
    )
}

@Composable
internal fun DialogoExportar(
    avanzado: Boolean, conHablantesInicial: Boolean, conTiemposInicial: Boolean, hayHablantes: Boolean,
    alCompartir: (FormatoExport, OpcionesExport) -> Unit, alGuardar: (FormatoExport, OpcionesExport) -> Unit, alCerrar: () -> Unit,
) {
    var formato by rememberSaveable { mutableStateOf(FormatoExport.TXT) }
    var conHablantes by rememberSaveable { mutableStateOf(conHablantesInicial) }
    var conTiempos by rememberSaveable { mutableStateOf(conTiemposInicial) }
    val opciones = OpcionesExport(conHablantes = conHablantes && hayHablantes, conTiempos = conTiempos)
    AlertDialog(
        onDismissRequest = alCerrar,
        title = { Text(stringResource(R.string.exportar)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FormatoExport.entries.forEach { f ->
                        FilterChip(selected = f == formato, onClick = { formato = f }, label = { Text(f.name) }, modifier = Modifier.heightIn(min = 48.dp))
                    }
                }
                Text(stringResource(descripcion(formato)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (avanzado) {
                    if (hayHablantes) FilaInterruptorExport(stringResource(R.string.exportar_con_hablantes), conHablantes) { conHablantes = it }
                    if (formato != FormatoExport.SRT && formato != FormatoExport.VTT) FilaInterruptorExport(stringResource(R.string.exportar_con_tiempos), conTiempos) { conTiempos = it }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { alCompartir(formato, opciones) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.compartir)) }
                    OutlinedButton(onClick = { alGuardar(formato, opciones) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.exportar_guardar)) }
                }
            }
        },
        confirmButton = { TextButton(onClick = alCerrar) { Text(stringResource(R.string.cerrar)) } },
    )
}

private fun descripcion(f: FormatoExport): Int = when (f) {
    FormatoExport.TXT -> R.string.exportar_desc_txt
    FormatoExport.MD -> R.string.exportar_desc_md
    FormatoExport.DOCX -> R.string.exportar_desc_docx
    FormatoExport.PDF -> R.string.exportar_desc_pdf
    FormatoExport.SRT -> R.string.exportar_desc_srt
    FormatoExport.VTT -> R.string.exportar_desc_vtt
}

@Composable
private fun FilaInterruptorExport(texto: String, valor: Boolean, cambiar: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(valor, role = Role.Switch) { cambiar(!valor) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(texto, Modifier.weight(1f))
        Switch(checked = valor, onCheckedChange = null)
    }
}
