package com.vozclara.app.comun.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.vozclara.app.R
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/** Muestra un aviso breve (snackbar) desde cualquier pantalla; opcionalmente con una acción («Deshacer»). */
fun interface Avisos {
    fun mostrar(texto: String, accion: String?, alAccion: (() -> Unit)?)
    fun mostrar(texto: String) = mostrar(texto, null, null)
}

val LocalAvisos = staticCompositionLocalOf<Avisos> { Avisos { _, _, _ -> } }

/** Acción de un estado vacío. */
data class AccionVacio(val texto: String, val alPulsar: () -> Unit)

/**
 * Estado vacío: ilustración simple (icono sobre círculo de color), texto amable y botones.
 * La primera acción es la principal (botón relleno); la segunda, tonal.
 */
@Composable
fun EstadoVacio(
    icono: ImageVector,
    titulo: String,
    texto: String,
    modifier: Modifier = Modifier,
    acciones: List<AccionVacio> = emptyList(),
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 32.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Ilustracion(icono)
        Spacer(Modifier.height(24.dp))
        Text(
            titulo,
            style = MaterialTheme.typography.titleLarge,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() },
        )
        Spacer(Modifier.height(8.dp))
        Text(
            texto,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        if (acciones.isNotEmpty()) {
            Spacer(Modifier.height(24.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                acciones.forEachIndexed { i, a ->
                    if (i == 0) {
                        Button(onClick = a.alPulsar, modifier = Modifier.heightIn(min = 48.dp)) { Text(a.texto) }
                    } else {
                        FilledTonalButton(onClick = a.alPulsar, modifier = Modifier.heightIn(min = 48.dp)) { Text(a.texto) }
                    }
                }
            }
        }
    }
}

/** Ilustración vectorial propia: icono grande sobre dos círculos concéntricos (decorativa). */
@Composable
fun Ilustracion(icono: ImageVector) {
    Box(contentAlignment = Alignment.Center) {
        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f), modifier = Modifier.size(144.dp)) {}
        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.size(104.dp)) {}
        Icon(icono, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(52.dp))
    }
}

/**
 * Pantallas que trabajan sobre el audio activo (Tratar, Transcribir, Texto, Resumir) cuando aún no hay ninguno:
 * tarjeta de audio activo vacía + estado vacío con «Elegir audio» y «Grabar o importar».
 */
@Composable
fun PantallaSinAudioActivo(
    icono: ImageVector,
    texto: String,
    alElegirAudio: () -> Unit,
    alGrabarImportar: () -> Unit,
    vm: AudioActivoViewModel = hiltViewModel(),
    /** Herramientas de la pantalla para el audio activo (null = «Muy pronto»). */
    contenido: (@Composable androidx.compose.foundation.layout.ColumnScope.(com.vozclara.app.datos.bd.AudioConEstado) -> Unit)? = null,
) {
    val audio by vm.audio.collectAsStateWithLifecycle()
    val elegido = audio
    if (elegido != null && contenido != null) {
        Column(Modifier.fillMaxSize()) {
            TarjetaAudioActivo(elegido, alPulsar = alElegirAudio)
            contenido(elegido)
        }
        return
    }
    if (elegido != null) {
        // Hay audio activo: las herramientas de esta pantalla llegan en sus fases.
        Column(Modifier.fillMaxSize()) {
            TarjetaAudioActivo(elegido, alPulsar = alElegirAudio)
            EstadoVacio(
                icono = icono,
                titulo = stringResource(R.string.funcion_proxima_titulo),
                texto = stringResource(R.string.funcion_proxima),
                modifier = Modifier.weight(1f),
            )
        }
        return
    }
    Column(Modifier.fillMaxSize()) {
        TarjetaAudioActivoVacia(alPulsar = alElegirAudio)
        EstadoVacio(
            icono = icono,
            titulo = stringResource(R.string.audio_activo_ninguno),
            texto = texto,
            modifier = Modifier.weight(1f),
            acciones = listOf(
                AccionVacio(stringResource(R.string.accion_elegir_audio), alElegirAudio),
                AccionVacio(stringResource(R.string.accion_grabar_importar), alGrabarImportar),
            ),
        )
    }
}

@Composable
fun TarjetaAudioActivoVacia(alPulsar: () -> Unit) {
    Card(
        onClick = alPulsar,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
    ) {
        Row(Modifier.padding(16.dp).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.AudioFile, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(12.dp))
            Column {
                Text(stringResource(R.string.audio_activo_ninguno), style = MaterialTheme.typography.titleMedium)
                Text(
                    stringResource(R.string.audio_activo_ninguno_desc),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@dagger.hilt.android.lifecycle.HiltViewModel
class AudioActivoViewModel @javax.inject.Inject constructor(
    global: com.vozclara.app.comun.EstadoGlobal,
    dao: com.vozclara.app.datos.bd.GestionDao,
) : androidx.lifecycle.ViewModel() {
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val audio: kotlinx.coroutines.flow.StateFlow<com.vozclara.app.datos.bd.AudioConEstado?> = global.ajustes
        .map { it?.audioActivoId }
        .distinctUntilChanged()
        .flatMapLatest { id -> if (id == null) flowOf(null) else dao.observarConEstado(id) }
        // Un audio en la papelera no se muestra como activo.
        .map { it?.takeUnless { a -> a.audio.enPapelera } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
}

/** Tarjeta del audio activo (§0.2): nombre, duración e iconos de estado; al tocarla se elige otro audio. */
@Composable
fun TarjetaAudioActivo(conEstado: com.vozclara.app.datos.bd.AudioConEstado, alPulsar: () -> Unit) {
    val audio = conEstado.audio
    Card(
        onClick = alPulsar,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
    ) {
        Row(Modifier.padding(16.dp).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.AudioFile, contentDescription = null)
            Spacer(Modifier.width(12.dp))
            Column {
                Text(audio.nombre, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                Text(
                    stringResource(R.string.audio_activo_detalle, com.vozclara.app.comun.Formato.duracion(audio.duracionMs)),
                    style = MaterialTheme.typography.bodyMedium,
                )
                com.vozclara.app.gestion.IconosEstado(conEstado, Modifier.padding(top = 4.dp))
            }
        }
    }
}

/**
 * Error en lenguaje llano (docs/03_DISENO_UI.md › Estados): explicación + «Reintentar» y, en Avanzado,
 * «Ver detalles» con las últimas líneas del registro de errores.
 */
@Composable
fun TarjetaError(titulo: String, texto: String?, alReintentar: (() -> Unit)?, conDetalles: Boolean) {
    val contexto = androidx.compose.ui.platform.LocalContext.current
    val vacio = androidx.compose.ui.res.stringResource(com.vozclara.app.R.string.diag_registro_vacio)
    var detalles by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<String?>(null) }
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer, contentColor = MaterialTheme.colorScheme.onErrorContainer),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(titulo, style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
            if (!texto.isNullOrBlank()) Text(texto, style = MaterialTheme.typography.bodyMedium)
            if (alReintentar != null || conDetalles) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
                    if (alReintentar != null) {
                        Button(onClick = alReintentar, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text(androidx.compose.ui.res.stringResource(com.vozclara.app.R.string.reintentar))
                        }
                    }
                    if (conDetalles) {
                        androidx.compose.material3.TextButton(
                            onClick = {
                                detalles = com.vozclara.app.comun.RegistroErrores.leer(contexto).takeLast(LARGO_DETALLES)
                                    .ifBlank { vacio }
                            },
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) { Text(androidx.compose.ui.res.stringResource(com.vozclara.app.R.string.ver_detalles)) }
                    }
                }
            }
        }
    }
    detalles?.let { d ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { detalles = null },
            title = { Text(androidx.compose.ui.res.stringResource(com.vozclara.app.R.string.ver_detalles)) },
            text = {
                androidx.compose.foundation.text.selection.SelectionContainer(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                    Text(d, style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = { detalles = null }) {
                    Text(androidx.compose.ui.res.stringResource(com.vozclara.app.R.string.cerrar))
                }
            },
        )
    }
}

private const val LARGO_DETALLES = 3000
