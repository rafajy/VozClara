package android.content.res

import com.vozclara.escritorio.recursos.TablaR
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getPluralString
import org.jetbrains.compose.resources.getString

/**
 * Sustituto de escritorio de Resources: textos de R leídos de los recursos de Compose (en el JAR, lectura rápida). Con
 * argumentos se formatean con String.format en español, como en Android (Compose solo sustituye `%1$s`/`%1$d`: no
 * `%%`, `%d` sin posición ni `%1$.1f`).
 */
class Resources {
    fun getString(id: Int): String = runBlocking { getString(TablaR.string[id]) }
    fun getString(id: Int, vararg args: Any?): String = formatoAndroid(getString(id), args)
    fun getQuantityString(id: Int, cantidad: Int): String = runBlocking { getPluralString(TablaR.plurals[id], cantidad) }
    fun getQuantityString(id: Int, cantidad: Int, vararg args: Any?): String =
        formatoAndroid(runBlocking { getPluralString(TablaR.plurals[id], cantidad) }, args)

    companion object {
        val ESPANOL: java.util.Locale = java.util.Locale.forLanguageTag("es-ES")
        /** Como Resources.getString(id, args) de Android; si el texto no casa con los argumentos, el texto tal cual. */
        fun formatoAndroid(texto: String, args: Array<out Any?>): String =
            runCatching { String.format(ESPANOL, texto, *args) }.getOrDefault(texto)
    }
}
