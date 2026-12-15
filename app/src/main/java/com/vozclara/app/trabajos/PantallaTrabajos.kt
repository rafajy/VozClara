package com.vozclara.app.trabajos

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.HourglassEmpty
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vozclara.app.R
import com.vozclara.app.comun.ui.EstadoVacio

@Composable
fun PantallaTrabajos() {
    EstadoVacio(
        icono = Icons.Rounded.HourglassEmpty,
        titulo = stringResource(R.string.vacio_trabajos_titulo),
        texto = stringResource(R.string.vacio_trabajos_desc),
    )
}
