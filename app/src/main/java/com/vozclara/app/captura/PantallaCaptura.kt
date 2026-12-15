package com.vozclara.app.captura

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vozclara.app.R
import com.vozclara.app.comun.ui.AccionVacio
import com.vozclara.app.comun.ui.EstadoVacio
import com.vozclara.app.comun.ui.LocalAvisos

/** Grabar e importar. Fase 01: solo el estado vacío; la grabación y la importación llegan en la fase 02. */
@Composable
fun PantallaCaptura() {
    val avisos = LocalAvisos.current
    val pronto = stringResource(R.string.proximamente)
    EstadoVacio(
        icono = Icons.Rounded.Mic,
        titulo = stringResource(R.string.vacio_grabar_titulo),
        texto = stringResource(R.string.vacio_grabar_desc),
        acciones = listOf(
            AccionVacio(stringResource(R.string.accion_grabar)) { avisos.mostrar(pronto) },
            AccionVacio(stringResource(R.string.accion_importar)) { avisos.mostrar(pronto) },
        ),
    )
}
