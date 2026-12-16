package com.vozclara.app.comun.tema

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.core.graphics.ColorUtils
import com.vozclara.app.datos.ajustes.AjustesApariencia
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.vozclara.app.comun.TemaApp

// Paleta de respaldo (docs/03_DISENO_UI.md): primario azul-violeta #5B5BD6, secundario turquesa #14B8A6,
// terciario ámbar #F59E0B. Tonos derivados a mano siguiendo el esquema tonal de Material 3 (contraste AA).
private val PaletaClara = lightColorScheme(
    primary = Color(0xFF4C4CC4),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFE1E0FF),
    onPrimaryContainer = Color(0xFF14126B),
    secondary = Color(0xFF006A60),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFA6F2E4),
    onSecondaryContainer = Color(0xFF00201C),
    tertiary = Color(0xFF855400),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFFFDDB4),
    onTertiaryContainer = Color(0xFF2A1800),
    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
    background = Color(0xFFFBF8FF),
    onBackground = Color(0xFF1B1B21),
    surface = Color(0xFFFBF8FF),
    onSurface = Color(0xFF1B1B21),
    surfaceVariant = Color(0xFFE4E1EC),
    onSurfaceVariant = Color(0xFF46464F),
    outline = Color(0xFF777680),
    outlineVariant = Color(0xFFC7C5D0),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF5F2FA),
    surfaceContainer = Color(0xFFEFEDF4),
    surfaceContainerHigh = Color(0xFFE9E7EF),
    surfaceContainerHighest = Color(0xFFE4E1E9),
    inverseSurface = Color(0xFF303036),
    inverseOnSurface = Color(0xFFF2EFF7),
    inversePrimary = Color(0xFFC0C1FF),
)

private val PaletaOscura = darkColorScheme(
    primary = Color(0xFFC0C1FF),
    onPrimary = Color(0xFF242592),
    primaryContainer = Color(0xFF3C3CAB),
    onPrimaryContainer = Color(0xFFE1E0FF),
    secondary = Color(0xFF8AD5C8),
    onSecondary = Color(0xFF003731),
    secondaryContainer = Color(0xFF005048),
    onSecondaryContainer = Color(0xFFA6F2E4),
    tertiary = Color(0xFFFFB955),
    onTertiary = Color(0xFF462A00),
    tertiaryContainer = Color(0xFF653E00),
    onTertiaryContainer = Color(0xFFFFDDB4),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    background = Color(0xFF131318),
    onBackground = Color(0xFFE4E1E9),
    surface = Color(0xFF131318),
    onSurface = Color(0xFFE4E1E9),
    surfaceVariant = Color(0xFF46464F),
    onSurfaceVariant = Color(0xFFC7C5D0),
    outline = Color(0xFF918F9A),
    outlineVariant = Color(0xFF46464F),
    surfaceContainerLowest = Color(0xFF0E0E13),
    surfaceContainerLow = Color(0xFF1B1B21),
    surfaceContainer = Color(0xFF1F1F25),
    surfaceContainerHigh = Color(0xFF2A292F),
    surfaceContainerHighest = Color(0xFF35343A),
    inverseSurface = Color(0xFFE4E1E9),
    inverseOnSurface = Color(0xFF303036),
    inversePrimary = Color(0xFF4C4CC4),
)

/** Esquinas: chips 12 dp, tarjetas 20 dp, botones grandes de Inicio 28 dp. */
val FormasVozClara = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(20.dp),
    large = RoundedCornerShape(28.dp),
    extraLarge = RoundedCornerShape(32.dp),
)

/** Color del cabezal del editor de onda: nunca dinámico (docs/03_DISENO_UI.md). */
fun colorCabezal(oscuro: Boolean): Color = if (oscuro) Color(0xFFFF5252) else Color(0xFFE53935)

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

/** Preferencias de Apariencia que leen los componentes (densidad compacta y animaciones reducidas). */
val LocalApariencia = staticCompositionLocalOf { AjustesApariencia() }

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

/** Tono de [semilla] con la luminosidad HSL [l] (0–1). */
private fun tono(semilla: Int, l: Float): Color {
    val hsl = FloatArray(3)
    ColorUtils.colorToHSL(semilla, hsl)
    hsl[2] = l
    return Color(ColorUtils.HSLToColor(hsl))
}

/** Sustituye los colores primarios por tonos del acento elegido (contraste AA con su texto). */
internal fun conAcento(e: ColorScheme, semilla: Int, oscuro: Boolean): ColorScheme = if (oscuro) e.copy(
    primary = tono(semilla, 0.80f), onPrimary = tono(semilla, 0.16f),
    primaryContainer = tono(semilla, 0.30f), onPrimaryContainer = tono(semilla, 0.92f),
    inversePrimary = tono(semilla, 0.38f), surfaceTint = tono(semilla, 0.80f),
) else e.copy(
    primary = tono(semilla, 0.36f), onPrimary = Color.White,
    primaryContainer = tono(semilla, 0.90f), onPrimaryContainer = tono(semilla, 0.12f),
    inversePrimary = tono(semilla, 0.80f), surfaceTint = tono(semilla, 0.36f),
)

/** Alto contraste: textos secundarios y bordes con el color del texto principal. */
internal fun conAltoContraste(e: ColorScheme): ColorScheme = e.copy(
    onSurfaceVariant = e.onSurface,
    outline = e.onSurface,
    outlineVariant = e.onSurfaceVariant,
    onBackground = e.onSurface,
)
