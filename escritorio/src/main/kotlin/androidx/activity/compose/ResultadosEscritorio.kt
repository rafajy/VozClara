package androidx.activity.compose

import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Lanzador de un diálogo del escritorio (sustituto de ActivityResultLauncher): uno a la vez. */
class ManagedActivityResultLauncher<I, O> internal constructor(
    private val contrato: ActivityResultContract<I, O>,
    private val alcance: CoroutineScope,
    private val alResultado: State<(O) -> Unit>,
) {
    @Volatile private var abierto = false

    fun launch(entrada: I) {
        if (abierto) return
        abierto = true
        alcance.launch {
            try {
                val r = withContext(Dispatchers.IO) { contrato.resolver(entrada) }
                alResultado.value(r)
            } finally { abierto = false }
        }
    }

    fun launch(entrada: I, opciones: Any?) = launch(entrada)
    fun unregister() {}
}

@Composable
fun <I, O> rememberLauncherForActivityResult(contract: ActivityResultContract<I, O>, onResult: (O) -> Unit): ManagedActivityResultLauncher<I, O> {
    val alcance = rememberCoroutineScope()
    val actual = rememberUpdatedState(onResult)
    return remember(contract::class) { ManagedActivityResultLauncher(contract, alcance, actual) }
}

/** Atrás del sistema: en el PC lo cubren Escape y la navegación de la ventana (aquí no hace nada). */
@Composable
fun BackHandler(enabled: Boolean = true, onBack: () -> Unit) {}

/** La ventana como actividad (la fija la ventana de la app; null fuera de ella, como en Android sin actividad). */
val LocalActivity = androidx.compose.runtime.staticCompositionLocalOf<android.app.Activity?> { null }
