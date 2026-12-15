package com.vozclara.app

import android.app.Application
import android.content.Intent
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import com.vozclara.app.trabajos.ColaTrabajos
import com.vozclara.app.trabajos.Notificaciones
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.vozclara.app.datos.RepositorioAudios
import com.vozclara.app.datos.ajustes.RepositorioAjustes
import com.vozclara.app.datos.archivos.ArchivosAudio
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject

@HiltAndroidApp
class VozClaraApp : Application(), Configuration.Provider {
    @Inject lateinit var fabricaWorkers: HiltWorkerFactory
    @Inject lateinit var cola: ColaTrabajos
    @Inject lateinit var archivos: ArchivosAudio
    @Inject lateinit var repositorio: RepositorioAudios
    @Inject lateinit var ajustes: RepositorioAjustes

    override fun onCreate() {
        super.onCreate()
        archivos.limpiarTemporalesInterrumpidos()
        publicarAtajoGrabar()
        purgarPapelera()
        Notificaciones.crearCanales(this)
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            runCatching { cola.repararInterrumpidos(getString(R.string.trabajo_interrumpido)) }
        }
    }

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().setWorkerFactory(fabricaWorkers).build()

    /** Borra los audios que llevan en la papelera más días de los configurados (por defecto 30). */
    private fun purgarPapelera() {
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            runCatching { repositorio.purgarPapelera(ajustes.ajustes.first().diasPapelera) }
        }
    }

    /** Acceso directo «Grabar» al mantener pulsado el icono de la app (dinámico: no depende del applicationId). */
    private fun publicarAtajoGrabar() {
        runCatching {
            val atajo = ShortcutInfoCompat.Builder(this, "grabar")
                .setShortLabel(getString(R.string.atajo_grabar))
                .setLongLabel(getString(R.string.atajo_grabar_largo))
                .setIcon(IconCompat.createWithResource(this, R.drawable.ic_atajo_grabar))
                .setIntent(Intent(this, MainActivity::class.java).setAction(MainActivity.ACCION_GRABAR))
                .build()
            ShortcutManagerCompat.pushDynamicShortcut(this, atajo)
        }
    }
}
