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
import com.vozclara.app.R

/** Muestra un aviso breve (snackbar) desde cualquier pantalla. */
fun interface Avisos { fun mostrar(texto: String) }

val LocalAvisos = staticCompositionLocalOf<Avisos> { Avisos { } }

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
) {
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
