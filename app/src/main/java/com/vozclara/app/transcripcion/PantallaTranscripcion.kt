package com.vozclara.app.transcripcion

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vozclara.app.R
import com.vozclara.app.comun.ui.PantallaSinAudioActivo

@Composable
fun PantallaTranscripcion(alElegirAudio: () -> Unit, alGrabarImportar: () -> Unit) {
    PantallaSinAudioActivo(
        icono = Icons.Rounded.Subtitles,
        texto = stringResource(R.string.vacio_transcribir),
        alElegirAudio = alElegirAudio,
        alGrabarImportar = alGrabarImportar,
    )
}
