package com.vozclara.app.gestion

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.vozclara.app.R
import com.vozclara.app.comun.EstadoGlobal
import com.vozclara.app.comun.Formato
import com.vozclara.app.comun.ui.AccionVacio
import com.vozclara.app.comun.ui.EstadoVacio
import com.vozclara.app.comun.ui.LocalAvisos
import com.vozclara.app.datos.bd.Audio
import com.vozclara.app.datos.bd.AudioDao
import com.vozclara.app.datos.bd.OrigenAudio
import com.vozclara.app.reproductor.BotonReproducir
import com.vozclara.app.reproductor.ControlReproductor
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

@HiltViewModel
class GestionViewModel @Inject constructor(
    dao: AudioDao,
    private val global: EstadoGlobal,
    val reproductor: ControlReproductor,
) : ViewModel() {
    /** null mientras se carga la primera vez (evita mostrar el estado vacío un instante). */
    val audios: StateFlow<List<Audio>?> = dao.observarTodos().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val activo: StateFlow<Long?> = global.ajustes.map { it?.audioActivoId }.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    fun activar(id: Long) = global.cambiarAudioActivo(id)
}

/** Gestión de audios. Fase 02: lista básica (nombre, duración, fecha, tamaño); la gestión completa llega en la fase 04. */
@Composable
fun PantallaGestion(alGrabarImportar: () -> Unit, vm: GestionViewModel = hiltViewModel()) {
    val audios by vm.audios.collectAsStateWithLifecycle()
    val activo by vm.activo.collectAsStateWithLifecycle()
    val lista = audios ?: return
    if (lista.isEmpty()) {
        EstadoVacio(
            icono = Icons.Rounded.LibraryMusic,
            titulo = stringResource(R.string.vacio_gestion_titulo),
            texto = stringResource(R.string.vacio_gestion_desc),
            acciones = listOf(AccionVacio(stringResource(R.string.accion_grabar_importar), alGrabarImportar)),
        )
        return
    }
    val avisos = LocalAvisos.current
    val contexto = LocalContext.current
    val recursos = LocalResources.current
    LazyColumn(contentPadding = PaddingValues(vertical = 8.dp)) {
        items(lista, key = { it.id }) { a ->
            val esActivo = a.id == activo
            ListItem(
                headlineContent = { Text(a.nombre, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                supportingContent = {
                    Text(stringResource(R.string.gestion_detalle, Formato.duracion(a.duracionMs), a.formato, Formato.fecha(a.creadoEn), Formato.tamano(contexto, a.tamanoBytes)))
                },
                leadingContent = {
                    Icon(
                        when (a.origen) { OrigenAudio.GRABADO -> Icons.Rounded.Mic; OrigenAudio.COMPARTIDO -> Icons.Rounded.Share; else -> Icons.Rounded.FileDownload },
                        contentDescription = stringResource(
                            when (a.origen) { OrigenAudio.GRABADO -> R.string.origen_grabado; OrigenAudio.COMPARTIDO -> R.string.origen_compartido; else -> R.string.origen_importado },
                        ),
                    )
                },
                trailingContent = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (esActivo) Icon(Icons.Rounded.CheckCircle, contentDescription = stringResource(R.string.cd_audio_activo), tint = MaterialTheme.colorScheme.primary)
                        BotonReproducir(a, vm.reproductor)
                    }
                },
                colors = if (esActivo) ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.secondaryContainer) else ListItemDefaults.colors(),
                modifier = Modifier
                    .semantics { selected = esActivo }
                    .clickable {
                        vm.activar(a.id)
                        avisos.mostrar(recursos.getString(R.string.gestion_activado, a.nombre))
                    },
            )
            HorizontalDivider()
        }
    }
}
