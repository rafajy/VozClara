package com.vozclara.app.trabajos

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.HourglassEmpty
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.vozclara.app.R
import com.vozclara.app.comun.Formato
import com.vozclara.app.comun.ui.EstadoVacio
import com.vozclara.app.datos.bd.AudioDao
import com.vozclara.app.datos.bd.Trabajo
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject
import kotlin.math.roundToInt

/** Un trabajo con el nombre de su audio, para la lista. */
data class TrabajoMostrado(val trabajo: Trabajo, val nombreAudio: String?)

@HiltViewModel
class TrabajosViewModel @Inject constructor(private val cola: ColaTrabajos, audios: AudioDao) : ViewModel() {
    val activos: StateFlow<List<Trabajo>> = cola.activos.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val lista: StateFlow<List<TrabajoMostrado>> = combine(cola.todos, audios.observarTodos()) { ts, as_ ->
        val nombres = as_.associate { it.id to it.nombre }
        ts.map { TrabajoMostrado(it, nombres[it.audioId]) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun cancelar(t: Trabajo) { viewModelScope.launch { cola.cancelar(t.id) } }
    fun limpiar() { viewModelScope.launch { cola.limpiarTerminados() } }
}

/** Cola de trabajos (§0.3): en curso y en cola con progreso y cancelar; debajo, los terminados (con errores). */
@Composable
fun PantallaTrabajos(vm: TrabajosViewModel = hiltViewModel()) {
    val lista by vm.lista.collectAsStateWithLifecycle()
    if (lista.isEmpty()) {
        EstadoVacio(
            icono = Icons.Rounded.HourglassEmpty,
            titulo = stringResource(R.string.vacio_trabajos_titulo),
            texto = stringResource(R.string.vacio_trabajos_desc),
        )
        return
    }
    val (activos, terminados) = lista.partition { it.trabajo.activo }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (activos.isNotEmpty()) {
            item { Cabecera(stringResource(R.string.trabajos_activos)) }
            items(activos, key = { it.trabajo.id }) { TarjetaTrabajo(it) { vm.cancelar(it.trabajo) } }
        }
        if (terminados.isNotEmpty()) {
            item { Cabecera(stringResource(R.string.trabajos_recientes)) }
            items(terminados, key = { it.trabajo.id }) { TarjetaTrabajo(it, null) }
            item {
                TextButton(onClick = vm::limpiar, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.trabajos_limpiar)) }
            }
        }
    }
}

@Composable
private fun Cabecera(texto: String) {
    Text(texto, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 8.dp).semantics { heading() })
}

@Composable
private fun TarjetaTrabajo(m: TrabajoMostrado, alCancelar: (() -> Unit)?) {
    val t = m.trabajo
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                stringResource(R.string.trabajo_titulo, stringResource(when (t.tipo) { Trabajo.TIPO_HABLANTES -> R.string.trabajo_tipo_hablantes; Trabajo.TIPO_TRATAR -> R.string.trabajo_tipo_tratar; Trabajo.TIPO_RESUMIR -> R.string.trabajo_tipo_resumir; else -> R.string.trabajo_tipo_transcribir }), m.nombreAudio ?: stringResource(R.string.audio_borrado)),
                style = MaterialTheme.typography.titleMedium,
            )
            val estado = when (t.estado) {
                Trabajo.EN_COLA -> stringResource(R.string.etapa_en_cola)
                Trabajo.EN_CURSO -> when (t.etapa) {
                    ColaTrabajos.ETAPA_CANCELANDO -> stringResource(R.string.etapa_cancelando)
                    TranscripcionWorker.ETAPA_PREPARANDO -> stringResource(R.string.etapa_preparando)
                    TranscripcionWorker.ETAPA_CARGANDO -> stringResource(R.string.etapa_cargando)
                    // Tratar y resumir guardan la etapa ya como texto; transcribir, como identificador.
                    else -> if (t.tipo == Trabajo.TIPO_TRATAR || t.tipo == Trabajo.TIPO_RESUMIR) {
                        val etapa = t.etapa.ifBlank { stringResource(R.string.etapa_preparando) }
                        t.restanteS?.let { stringResource(R.string.notif_restante, etapa, com.vozclara.app.transcripcion.textoTiempo(it)) } ?: etapa
                    } else t.restanteS?.let { stringResource(R.string.progreso_restante, (t.progreso * 100).roundToInt(), com.vozclara.app.transcripcion.textoTiempo(it)) }
                        ?: stringResource(R.string.etapa_transcribiendo)
                }
                Trabajo.HECHO -> t.error ?: stringResource(R.string.trabajo_estado_hecho)
                Trabajo.ERROR -> stringResource(R.string.trabajo_estado_error, t.error.orEmpty())
                else -> stringResource(R.string.trabajo_estado_cancelado)
            }
            Text(estado, style = MaterialTheme.typography.bodyMedium,
                color = if (t.estado == Trabajo.ERROR) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
            if (t.estado == Trabajo.EN_CURSO) LinearProgressIndicator(progress = { t.progreso }, modifier = Modifier.fillMaxWidth())
            Text(Formato.fecha(t.creadoEn), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (alCancelar != null) {
                OutlinedButton(onClick = alCancelar, enabled = t.etapa != ColaTrabajos.ETAPA_CANCELANDO, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.cancelar))
                }
            }
        }
    }
}
