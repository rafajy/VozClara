package com.vozclara.escritorio.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.vozclara.app.comun.Formato
import com.vozclara.app.datos.bd.Audio
import com.vozclara.escritorio.recursos.*
import kotlinx.coroutines.flow.flowOf
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** El audio activo (docs/01_ESPECIFICACION.md §0.2), o null si no hay ninguno o se borró. */
@Composable
fun audioActivo(app: EstadoApp): Audio? {
    val ajustes by app.ajustes.collectAsState()
    val id = ajustes.audioActivoId
    val audio by remember(id) { if (id == null) flowOf(null) else app.bd.audioDao().observar(id) }.collectAsState(null)
    return audio?.takeIf { !it.enPapelera }
}

/**
 * Tarjeta del audio activo en la parte superior de Tratar, Transcribir, Texto y Resumir: nombre y duración; al
 * pulsarla, selector con búsqueda. Sin audio: estado vacío con «Elegir audio» y «Grabar o importar».
 */
@Composable
fun ConAudioActivo(app: EstadoApp, vacio: StringResource, alGrabarImportar: () -> Unit, contenido: @Composable (Audio) -> Unit) {
    val audio = audioActivo(app)
    var elegir by remember { mutableStateOf(false) }
    if (elegir) DialogoElegirAudio(app, onCerrar = { elegir = false }) { app.cambiarAudioActivo(it.id); elegir = false }
    if (audio == null) {
        Column(Modifier.fillMaxSize().padding(48.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Icon(Icons.Rounded.AudioFile, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.height(12.dp))
            Text(stringResource(Res.string.audio_activo_ninguno), style = MaterialTheme.typography.titleLarge)
            Text(stringResource(vacio), textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = { elegir = true }) { Text(stringResource(Res.string.accion_elegir_audio)) }
                OutlinedButton(onClick = alGrabarImportar) { Text(stringResource(Res.string.accion_grabar_importar)) }
            }
        }
        return
    }
    Column(Modifier.fillMaxSize()) {
        val desc = stringResource(Res.string.cd_audio_activo)
        OutlinedCard(onClick = { elegir = true }, modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp).semantics { contentDescription = desc }) {
            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.AudioFile, null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(audio.nombre, style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(Res.string.audio_activo_detalle, Formato.duracion(audio.duracionMs)), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Icon(Icons.Rounded.SwapHoriz, null)
            }
        }
        Box(Modifier.weight(1f)) { contenido(audio) }
    }
}

/** Lista de audios con búsqueda por nombre (Gestión completa llega en E8). */
@Composable
fun DialogoElegirAudio(app: EstadoApp, onCerrar: () -> Unit, alElegir: (Audio) -> Unit) {
    val todos by remember { app.bd.audioDao().observarTodos() }.collectAsState(emptyList())
    var filtro by remember { mutableStateOf("") }
    val normal = { t: String -> java.text.Normalizer.normalize(t, java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}"), "").lowercase() }
    val visibles = todos.filter { !it.enPapelera && (filtro.isBlank() || normal(filtro) in normal(it.nombre) || normal(filtro) in normal(it.notas)) }
    AlertDialog(
        onDismissRequest = onCerrar,
        title = { Text(stringResource(Res.string.accion_elegir_audio)) },
        text = {
            Column(Modifier.width(560.dp).heightIn(max = 520.dp)) {
                OutlinedTextField(filtro, { filtro = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text(stringResource(Res.string.gestion_buscar)) })
                Spacer(Modifier.height(8.dp))
                if (visibles.isEmpty()) Text(stringResource(Res.string.vacio_gestion_desc), modifier = Modifier.padding(16.dp))
                LazyColumn {
                    items(visibles, key = { it.id }) { a ->
                        ListItem(
                            headlineContent = { Text(a.nombre) },
                            supportingContent = { Text(stringResource(Res.string.esc_detalle_audio, Formato.duracion(a.duracionMs), a.formato, Formato.fecha(a.creadoEn))) },
                            modifier = Modifier.clickable { alElegir(a) },
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onCerrar) { Text(stringResource(Res.string.accion_cancelar)) } },
    )
}
