package com.vozclara.app.chat

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Article
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.QuestionAnswer
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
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
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vozclara.app.R
import com.vozclara.app.comun.Formato
import com.vozclara.app.comun.ModoUso
import com.vozclara.app.comun.ui.AccionVacio
import com.vozclara.app.comun.ui.EstadoVacio
import com.vozclara.app.comun.ui.LocalAvisos
import com.vozclara.app.comun.ui.PantallaSinAudioActivo
import com.vozclara.app.datos.bd.MensajeChat
import com.vozclara.app.motores.asr.MotivoSinNube
import com.vozclara.app.motores.nube.Proveedor
import com.vozclara.app.resumen.EleccionResumen
import com.vozclara.app.resumen.Markdown
import com.vozclara.app.resumen.MotorResumenElegido

/** Chat con el audio (E §9.1): preguntas sobre la transcripción con citas [mm:ss] tocables. */
@Composable
fun PantallaChat(alElegirAudio: () -> Unit, alGrabarImportar: () -> Unit, alTranscribir: () -> Unit, alAjustes: () -> Unit) {
    PantallaSinAudioActivo(
        icono = Icons.Rounded.QuestionAnswer,
        texto = stringResource(R.string.chat_vacio_audio),
        alElegirAudio = alElegirAudio,
        alGrabarImportar = alGrabarImportar,
    ) { _ -> ContenidoChat(hiltViewModel(), alTranscribir, alAjustes) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColumnScope.ContenidoChat(vm: ChatViewModel, alTranscribir: () -> Unit, alAjustes: () -> Unit) {
    val estado by vm.estado.collectAsStateWithLifecycle()
    val e = estado ?: return
    val modo by vm.modo.collectAsStateWithLifecycle()
    val a by vm.ajustes.collectAsStateWithLifecycle()
    val avisos = LocalAvisos.current
    LaunchedEffect(vm) { vm.avisos.collect { avisos.mostrar(it) } }
    val t = e.transcripcion
    if (t == null) {
        EstadoVacio(
            icono = Icons.AutoMirrored.Rounded.Article,
            titulo = stringResource(R.string.resumen_sin_texto),
            texto = stringResource(R.string.chat_sin_texto_desc),
            modifier = Modifier.weight(1f),
            acciones = listOf(AccionVacio(stringResource(R.string.accion_transcribir), alTranscribir)),
        )
        return
    }
    var pregunta by rememberSaveable(e.audio.id) { mutableStateOf("") }
    var aviso by remember { mutableStateOf<Proveedor?>(null) }
    var confirmarVaciar by remember { mutableStateOf(false) }
    val el by vm.eleccionActual.collectAsStateWithLifecycle()
    val listo = el is EleccionResumen.Local || el is EleccionResumen.Nube
    val sugeridas = sugerencias(t.conHablantes)

    fun enviar(texto: String) {
        if (texto.isBlank() || e.enCurso || !listo) return
        val pendiente = vm.avisoPendiente(el)
        if (pendiente != null) { pregunta = texto; aviso = pendiente; return }
        vm.preguntar(texto, el)
        pregunta = ""
    }

    val lista = rememberLazyListState()
    LaunchedEffect(e.mensajes.size, e.mensajes.lastOrNull()?.texto?.length) {
        if (e.mensajes.isNotEmpty()) lista.animateScrollToItem(e.mensajes.size)
    }
    LazyColumn(Modifier.fillMaxWidth().weight(1f), state = lista) {
        item(key = "cabecera") {
            if (e.mensajes.isEmpty()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.chat_intro), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(stringResource(R.string.chat_sugeridas), style = MaterialTheme.typography.titleSmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        sugeridas.forEach { s ->
                            SuggestionChip(onClick = { enviar(s) }, label = { Text(s) }, enabled = listo && !e.enCurso)
                        }
                    }
                }
            } else {
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { confirmarVaciar = true }, modifier = Modifier.heightIn(min = 48.dp)) {
                        Icon(Icons.Rounded.DeleteSweep, null); Spacer(Modifier.width(4.dp)); Text(stringResource(R.string.chat_vaciar))
                    }
                }
            }
        }
        items(e.mensajes, key = { it.id }) { m -> Burbuja(vm, m, modo, e.enCola) }
    }

    // ── Entrada ──
    Surface(tonalElevation = 2.dp) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (e.mensajes.isNotEmpty() && !e.enCurso) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    sugeridas.forEach { s -> SuggestionChip(onClick = { enviar(s) }, label = { Text(s) }, enabled = listo) }
                }
            }
            if (modo != ModoUso.SIMPLE) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MotorResumenElegido.entries.forEach { m ->
                        FilterChip(selected = a.motorChat == m.name, onClick = { vm.cambiarMotor(m) }, label = { Text(stringResource(m.titulo)) })
                    }
                }
            }
            LineaMotor(vm, el, alAjustes)
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = pregunta, onValueChange = { pregunta = it },
                    modifier = Modifier.weight(1f),
                    placeholder = { Text(stringResource(R.string.chat_pista)) },
                    maxLines = 4,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                )
                if (e.enCurso) {
                    IconButton(onClick = vm::cancelar) { Icon(Icons.Rounded.Stop, stringResource(R.string.chat_parar)) }
                } else {
                    IconButton(onClick = { enviar(pregunta) }, enabled = listo && pregunta.isNotBlank()) {
                        Icon(Icons.AutoMirrored.Rounded.Send, stringResource(R.string.chat_enviar))
                    }
                }
            }
        }
    }

    aviso?.let { p ->
        AlertDialog(
            onDismissRequest = { aviso = null },
            title = { Text(stringResource(R.string.resumen_privacidad_titulo, p.nombre)) },
            text = { Text(stringResource(if (p.entrenaConDatos) R.string.resumen_privacidad_desc else R.string.privacidad_aviso_envio_texto, p.nombre)) },
            confirmButton = { TextButton(onClick = { vm.aceptarAviso(p); aviso = null; enviar(pregunta) }) { Text(stringResource(R.string.resumen_privacidad_aceptar)) } },
            dismissButton = { TextButton(onClick = { aviso = null }) { Text(stringResource(R.string.cancelar)) } },
        )
    }
    if (confirmarVaciar) {
        AlertDialog(
            onDismissRequest = { confirmarVaciar = false },
            title = { Text(stringResource(R.string.chat_vaciar_titulo)) },
            text = { Text(stringResource(R.string.chat_vaciar_desc)) },
            confirmButton = { TextButton(onClick = { vm.vaciar(); confirmarVaciar = false }) { Text(stringResource(R.string.borrar)) } },
            dismissButton = { TextButton(onClick = { confirmarVaciar = false }) { Text(stringResource(R.string.cancelar)) } },
        )
    }
}

@Composable
private fun sugerencias(conHablantes: Boolean): List<String> {
    val base = stringArrayResource(R.array.chat_sugerencias).toList()
    return if (conHablantes) base + stringResource(R.string.chat_sugerencia_hablantes) else base
}

@Composable
private fun LineaMotor(vm: ChatViewModel, el: EleccionResumen, alAjustes: () -> Unit) {
    val (texto, problema) = when (el) {
        is EleccionResumen.Local, is EleccionResumen.Nube -> vm.descripcionMotor(el) to false
        is EleccionResumen.FaltaModelo -> stringResource(R.string.chat_falta_modelo) to true
        is EleccionResumen.NubeNoDisponible -> stringResource(
            when (el.motivo) {
                MotivoSinNube.SIN_CLAVES -> R.string.resumen_nube_sin_claves
                MotivoSinNube.AGOTADOS -> R.string.resumen_nube_agotados
                MotivoSinNube.SOLO_LOCAL -> R.string.resumen_nube_solo_local
                MotivoSinNube.SIN_RED -> R.string.resumen_nube_sin_red
            },
        ) to true
    }
    Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
        Text(texto, style = MaterialTheme.typography.bodySmall,
            color = if (problema) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
        if (problema) TextButton(onClick = alAjustes, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.resumen_ir_ajustes)) }
        vm.queEntrenan(el).takeIf { it.isNotEmpty() }?.let { n ->
            Text(stringResource(R.string.resumen_aviso_entrena, n.joinToString(", ")), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun Burbuja(vm: ChatViewModel, m: MensajeChat, modo: ModoUso, enCola: Boolean = false) {
    val usuario = m.esUsuario
    // La respuesta se anuncia con TalkBack cuando llega o termina.
    val anuncio = if (!usuario) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier
    Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).then(anuncio), contentAlignment = if (usuario) Alignment.CenterEnd else Alignment.CenterStart) {
        Surface(
            color = when {
                usuario -> MaterialTheme.colorScheme.primaryContainer
                m.estado == MensajeChat.ERROR -> MaterialTheme.colorScheme.errorContainer
                else -> MaterialTheme.colorScheme.surfaceVariant
            },
            shape = MaterialTheme.shapes.large,
            modifier = Modifier.widthIn(max = 560.dp),
        ) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                when {
                    usuario -> Text(m.texto, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onPrimaryContainer)
                    m.estado == MensajeChat.EN_CURSO && m.texto.isBlank() -> Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(if (enCola) R.string.chat_en_cola else R.string.chat_pensando), style = MaterialTheme.typography.bodyMedium)
                    }
                    m.estado == MensajeChat.ERROR -> {
                        if (m.texto.isNotBlank()) Markdown(m.texto, vm::saltar)
                        Text(m.error ?: stringResource(R.string.chat_error_generico), style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onErrorContainer)
                    }
                    else -> {
                        Markdown(m.texto, vm::saltar)
                        if (m.estado == MensajeChat.HECHO) {
                            val origen = listOfNotNull(
                                vm.nombreMotor(m).takeIf { it.isNotBlank() && modo != ModoUso.SIMPLE },
                                Formato.fecha(m.creadoEn),
                            ).joinToString(" · ")
                            Text(origen, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}
