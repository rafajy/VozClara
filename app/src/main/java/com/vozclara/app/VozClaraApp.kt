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
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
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
        com.vozclara.app.comun.RegistroErrores.instalar(this)
        Notificaciones.crearCanales(this)
        val ambito = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val arranque = System.currentTimeMillis()
        // Fase 15 (arranque < 1,5 s): disco y acceso directo fuera del hilo principal.
        ambito.launch {
            runCatching { archivos.limpiarTemporalesInterrumpidos(arranque) }
            // Notas parciales de resumen sin usar en una semana: también al abrir, no solo al lanzar otro resumen.
            runCatching { com.vozclara.app.resumen.ParcialesGuardados.limpiarViejos(filesDir) }
            // Temporales de tratamiento (.f32, varios GB en audios largos) de un proceso anterior que se cerró a mitad:
            // los de este proceso se crean después de [arranque]. Se conservan los puntos de control (bloque 2).
            runCatching {
                com.vozclara.app.tratamiento.MotorTratamiento.limpiarCache(java.io.File(cacheDir, "tratamiento"), arranque) { id ->
                    archivos.carpeta(id).isDirectory
                }
            }
            publicarAtajoGrabar()
        }
        purgarPapelera()
        ambito.launch {
            runCatching { cola.repararInterrumpidos(getString(R.string.trabajo_interrumpido)) }
        }
        // Ajustes que leen piezas sin inyección (notificaciones de los workers).
        ambito.launch {
            ajustes.ajustes.collect {
                Notificaciones.proceso = it.proceso
                com.vozclara.app.trabajos.Condiciones.rendimiento = it.rendimiento
            }
        }
        // Copia automática: se (re)programa solo cuando cambia su configuración.
        ambito.launch {
            ajustes.ajustes.map { Triple(it.copia.frecuencia, it.copia.carpeta, it.copia.conservar) }.distinctUntilChanged().collect {
                runCatching { com.vozclara.app.datos.copia.CopiaWorker.programar(this@VozClaraApp, ajustes.ajustes.first().copia) }
            }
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
