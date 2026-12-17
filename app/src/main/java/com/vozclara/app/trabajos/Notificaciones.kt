package com.vozclara.app.trabajos

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.ForegroundInfo
import androidx.work.WorkManager
import com.vozclara.app.MainActivity
import com.vozclara.app.R
import java.util.UUID

/** Canales y notificaciones de los trabajos largos (transcribir, descargar modelos…). */
object Notificaciones {
    const val CANAL_TRABAJOS = "trabajos"
    const val CANAL_AVISOS = "avisos_trabajos"
    /** Avisos al terminar según Ajustes › Información de procesamiento (sonido/vibración se fijan por canal). */
    private const val CANAL_AVISOS_SIN_VIBRAR = "avisos_sin_vibrar"
    private const val CANAL_AVISOS_SOLO_VIBRAR = "avisos_solo_vibrar"
    private const val CANAL_AVISOS_SILENCIO = "avisos_silencio"
    /** Sonido y vibración: canal propio (el de avisos original se creó sin vibración y Android no deja cambiarlo). */
    internal const val CANAL_AVISOS_VIBRAR = "avisos_sonido_vibrar"

    /** Ajustes › Información de procesamiento (los actualiza [com.vozclara.app.VozClaraApp]). */
    @Volatile var proceso: com.vozclara.app.datos.ajustes.AjustesProceso = com.vozclara.app.datos.ajustes.AjustesProceso()

    fun crearCanales(contexto: Context) {
        val nm = contexto.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CANAL_TRABAJOS) == null) {
            nm.createNotificationChannel(NotificationChannel(CANAL_TRABAJOS, contexto.getString(R.string.notif_canal_trabajos), NotificationManager.IMPORTANCE_LOW))
        }
        if (nm.getNotificationChannel(CANAL_AVISOS) == null) {
            nm.createNotificationChannel(NotificationChannel(CANAL_AVISOS, contexto.getString(R.string.notif_canal_avisos), NotificationManager.IMPORTANCE_DEFAULT))
        }
        if (nm.getNotificationChannel(CANAL_AVISOS_VIBRAR) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CANAL_AVISOS_VIBRAR, contexto.getString(R.string.notif_canal_avisos_vibrar), NotificationManager.IMPORTANCE_DEFAULT)
                    .apply { enableVibration(true) },
            )
        }
        if (nm.getNotificationChannel(CANAL_AVISOS_SIN_VIBRAR) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CANAL_AVISOS_SIN_VIBRAR, contexto.getString(R.string.notif_canal_avisos_sin_vibrar), NotificationManager.IMPORTANCE_DEFAULT)
                    .apply { enableVibration(false) },
            )
        }
        if (nm.getNotificationChannel(CANAL_AVISOS_SOLO_VIBRAR) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CANAL_AVISOS_SOLO_VIBRAR, contexto.getString(R.string.notif_canal_avisos_solo_vibrar), NotificationManager.IMPORTANCE_DEFAULT)
                    .apply { setSound(null, null); enableVibration(true) },
            )
        }
        if (nm.getNotificationChannel(CANAL_AVISOS_SILENCIO) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CANAL_AVISOS_SILENCIO, contexto.getString(R.string.notif_canal_avisos_silencio), NotificationManager.IMPORTANCE_LOW)
                    .apply { setSound(null, null); enableVibration(false) },
            )
        }
    }

    /** Canal de avisos según «Sonido» y «Vibración» al terminar. */
    internal fun canalAvisos(sonido: Boolean, vibrar: Boolean): String = when {
        sonido && vibrar -> CANAL_AVISOS_VIBRAR
        sonido -> CANAL_AVISOS_SIN_VIBRAR
        vibrar -> CANAL_AVISOS_SOLO_VIBRAR
        else -> CANAL_AVISOS_SILENCIO
    }

    private fun abrirApp(contexto: Context, accion: String?): PendingIntent {
        val intent = Intent(contexto, MainActivity::class.java).setAction(accion ?: Intent.ACTION_MAIN)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        return PendingIntent.getActivity(contexto, accion.hashCode(), intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    /** Notificación de progreso en primer plano con botón «Cancelar». [progreso] < 0 = indeterminado. */
    fun primerPlano(
        contexto: Context, idTrabajo: UUID, idNotificacion: Int, titulo: String, texto: String, progreso: Float, icono: Int,
        accionAbrir: String? = null,
        /** true = procesado de audio (mediaProcessing en Android 15+); false = descarga (dataSync). */
        procesoMedia: Boolean = true,
    ): ForegroundInfo {
        crearCanales(contexto)
        val cancelar = WorkManager.getInstance(contexto).createCancelPendingIntent(idTrabajo)
        // Android exige la notificación del trabajo en primer plano; sin «Notificaciones de progreso» queda mínima.
        val detallada = proceso.notifProgreso
        val n: Notification = NotificationCompat.Builder(contexto, CANAL_TRABAJOS)
            .setSmallIcon(icono)
            .setContentTitle(titulo)
            .apply { if (detallada) setContentText(texto).setProgress(1000, (progreso.coerceIn(0f, 1f) * 1000).toInt(), progreso < 0f) }
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setPriority(if (detallada) NotificationCompat.PRIORITY_LOW else NotificationCompat.PRIORITY_MIN)
            .setContentIntent(abrirApp(contexto, accionAbrir))
            .addAction(0, contexto.getString(R.string.cancelar), cancelar)
            .build()
        val tipo = if (procesoMedia && Build.VERSION.SDK_INT >= 35) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING
        else ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        return ForegroundInfo(idNotificacion, n, tipo)
    }

    /** Aviso al terminar (o fallar) un trabajo. */
    fun avisar(contexto: Context, id: Int, titulo: String, texto: String, icono: Int, accionAbrir: String? = null) {
        crearCanales(contexto)
        val nm = contexto.getSystemService(NotificationManager::class.java)
        if (!nm.areNotificationsEnabled()) return
        val n = NotificationCompat.Builder(contexto, canalAvisos(proceso.sonidoAlTerminar, proceso.vibrarAlTerminar))
            .setSmallIcon(icono)
            .setContentTitle(titulo)
            .setContentText(texto)
            .setAutoCancel(true)
            .setContentIntent(abrirApp(contexto, accionAbrir))
            .build()
        runCatching { nm.notify(id, n) }
    }

    /**
     * Android 15+ limita los servicios en primer plano de procesado a 6 h cada 24 h. Si el trabajo se paró por eso,
     * avisa: lo hecho está guardado y seguirá (al abrir la app, Android le da más tiempo).
     */
    fun avisarSiLimite(contexto: Context, trabajo: androidx.work.ListenableWorker, id: Int, nombre: String) {
        // El límite existe desde Android 15 (y getStopReason desde Android 12).
        if (Build.VERSION.SDK_INT < 35 || trabajo.stopReason != androidx.work.WorkInfo.STOP_REASON_FOREGROUND_SERVICE_TIMEOUT) return
        avisar(contexto, id, contexto.getString(R.string.notif_limite_titulo), contexto.getString(R.string.notif_limite_texto, nombre),
            R.drawable.ic_notif_transcribir)
    }
}

/** «Transcribiendo… 40 % · quedan unos 25 min» para la notificación ([restanteS] null = sin estimación aún). */
fun conRestante(contexto: Context, texto: String, restanteS: Long?): String {
    if (restanteS == null) return texto
    return contexto.getString(R.string.notif_restante, texto, textoDuracion(contexto, restanteS))
}

/** «45 min», «2 h», «1 h 20 min» (redondeado al minuto por arriba). */
fun textoDuracion(contexto: Context, segundos: Long): String {
    val min = ((segundos + 59) / 60).coerceAtLeast(1)
    return when {
        min < 60 -> contexto.getString(R.string.tiempo_min, min)
        min % 60 == 0L -> contexto.getString(R.string.tiempo_h, min / 60)
        else -> contexto.getString(R.string.tiempo_h_min, min / 60, min % 60)
    }
}
