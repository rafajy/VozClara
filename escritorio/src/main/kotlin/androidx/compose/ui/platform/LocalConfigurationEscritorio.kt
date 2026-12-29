package androidx.compose.ui.platform

import androidx.compose.runtime.staticCompositionLocalOf
import java.util.Locale

/** Sustituto de escritorio de android.content.res.Configuration (lo que consulta el código compartido: el idioma). */
class ConfiguracionEscritorio {
    val locales: ListaIdiomas = ListaIdiomas(listOf(Locale.forLanguageTag("es-ES")))
    val screenWidthDp: Int get() = 1280
    val screenHeightDp: Int get() = 800
    val fontScale: Float get() = 1f
}

class ListaIdiomas(private val lista: List<Locale>) {
    operator fun get(i: Int): Locale = lista[i]
    fun size(): Int = lista.size
}

val LocalConfiguration = staticCompositionLocalOf { ConfiguracionEscritorio() }

/** Sustituto de escritorio de `ClipEntry(ClipData)` de Android: texto al portapapeles del sistema. */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
fun ClipEntry(datos: android.content.ClipData): ClipEntry {
    val texto = (0 until datos.itemCount).mapNotNull { datos.getItemAt(it).text?.toString() ?: datos.getItemAt(it).uri?.toString() }.joinToString("\n")
    return ClipEntry(java.awt.datatransfer.StringSelection(texto))
}
