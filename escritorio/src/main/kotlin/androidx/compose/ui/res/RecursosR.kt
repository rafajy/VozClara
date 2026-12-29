package androidx.compose.ui.res

import android.content.res.Resources.Companion.formatoAndroid
import androidx.compose.runtime.Composable
import com.vozclara.escritorio.recursos.TablaR
import org.jetbrains.compose.resources.pluralStringResource as pluralCmp
import org.jetbrains.compose.resources.stringArrayResource as arrayCmp
import org.jetbrains.compose.resources.stringResource as stringCmp

/*
 * Sustitutos de escritorio de las funciones de recursos de Compose para Android, que reciben los enteros de R
 * (R generado desde los mismos strings.xml; ver la tarea generarR). Así compilan las pantallas compartidas. Los
 * argumentos se aplican con String.format, como en Android (ver android.content.res.Resources).
 */
@Composable fun stringResource(id: Int): String = stringCmp(TablaR.string[id])
@Composable fun stringResource(id: Int, vararg formatArgs: Any): String = formatoAndroid(stringCmp(TablaR.string[id]), formatArgs)
@Composable fun pluralStringResource(id: Int, count: Int): String = pluralCmp(TablaR.plurals[id], count)
@Composable fun pluralStringResource(id: Int, count: Int, vararg formatArgs: Any): String = formatoAndroid(pluralCmp(TablaR.plurals[id], count), formatArgs)
@Composable fun stringArrayResource(id: Int): Array<String> = arrayCmp(TablaR.array[id]).toTypedArray()
