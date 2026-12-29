package androidx.compose.ui.platform

import android.content.Context
import android.content.res.Resources
import androidx.compose.runtime.staticCompositionLocalOf
import com.vozclara.escritorio.di.Inyector

/** Sustitutos de escritorio de LocalContext y LocalResources (el Context del PC; ver android.content.Context). */
val LocalContext = staticCompositionLocalOf<Context> { Inyector.obtener(Context::class.java) }
val LocalResources = staticCompositionLocalOf<Resources> { Inyector.obtener(Context::class.java).resources }
