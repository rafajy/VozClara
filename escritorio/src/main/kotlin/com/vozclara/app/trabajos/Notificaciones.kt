package com.vozclara.app.trabajos

import android.content.Context
import androidx.work.ForegroundInfo
import com.vozclara.app.R
import java.util.UUID

/** Lo que mostraría la notificación de progreso de un trabajo (en el PC lo pinta la app en su lista de trabajos). */
data class AvisoPrimerPlano(val titulo: String, val texto: String, val progreso: Float, val accionAbrir: String?)

/**
 * Versión de escritorio de las notificaciones de Android (misma API). El progreso de los trabajos se ve en la propia
 * app; los avisos al terminar van al escritorio con `notify-send` (libnotify, el sistema de avisos de KDE/GNOME), si
 * está, y se respetan Ajustes › Información de procesamiento.
 */
object Notificaciones {
    const val CANAL_TRABAJOS = "trabajos"
    const val CANAL_AVISOS = "avisos_trabajos"

    @Volatile var proceso: com.vozclara.app.datos.ajustes.AjustesProceso = com.vozclara.app.datos.ajustes.AjustesProceso()

    /** Avisos también dentro de la app (la ventana los muestra en la barra inferior). */
    @Volatile var alAvisar: (titulo: String, texto: String, accion: String?) -> Unit = { _, _, _ -> }

    private val notifySend: String? by lazy {
        if (System.getenv("VOZCLARA_SIN_AVISOS") != null) null else System.getenv("PATH").orEmpty().split(':').map { java.io.File(it, "notify-send") }.firstOrNull { it.canExecute() }?.path
    }

    fun crearCanales(contexto: Context) {}

    fun primerPlano(
        contexto: Context, idTrabajo: UUID, idNotificacion: Int, titulo: String, texto: String, progreso: Float, icono: Int,
        accionAbrir: String? = null, procesoMedia: Boolean = true,
    ): ForegroundInfo = ForegroundInfo(idNotificacion, AvisoPrimerPlano(titulo, texto, progreso, accionAbrir))

    fun avisar(contexto: Context, id: Int, titulo: String, texto: String, icono: Int, accionAbrir: String? = null) {
        runCatching { alAvisar(titulo, texto, accionAbrir) }
        val exe = notifySend ?: return
        runCatching {
            // Sin shell: título y texto van como argumentos. Con sonido si así está en Ajustes (lo decide el escritorio).
            val args = mutableListOf(exe, "--app-name=VozClara", "--icon=vozclara")
            if (!proceso.sonidoAlTerminar) args += "--hint=boolean:suppress-sound:true"
            // «--»: un nombre de audio que empiece por «-» no se toma como opción de notify-send.
            args += listOf("--", titulo, texto)
            ProcessBuilder(args).redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        }
    }

    /** En el PC no existe el límite de 6 h de Android 15: nunca avisa. */
    fun avisarSiLimite(contexto: Context, trabajo: androidx.work.ListenableWorker, id: Int, nombre: String, icono: Int) {}
}

fun conRestante(contexto: Context, texto: String, restanteS: Long?): String {
    if (restanteS == null) return texto
    return contexto.getString(R.string.notif_restante, texto, textoDuracion(contexto, restanteS))
}

fun textoDuracion(contexto: Context, segundos: Long): String {
    val min = ((segundos + 59) / 60).coerceAtLeast(1)
    return when {
        min < 60 -> contexto.getString(R.string.tiempo_min, min)
        min % 60 == 0L -> contexto.getString(R.string.tiempo_h, min / 60)
        else -> contexto.getString(R.string.tiempo_h_min, min / 60, min % 60)
    }
}
