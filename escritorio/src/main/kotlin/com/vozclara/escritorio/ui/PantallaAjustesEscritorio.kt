package com.vozclara.escritorio.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.vozclara.app.ajustes.PantallaAjustes
import com.vozclara.app.ajustes.PantallaSeccionAjustes
import com.vozclara.app.ajustes.SeccionAjustes

/**
 * Ajustes en el PC: los de Android (mismas secciones y mismos ajustes), en dos paneles porque hay sitio a lo ancho:
 * la lista de secciones a la izquierda y la sección abierta a la derecha. La sección seleccionada se marca.
 */
@Composable
fun PantallaAjustesEscritorio(
    seccion: SeccionAjustes,
    alSeccion: (SeccionAjustes) -> Unit,
    alTrabajos: () -> Unit,
    alPapelera: () -> Unit,
) {
    Row(Modifier.fillMaxSize()) {
        Box(Modifier.width(300.dp).fillMaxHeight()) {
            PantallaAjustes(alAbrir = alSeccion, seleccionada = seccion)
        }
        VerticalDivider()
        Box(Modifier.weight(1f).fillMaxHeight().background(MaterialTheme.colorScheme.surface)) {
            PantallaSeccionAjustes(seccion, alTrabajos = alTrabajos, alPapelera = alPapelera, alSeccion = alSeccion)
        }
    }
}
