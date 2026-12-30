package com.vozclara.app.comun.ui

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import com.vozclara.app.comun.Plataforma

/**
 * Texto de ayuda al pasar el ratón por un botón de solo icono (PC). En el móvil no hace nada: allí la descripción del
 * icono la lee TalkBack y una pulsación larga ya tiene otros usos.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConAyuda(texto: String, contenido: @Composable () -> Unit) {
    if (!Plataforma.PC) { contenido(); return }
    TooltipBox(
        positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(),
        tooltip = { PlainTooltip { Text(texto) } },
        state = rememberTooltipState(),
    ) { contenido() }
}
