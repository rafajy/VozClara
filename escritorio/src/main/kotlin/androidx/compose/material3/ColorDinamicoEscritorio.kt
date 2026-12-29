package androidx.compose.material3

import android.content.Context
import com.vozclara.app.comun.tema.PaletaClara
import com.vozclara.app.comun.tema.PaletaOscura
import com.vozclara.app.comun.tema.conAcento
import java.io.File

/**
 * «Color dinámico» de escritorio: lo que en Android es Material You (colores del fondo de pantalla), en el PC sale del
 * color de acento del escritorio (KDE: `AccentColor` de ~/.config/kdeglobals). Sin acento, la paleta de VozClara.
 */
object AcentoEscritorio {
    @Volatile private var leido = false
    @Volatile private var acento: Int? = null

    fun color(): Int? {
        if (!leido) { acento = leer(); leido = true }
        return acento
    }

    private fun leer(): Int? = runCatching {
        val base = System.getenv("XDG_CONFIG_HOME")?.takeIf { it.isNotBlank() } ?: (System.getProperty("user.home") + "/.config")
        val f = File(base, "kdeglobals")
        if (!f.isFile) return null
        var enGeneral = false
        for (l in f.readLines()) {
            val t = l.trim()
            if (t.startsWith("[")) { enGeneral = t == "[General]"; continue }
            if (enGeneral && t.startsWith("AccentColor=")) {
                val p = t.substringAfter('=').split(',').map { it.trim().toInt() }
                if (p.size >= 3) return (0xFF shl 24) or (p[0] shl 16) or (p[1] shl 8) or p[2]
            }
        }
        null
    }.getOrNull()
}

fun dynamicLightColorScheme(contexto: Context): ColorScheme =
    AcentoEscritorio.color()?.let { conAcento(PaletaClara, it, false) } ?: PaletaClara

fun dynamicDarkColorScheme(contexto: Context): ColorScheme =
    AcentoEscritorio.color()?.let { conAcento(PaletaOscura, it, true) } ?: PaletaOscura
