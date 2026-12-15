package com.vozclara.app.reproductor

import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.vozclara.app.R
import com.vozclara.app.datos.archivos.ArchivosAudio
import com.vozclara.app.datos.bd.Audio
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/** Qué versión del audio suena: la original o la tratada (la tratada llega en las fases 10–11). */
enum class VersionAudio { ORIGINAL, TRATADO }

/** Estado del mini‑reproductor. Es null en [ControlReproductor.estado] cuando no hay nada cargado (reproductor cerrado). */
data class EstadoReproductor(
    val audioId: Long,
    val nombre: String,
    val version: VersionAudio,
    val posicionMs: Long,
    val duracionMs: Long,
    val reproduciendo: Boolean,
    val velocidad: Float,
    /** URI del archivo que suena (la versión tratada cambia de archivo en cada render). */
    val ruta: String = "",
)

/** Cálculos del reproductor sin dependencias de Android (probados en tests unitarios). */
object LogicaReproductor {
    val VELOCIDADES = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)

    /** Nueva posición tras saltar [deltaMs] (±10 s), sin salirse del audio. */
    fun saltar(posicionMs: Long, deltaMs: Long, duracionMs: Long): Long {
        val tope = if (duracionMs > 0) duracionMs else Long.MAX_VALUE
        return (posicionMs + deltaMs).coerceIn(0L, tope)
    }

    /** Posición correspondiente a una fracción (0–1) de la barra de progreso. */
    fun posicionDeFraccion(fraccion: Float, duracionMs: Long): Long =
        (fraccion.coerceIn(0f, 1f) * duracionMs.coerceAtLeast(0)).toLong()

    fun fraccion(posicionMs: Long, duracionMs: Long): Float =
        if (duracionMs <= 0) 0f else (posicionMs.toFloat() / duracionMs).coerceIn(0f, 1f)

    /** La duración que da el reproductor si ya la conoce; si no, la guardada en la base de datos. */
    fun duracion(delReproductor: Long, guardada: Long): Long =
        if (delReproductor > 0 && delReproductor != C.TIME_UNSET) delReproductor else guardada.coerceAtLeast(0)
}

/**
 * Controla el reproductor global desde la UI (un MediaController conectado a [ServicioReproduccion]).
 * Se conecta la primera vez que se reproduce algo. Todas las llamadas se hacen en el hilo principal.
 * El controlador vive lo que el proceso (ver docs/DECISIONES.md): el servicio sin audio cargado no está
 * en primer plano ni tiene notificación, y Android lo cierra junto con el proceso.
 */
@Singleton
class ControlReproductor @Inject constructor(
    @ApplicationContext private val contexto: Context,
    private val archivos: ArchivosAudio,
) {
    private val ambito = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _estado = MutableStateFlow<EstadoReproductor?>(null)
    val estado: StateFlow<EstadoReproductor?> = _estado.asStateFlow()
    private val _errores = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    /** Emite cuando un audio no se puede reproducir (archivo borrado, códec no compatible…). */
    val errores: SharedFlow<Unit> = _errores.asSharedFlow()

    private var futuro: ListenableFuture<MediaController>? = null
    private var controlador: MediaController? = null
    private var sondeo: Job? = null

    private val oyente = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) = actualizar()
        override fun onPlayerError(error: PlaybackException) { _errores.tryEmit(Unit) }
    }

    private fun conectar(accion: (MediaController) -> Unit) {
        controlador?.let { c ->
            if (c.isConnected) { accion(c); return }
            // El servicio se cerró (p. ej. al quitar la app de recientes): se crea una conexión nueva.
            c.removeListener(oyente)
            c.release()
            controlador = null
            futuro = null
        }
        val f = futuro?.takeUnless { it.isCancelled } ?: MediaController.Builder(
            contexto,
            SessionToken(contexto, ComponentName(contexto, ServicioReproduccion::class.java)),
        ).setListener(object : MediaController.Listener {
            // Si el servicio se cierra, el mini‑reproductor desaparece.
            override fun onDisconnected(controller: MediaController) {
                _estado.value = null
                sondeo?.cancel(); sondeo = null
            }
        }).buildAsync().also { futuro = it }
        f.addListener({
            val c = runCatching { f.get() }.getOrNull()
            if (c == null) { futuro = null; return@addListener }
            if (controlador !== c) {
                controlador = c
                c.addListener(oyente)
            }
            accion(c)
            actualizar()
        }, ContextCompat.getMainExecutor(contexto))
    }

    /**
     * Reproduce [audio] desde el principio (o desde [desdeMs]), o continúa si ya es el cargado. La posición inicial va
     * con el elemento: un `seekTo` justo después de cargarlo se perdía, porque el servicio resuelve el elemento
     * de forma asíncrona y lo coloca en 0 (Texto › tocar una frase con el audio sin cargar, fase 09).
     */
    fun reproducir(audio: Audio, version: VersionAudio = VersionAudio.ORIGINAL, desdeMs: Long? = null, archivo: java.io.File? = null) = conectar { c ->
        val actual = _estado.value
        val uri = (archivo ?: archivos.absoluta(audio.rutaOriginal)).toUri()
        if (actual != null && actual.audioId == audio.id && actual.version == version && actual.ruta == uri.toString()) {
            if (c.playbackState == Player.STATE_IDLE) c.prepare()
            desdeMs?.let { c.seekTo(it.coerceAtLeast(0)) }
            c.play(); return@conectar
        }
        val extras = Bundle().apply {
            putLong(EXTRA_DURACION, audio.duracionMs)
            putString(EXTRA_VERSION, version.name)
            putString(EXTRA_RUTA, uri.toString())
        }
        val item = MediaItem.Builder()
            .setMediaId(audio.id.toString())
            .setUri(uri)
            .setRequestMetadata(MediaItem.RequestMetadata.Builder().setMediaUri(uri).build())
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(audio.nombre)
                    .setArtist(contexto.getString(R.string.app_name))
                    .setExtras(extras)
                    .build(),
            )
            .build()
        c.setMediaItem(item, (desdeMs ?: 0L).coerceAtLeast(0))
        c.prepare()
        c.play()
    }

    private var rapido = 0

    /**
     * Mientras el editor de onda está a la vista, la posición se refresca cada 40 ms (para parar al final de la
     * selección y repetir el bucle con precisión); si no, 4 veces por segundo.
     */
    fun sondeoRapido(activo: Boolean) { rapido = (rapido + if (activo) 1 else -1).coerceAtLeast(0) }

    /** Pausa o continúa el audio cargado. */
    fun alternar() = conectar { c ->
        if (c.isPlaying) c.pause() else {
            if (c.playbackState == Player.STATE_IDLE) c.prepare()
            c.play()
        }
    }

    /** Pausa si hay algo sonando (p. ej. al empezar a grabar); no abre conexión si no la hay. */
    fun pausar() {
        controlador?.takeIf { it.isConnected }?.pause()
    }

    /** Para y cierra el mini‑reproductor (y la notificación). */
    fun parar() = conectar { c ->
        c.stop()
        c.clearMediaItems()
    }

    fun irA(posicionMs: Long) = conectar { c -> c.seekTo(posicionMs.coerceAtLeast(0)) }

    fun saltar(deltaMs: Long) = conectar { c ->
        val dur = LogicaReproductor.duracion(c.duration, _estado.value?.duracionMs ?: 0)
        c.seekTo(LogicaReproductor.saltar(c.currentPosition, deltaMs, dur))
    }

    fun cambiarVelocidad(v: Float) = conectar { c -> c.setPlaybackSpeed(v) }

    private fun actualizar() {
        val c = controlador ?: return
        val item = c.currentMediaItem
        val id = item?.mediaId?.toLongOrNull()
        if (item == null || id == null || c.playbackState == Player.STATE_IDLE && c.mediaItemCount == 0) {
            _estado.value = null
            sondeo?.cancel(); sondeo = null
            return
        }
        val extras = item.mediaMetadata.extras
        _estado.value = EstadoReproductor(
            audioId = id,
            nombre = item.mediaMetadata.title?.toString().orEmpty(),
            version = runCatching { VersionAudio.valueOf(extras?.getString(EXTRA_VERSION).orEmpty()) }.getOrDefault(VersionAudio.ORIGINAL),
            posicionMs = c.currentPosition.coerceAtLeast(0),
            duracionMs = LogicaReproductor.duracion(c.duration, extras?.getLong(EXTRA_DURACION) ?: 0),
            reproduciendo = c.isPlaying || (c.playWhenReady && c.playbackState == Player.STATE_BUFFERING),
            velocidad = c.playbackParameters.speed,
            ruta = extras?.getString(EXTRA_RUTA) ?: item.requestMetadata.mediaUri?.toString().orEmpty(),
        )
        // Mientras suena, la posición se refresca 4 veces por segundo para la barra de progreso.
        if (c.isPlaying && sondeo?.isActive != true) {
            sondeo = ambito.launch {
                while (isActive && controlador?.isPlaying == true) {
                    delay(if (rapido > 0) 40 else 250)
                    _estado.value = _estado.value?.copy(posicionMs = controlador?.currentPosition?.coerceAtLeast(0) ?: 0)
                }
            }
        }
    }

    private companion object {
        const val EXTRA_DURACION = "vozclara.duracion"
        const val EXTRA_VERSION = "vozclara.version"
        const val EXTRA_RUTA = "vozclara.ruta"
    }
}
