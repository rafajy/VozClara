package com.vozclara.app.resumen

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Summarize
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vozclara.app.R
import com.vozclara.app.comun.ui.PantallaSinAudioActivo

@Composable
fun PantallaResumen(alElegirAudio: () -> Unit, alGrabarImportar: () -> Unit) {
    PantallaSinAudioActivo(
        icono = Icons.Rounded.Summarize,
        texto = stringResource(R.string.vacio_resumir),
        alElegirAudio = alElegirAudio,
        alGrabarImportar = alGrabarImportar,
    )
}
