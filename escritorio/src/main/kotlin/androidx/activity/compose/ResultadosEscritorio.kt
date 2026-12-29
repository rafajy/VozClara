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

/**
 * «Atrás» en el PC = tecla Escape (Main la pasa a [PilaAtras.atras]). Como en Android, atiende el BackHandler activo
 * registrado más recientemente (el más interior): cerrar una selección, una búsqueda, una pantalla secundaria…
 */
object PilaAtras {
    private class Entrada(val activo: () -> Boolean, val alAtras: () -> Unit)
    private val pila = mutableListOf<Entrada>()

    /** true si algún BackHandler lo atendió. */
    fun atras(): Boolean {
        val e = synchronized(pila) { pila.lastOrNull { it.activo() } } ?: return false
        e.alAtras(); return true
    }

    @androidx.compose.runtime.Composable
    internal fun Registrar(enabled: Boolean, onBack: () -> Unit) {
        val activo = androidx.compose.runtime.rememberUpdatedState(enabled)
        val accion = androidx.compose.runtime.rememberUpdatedState(onBack)
        androidx.compose.runtime.DisposableEffect(Unit) {
            val e = Entrada({ activo.value }, { accion.value() })
            synchronized(pila) { pila += e }
            onDispose { synchronized(pila) { pila -= e } }
        }
    }
}

@androidx.compose.runtime.Composable
fun BackHandler(enabled: Boolean = true, onBack: () -> Unit) = PilaAtras.Registrar(enabled, onBack)


/** La ventana como actividad (la fija la ventana de la app; null fuera de ella, como en Android sin actividad). */
val LocalActivity = androidx.compose.runtime.staticCompositionLocalOf<android.app.Activity?> { null }
