package com.vozclara.app.inicio

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.material3.Button
import androidx.compose.material3.TextButton
import androidx.compose.foundation.shape.RoundedCornerShape
import kotlinx.coroutines.flow.map
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.vozclara.app.Destino
import com.vozclara.app.R
import com.vozclara.app.comun.EstadoGlobal
import com.vozclara.app.comun.Formato
import com.vozclara.app.comun.ui.LocalAvisos
import com.vozclara.app.reproductor.BotonReproducir
import com.vozclara.app.reproductor.ControlReproductor
import com.vozclara.app.datos.bd.Audio
import com.vozclara.app.datos.bd.AudioConEstado
import com.vozclara.app.datos.bd.GestionDao
import com.vozclara.app.gestion.IconosEstado
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject
import kotlinx.coroutines.launch

@HiltViewModel
class InicioViewModel @Inject constructor(
    gestion: GestionDao,
    private val global: EstadoGlobal,
    val reproductor: ControlReproductor,
    private val flujo: com.vozclara.app.trabajos.FlujoAutomatico,
) : ViewModel() {
    /** «Hacerlo todo» sobre el último audio (docs/01_ESPECIFICACION.md §0.4). */
    fun hacerloTodo(id: Long) {
        global.cambiarAudioActivo(id)
        viewModelScope.launch {
            try { flujo.hacerloTodo(id) } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { android.util.Log.w("VozClaraInicio", "No se pudo lanzar «Hacerlo todo»", e) }
        }
    }
    val recientes: StateFlow<List<AudioConEstado>> = gestion.observarRecientesConEstado(3)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    fun activar(id: Long) = global.cambiarAudioActivo(id)
    /** El tutorial se ofrece en Inicio hasta que se ve o se descarta (null mientras cargan los ajustes). */
    val ofrecerTutorial: StateFlow<Boolean> = global.ajustes.map { it != null && !it.tutorialVisto }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)
    fun marcarTutorialVisto() = global.marcarTutorialVisto()
}

@Composable
fun PantallaInicio(
    alIrA: (Destino) -> Unit,
    vm: InicioViewModel = hiltViewModel(),
) {
    val recientes by vm.recientes.collectAsStateWithLifecycle()
    val ofrecerTutorial by vm.ofrecerTutorial.collectAsStateWithLifecycle()
    var verTutorial by rememberSaveable { mutableStateOf(false) }
    if (verTutorial) com.vozclara.app.comun.ui.DialogoTutorial { verTutorial = false; vm.marcarTutorialVisto() }
    val avisos = LocalAvisos.current
    val sinAudio = stringResource(R.string.inicio_hacerlo_todo_sin_audio)
    val enMarcha = stringResource(R.string.inicio_hacerlo_todo_en_marcha)

    LazyVerticalGrid(
        columns = GridCells.Fixed(2),
        contentPadding = PaddingValues(16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Column {
                Text(stringResource(R.string.inicio_saludo), style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(16.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    ExtendedFloatingActionButton(
                        onClick = { alIrA(Destino.GRABAR) },
                        icon = { Icon(Icons.Rounded.Mic, contentDescription = null) },
                        text = { Text(stringResource(R.string.inicio_grabar_ahora)) },
                    )
                    FilledTonalButton(
                        onClick = {
                            val ultimo = recientes.firstOrNull()?.audio
                            if (ultimo == null) avisos.mostrar(sinAudio)
                            else { vm.hacerloTodo(ultimo.id); avisos.mostrar(enMarcha.format(ultimo.nombre)) }
                        },
                        modifier = Modifier.heightIn(min = 56.dp),
                    ) {
                        Icon(Icons.Rounded.AutoAwesome, contentDescription = null)
                        Spacer(Modifier.size(8.dp))
                        Text(stringResource(R.string.inicio_hacerlo_todo))
                    }
                }
            }
        }
        if (ofrecerTutorial) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                    shape = RoundedCornerShape(20.dp),
                    modifier = Modifier.animateItem(),
                ) {
                    Column(Modifier.padding(16.dp)) {
                        Text(stringResource(R.string.tutorial_inicio_titulo), style = MaterialTheme.typography.titleMedium)
                        Text(stringResource(R.string.tutorial_inicio_texto), style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                            Button(onClick = { verTutorial = true }, modifier = Modifier.heightIn(min = 48.dp)) {
                                Text(stringResource(R.string.tutorial_ver))
                            }
                            TextButton(onClick = vm::marcarTutorialVisto, modifier = Modifier.heightIn(min = 48.dp)) {
                                Text(stringResource(R.string.tutorial_inicio_ahora_no))
                            }
                        }
                    }
                }
            }
        }
        items(Destino.entries) { d -> TarjetaFuncion(d) { alIrA(d) } }
        item(span = { GridItemSpan(maxLineSpan) }) {
            Text(
                stringResource(R.string.inicio_recientes),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier
                    .padding(top = 12.dp)
                    .semantics { heading() },
            )
        }
        if (recientes.isEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Text(
                    stringResource(R.string.inicio_recientes_vacio),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            items(recientes, key = { it.audio.id }, span = { GridItemSpan(maxLineSpan) }) { r ->
                val a = r.audio
                // Toque = abrir (pasa a ser el audio activo y se abre Gestión); ▶ = reproducir sin abrir.
                ListItem(
                    headlineContent = { Text(a.nombre, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    supportingContent = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(Formato.duracion(a.duracionMs), modifier = Modifier.padding(end = 12.dp))
                            IconosEstado(r)
                        }
                    },
                    trailingContent = { BotonReproducir(a, vm.reproductor) },
                    modifier = Modifier.clickable {
                        vm.activar(a.id)
                        alIrA(Destino.GESTION)
                    },
                )
            }
        }
    }
}

@Composable
private fun TarjetaFuncion(d: Destino, alPulsar: () -> Unit) {
    val esquema = MaterialTheme.colorScheme
    val (fondo: Color, texto: Color) = when (d.ordinal % 3) {
        0 -> esquema.primaryContainer to esquema.onPrimaryContainer
        1 -> esquema.secondaryContainer to esquema.onSecondaryContainer
        else -> esquema.tertiaryContainer to esquema.onTertiaryContainer
    }
    Card(
        onClick = alPulsar,
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = fondo, contentColor = texto),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 120.dp),
    ) {
        Column(Modifier.padding(16.dp)) {
            Icon(d.iconoSeleccionado, contentDescription = null, modifier = Modifier.size(40.dp))
            Spacer(Modifier.height(8.dp))
            Text(stringResource(d.titulo), style = MaterialTheme.typography.titleMedium)
            val lineasSub = if (androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.3f) 4 else 2
            Text(
                stringResource(d.subtitulo),
                style = MaterialTheme.typography.bodySmall,
                // Con letra muy grande el subtítulo puede ocupar hasta 4 líneas (todas las tarjetas igual de altas).
                minLines = lineasSub,
                maxLines = lineasSub,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
