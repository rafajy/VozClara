package com.vozclara.escritorio.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import com.vozclara.app.comun.TemaApp
import com.vozclara.app.comun.tema.FormasVozClara
import com.vozclara.app.comun.tema.LocalApariencia
import com.vozclara.app.comun.tema.PaletaClara
import com.vozclara.app.comun.tema.PaletaOscura
import com.vozclara.app.comun.tema.conAcento
import com.vozclara.app.comun.tema.conAltoContraste
import com.vozclara.app.datos.ajustes.AjustesApariencia

/** El tema de la app Android, sin color dinámico (en el PC no hay Material You): paleta propia o acento elegido. */
@Composable
fun TemaEscritorio(tema: TemaApp, apariencia: AjustesApariencia, contenido: @Composable () -> Unit) {
    val oscuro = when (tema) {
        TemaApp.SISTEMA -> isSystemInDarkTheme()
        TemaApp.CLARO -> false
        TemaApp.OSCURO -> true
    }
    var esquema = if (oscuro) PaletaOscura else PaletaClara
    val semilla = AjustesApariencia.ACENTOS.getOrNull(apariencia.acento)
    if (semilla != null && apariencia.acento > 0) esquema = conAcento(esquema, semilla.toInt(), oscuro)
    if (apariencia.altoContraste) esquema = conAltoContraste(esquema)
    val densidad = LocalDensity.current
    CompositionLocalProvider(
        LocalDensity provides Density(densidad.density, densidad.fontScale * apariencia.escalaTexto.coerceIn(0.7f, 2f)),
        LocalApariencia provides apariencia,
    ) {
        MaterialTheme(colorScheme = esquema, typography = Typography(), shapes = FormasVozClara, content = contenido)
    }
}
