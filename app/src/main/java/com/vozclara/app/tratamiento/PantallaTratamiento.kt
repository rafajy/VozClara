package com.vozclara.app.tratamiento

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vozclara.app.R
import com.vozclara.app.comun.ui.PantallaSinAudioActivo

@Composable
fun PantallaTratamiento(alElegirAudio: () -> Unit, alGrabarImportar: () -> Unit) {
    PantallaSinAudioActivo(
        icono = Icons.Rounded.GraphicEq,
        texto = stringResource(R.string.vacio_tratar),
        alElegirAudio = alElegirAudio,
        alGrabarImportar = alGrabarImportar,
    )
}
