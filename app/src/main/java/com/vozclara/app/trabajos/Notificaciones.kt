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

    fun crearCanales(contexto: Context) {
        val nm = contexto.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CANAL_TRABAJOS) == null) {
            nm.createNotificationChannel(NotificationChannel(CANAL_TRABAJOS, contexto.getString(R.string.notif_canal_trabajos), NotificationManager.IMPORTANCE_LOW))
        }
        if (nm.getNotificationChannel(CANAL_AVISOS) == null) {
            nm.createNotificationChannel(NotificationChannel(CANAL_AVISOS, contexto.getString(R.string.notif_canal_avisos), NotificationManager.IMPORTANCE_DEFAULT))
        }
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
        val n: Notification = NotificationCompat.Builder(contexto, CANAL_TRABAJOS)
            .setSmallIcon(icono)
            .setContentTitle(titulo)
            .setContentText(texto)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(abrirApp(contexto, accionAbrir))
            .setProgress(1000, (progreso.coerceIn(0f, 1f) * 1000).toInt(), progreso < 0f)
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
        val n = NotificationCompat.Builder(contexto, CANAL_AVISOS)
            .setSmallIcon(icono)
            .setContentTitle(titulo)
            .setContentText(texto)
            .setAutoCancel(true)
            .setContentIntent(abrirApp(contexto, accionAbrir))
            .build()
        runCatching { nm.notify(id, n) }
    }
}
