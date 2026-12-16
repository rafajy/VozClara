package com.vozclara.app.busqueda

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Notes
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.Summarize
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vozclara.app.R
import com.vozclara.app.comun.Formato
import com.vozclara.app.comun.ui.EstadoVacio
import com.vozclara.app.resumen.Prompts
import com.vozclara.app.resumen.TipoResumen

/** Búsqueda global (E §9.2): nombres, transcripciones, resúmenes, notas y marcadores, sin acentos ni mayúsculas. */
@Composable
fun PantallaBusqueda(alAbrir: (DestinoBusqueda) -> Unit, vm: BusquedaViewModel = hiltViewModel()) {
    val texto by vm.texto.collectAsStateWithLifecycle()
    val estado by vm.estado.collectAsStateWithLifecycle()
    val foco = remember { FocusRequester() }
    val teclado = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) { if (texto.isEmpty()) runCatching { foco.requestFocus() } }
    Column(Modifier.fillMaxSize()) {
        OutlinedTextField(
            value = texto, onValueChange = vm::escribir,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).focusRequester(foco),
            placeholder = { Text(stringResource(R.string.busqueda_pista)) },
            leadingIcon = { Icon(Icons.Rounded.Search, null) },
            trailingIcon = {
                if (texto.isNotEmpty()) IconButton(onClick = { vm.escribir("") }) { Icon(Icons.Rounded.Close, stringResource(R.string.cd_limpiar_busqueda)) }
            },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { teclado?.hide() }),
        )
        when (val e = estado) {
            EstadoBusqueda.Inicial -> EstadoVacio(
                icono = Icons.Rounded.Search,
                titulo = stringResource(R.string.vacio_busqueda_titulo),
                texto = stringResource(R.string.vacio_busqueda_desc),
                modifier = Modifier.weight(1f),
            )
            EstadoBusqueda.Buscando -> LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 16.dp))
            EstadoBusqueda.SinResultados -> EstadoVacio(
                icono = Icons.Rounded.SearchOff,
                titulo = stringResource(R.string.busqueda_sin_resultados),
                texto = stringResource(R.string.busqueda_sin_resultados_desc),
                modifier = Modifier.weight(1f),
            )
            EstadoBusqueda.Error -> EstadoVacio(
                icono = Icons.Rounded.SearchOff,
                titulo = stringResource(R.string.busqueda_error),
                texto = stringResource(R.string.busqueda_error_desc),
                modifier = Modifier.weight(1f),
            )
            is EstadoBusqueda.Resultados -> {
                Text(
                    stringResource(R.string.busqueda_total, e.total, e.grupos.size),
                    style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp).semantics { liveRegion = LiveRegionMode.Polite },
                )
                LazyColumn(Modifier.weight(1f)) {
                    items(e.grupos, key = { it.audio.id }) { g ->
                        TarjetaGrupo(g) { c -> teclado?.hide(); alAbrir(vm.abrir(g, c)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun TarjetaGrupo(g: GrupoBusqueda, alTocar: (Coincidencia) -> Unit) {
    var todas by rememberSaveable(g.audio.id) { mutableStateOf(false) }
    val visibles = if (todas) g.coincidencias else g.coincidencias.take(VISIBLES)
    Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
        Column(Modifier.padding(vertical = 8.dp)) {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(g.audio.nombre, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).semantics { heading() })
                Text(Formato.duracion(g.audio.duracionMs), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            visibles.forEachIndexed { i, c ->
                if (i > 0) HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                FilaCoincidencia(c) { alTocar(c) }
            }
            if (g.coincidencias.size > VISIBLES) {
                TextButton(onClick = { todas = !todas }, modifier = Modifier.padding(horizontal = 8.dp).heightIn(min = 48.dp)) {
                    Text(if (todas) stringResource(R.string.busqueda_ver_menos) else stringResource(R.string.busqueda_ver_mas, g.coincidencias.size - VISIBLES))
                }
            }
        }
    }
}

@Composable
private fun FilaCoincidencia(c: Coincidencia, alTocar: () -> Unit) {
    val (icono, donde) = when (c.tipo) {
        TipoCoincidencia.NOMBRE -> Icons.Rounded.LibraryMusic to stringResource(R.string.busqueda_en_nombre)
        TipoCoincidencia.NOTAS -> Icons.AutoMirrored.Rounded.Notes to stringResource(R.string.busqueda_en_notas)
        TipoCoincidencia.TEXTO -> Icons.Rounded.Subtitles to stringResource(R.string.busqueda_en_texto)
        TipoCoincidencia.RESUMEN -> Icons.Rounded.Summarize to stringResource(R.string.busqueda_en_resumen, stringResource(TipoResumen.de(c.tipoResumen.orEmpty()).titulo))
        TipoCoincidencia.MARCADOR -> Icons.Rounded.Bookmark to stringResource(R.string.busqueda_en_marcador)
    }
    val color = MaterialTheme.colorScheme.primary
    val resaltado = remember(c.fragmento, color) { resaltar(c.fragmento, SpanStyle(fontWeight = FontWeight.Bold, color = color)) }
    Row(
        Modifier.fillMaxWidth().clickable(onClick = alTocar).heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(icono, contentDescription = null, modifier = Modifier.size(20.dp).padding(top = 2.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                donde + (c.instanteMs?.let { " · " + Prompts.marca(it).trim('[', ']') } ?: ""),
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(resaltado, style = MaterialTheme.typography.bodyMedium, maxLines = 4, overflow = TextOverflow.Ellipsis)
        }
    }
}

private fun resaltar(f: Fragmento, estilo: SpanStyle): AnnotatedString = buildAnnotatedString {
    append(f.texto)
    f.rangos.forEach { r -> if (r.first >= 0 && r.last < f.texto.length) addStyle(estilo, r.first, r.last + 1) }
}

private const val VISIBLES = 3
