package androidx.datastore.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import com.vozclara.escritorio.datos.Carpetas
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import okio.Path.Companion.toPath
import kotlin.properties.ReadOnlyProperty

private val almacenes = HashMap<String, DataStore<Preferences>>()

/** Ámbito de los DataStore abiertos (se cancela en [cerrarPreferencias]). */
private var ambitoPreferencias = CoroutineScope(SupervisorJob() + Dispatchers.IO)

/**
 * Al cerrar la app, tras esperar las escrituras: cierra los DataStore. Uno nuevo se abriría de cero (en las pruebas se
 * abren y cierran varias apps en el mismo proceso).
 */
suspend fun cerrarPreferencias() {
    // Leer cada almacén espera a que termine la escritura en curso (como mucho 2 s).
    synchronized(almacenes) { almacenes.values.toList() }.forEach { a ->
        kotlinx.coroutines.withTimeoutOrNull(2_000) { runCatching { a.data.first() } }
    }
    val viejo = synchronized(almacenes) {
        almacenes.clear()
        ambitoPreferencias.also { ambitoPreferencias = CoroutineScope(SupervisorJob() + Dispatchers.IO) }
    }
    viejo.coroutineContext[kotlinx.coroutines.Job]?.let { it.cancel(); it.join() }
}

/**
 * Un solo DataStore por nombre en todo el proceso, en ~/.config/VozClara/<name>.preferences_pb (DataStore no admite dos
 * sobre el mismo archivo).
 */
fun almacenPreferencias(name: String): DataStore<Preferences> = synchronized(almacenes) {
    almacenes.getOrPut(name) {
        PreferenceDataStoreFactory.createWithPath(scope = ambitoPreferencias) {
            java.io.File(Carpetas.ajustes.apply { mkdirs() }, "$name.preferences_pb").absolutePath.toPath()
        }
    }
}

/** Sustituto de escritorio del delegado `preferencesDataStore(name)` de Android. */
fun preferencesDataStore(name: String): ReadOnlyProperty<Context, DataStore<Preferences>> = ReadOnlyProperty { _, _ -> almacenPreferencias(name) }
