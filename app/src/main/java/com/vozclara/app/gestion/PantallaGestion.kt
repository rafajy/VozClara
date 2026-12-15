package com.vozclara.app.gestion

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vozclara.app.R
import com.vozclara.app.comun.ui.AccionVacio
import com.vozclara.app.comun.ui.EstadoVacio

@Composable
fun PantallaGestion(alGrabarImportar: () -> Unit) {
    EstadoVacio(
        icono = Icons.Rounded.LibraryMusic,
        titulo = stringResource(R.string.vacio_gestion_titulo),
        texto = stringResource(R.string.vacio_gestion_desc),
        acciones = listOf(AccionVacio(stringResource(R.string.accion_grabar_importar), alGrabarImportar)),
    )
}
