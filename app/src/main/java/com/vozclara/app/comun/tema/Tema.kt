package com.vozclara.app.comun.tema

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import com.vozclara.app.datos.ajustes.AjustesApariencia
import androidx.compose.ui.platform.LocalContext
import com.vozclara.app.comun.TemaApp

@Composable
fun esTemaOscuro(tema: TemaApp): Boolean = when (tema) {
    TemaApp.SISTEMA -> isSystemInDarkTheme()
    TemaApp.CLARO -> false
    TemaApp.OSCURO -> true
}

@Composable
fun esquemaColores(oscuro: Boolean, dinamico: Boolean): ColorScheme {
    val contexto = LocalContext.current
    return when {
        dinamico && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (oscuro) dynamicDarkColorScheme(contexto) else dynamicLightColorScheme(contexto)
        oscuro -> PaletaOscura
        else -> PaletaClara
    }
}

@Composable
fun TemaVozClara(
    tema: TemaApp = TemaApp.SISTEMA,
    colorDinamico: Boolean = true,
    apariencia: AjustesApariencia = AjustesApariencia(),
    contenido: @Composable () -> Unit,
) {
    val oscuro = esTemaOscuro(tema)
    var esquema = esquemaColores(oscuro, colorDinamico)
    val semilla = AjustesApariencia.ACENTOS.getOrNull(apariencia.acento)
    val dinamicoActivo = colorDinamico && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    if (!dinamicoActivo && semilla != null && apariencia.acento > 0) esquema = conAcento(esquema, semilla.toInt(), oscuro)
    if (apariencia.altoContraste) esquema = conAltoContraste(esquema)
    val densidad = LocalDensity.current
    val escala = apariencia.escalaTexto.coerceIn(0.7f, 2f)
    CompositionLocalProvider(
        LocalDensity provides Density(densidad.density, densidad.fontScale * escala),
        LocalApariencia provides apariencia,
    ) {
        MaterialTheme(
            colorScheme = esquema,
            typography = Typography(),
            shapes = FormasVozClara,
            content = contenido,
        )
    }
}
