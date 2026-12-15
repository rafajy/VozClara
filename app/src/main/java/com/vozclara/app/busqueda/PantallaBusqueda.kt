package com.vozclara.app.busqueda

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Search
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vozclara.app.R
import com.vozclara.app.comun.ui.EstadoVacio

@Composable
fun PantallaBusqueda() {
    EstadoVacio(
        icono = Icons.Rounded.Search,
        titulo = stringResource(R.string.vacio_busqueda_titulo),
        texto = stringResource(R.string.vacio_busqueda_desc),
    )
}
