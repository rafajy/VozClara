package com.vozclara.app.texto

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Article
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vozclara.app.R
import com.vozclara.app.comun.ui.PantallaSinAudioActivo

@Composable
fun PantallaTexto(alElegirAudio: () -> Unit, alGrabarImportar: () -> Unit) {
    PantallaSinAudioActivo(
        icono = Icons.AutoMirrored.Rounded.Article,
        texto = stringResource(R.string.vacio_texto),
        alElegirAudio = alElegirAudio,
        alGrabarImportar = alGrabarImportar,
    )
}
