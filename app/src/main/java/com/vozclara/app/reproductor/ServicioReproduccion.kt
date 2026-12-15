package com.vozclara.app.reproductor

import android.app.PendingIntent
import android.content.Intent
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.vozclara.app.MainActivity
import com.vozclara.app.R

/**
 * Reproductor global (Media3): un ExoPlayer dentro de una MediaSession, con controles en la notificación
 * y en la pantalla de bloqueo. La UI lo controla con [ControlReproductor] (MediaController).
 * Al terminar el audio se vacía la lista: el mini‑reproductor se cierra y el servicio sale del primer plano.
 */
@OptIn(UnstableApi::class)
class ServicioReproduccion : MediaSessionService() {
    private var sesion: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        val reproductor = ExoPlayer.Builder(this)
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_SPEECH).build(),
                /* handleAudioFocus = */ true,
            )
            .setHandleAudioBecomingNoisy(true) // pausa al desconectar los auriculares
            .setSeekBackIncrementMs(SALTO_MS)
            .setSeekForwardIncrementMs(SALTO_MS)
            .build()
        reproductor.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(estado: Int) {
                if (estado == Player.STATE_ENDED) {
                    reproductor.stop()
                    reproductor.clearMediaItems()
                }
            }

            // Archivo borrado o ilegible: se cierra el reproductor (la UI avisa con ControlReproductor.errores).
            override fun onPlayerError(error: PlaybackException) {
                reproductor.stop()
                reproductor.clearMediaItems()
            }
        })
        setMediaNotificationProvider(DefaultMediaNotificationProvider.Builder(this).build().apply { setSmallIcon(R.drawable.ic_notif_reproducir) })
        val abrirApp = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        sesion = MediaSession.Builder(this, reproductor)
            .setSessionActivity(abrirApp)
            .setCallback(object : MediaSession.Callback {
                // La URI viaja en requestMetadata (la configuración local no se garantiza entre controlador y sesión).
                // Solo la propia app puede cargar audios: otras apps (sistema, Bluetooth) solo controlan la reproducción.
                override fun onAddMediaItems(
                    s: MediaSession,
                    c: MediaSession.ControllerInfo,
                    items: MutableList<MediaItem>,
                ): ListenableFuture<MutableList<MediaItem>> =
                    if (c.packageName != packageName) Futures.immediateFailedFuture(SecurityException())
                    else Futures.immediateFuture(
                        items.map { i -> i.requestMetadata.mediaUri?.let { i.buildUpon().setUri(it).build() } ?: i }.toMutableList(),
                    )
            })
            .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = sesion

    /** Al cerrar la app desde recientes: si no está sonando, el servicio se detiene. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        val r = sesion?.player
        if (r == null || !r.playWhenReady || r.mediaItemCount == 0) {
            r?.stop()
            stopSelf()
        }
    }

    override fun onDestroy() {
        sesion?.run {
            player.release()
            release()
        }
        sesion = null
        super.onDestroy()
    }

    companion object {
        const val SALTO_MS = 10_000L
    }
}
