package com.vozclara.app.reproductor

import androidx.core.net.toUri
import com.vozclara.app.datos.archivos.ArchivosAudio
import com.vozclara.app.datos.bd.Audio
import com.vozclara.escritorio.reproductor.ReproductorEscritorio
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/** Qué versión del audio suena: la original o la tratada. */
enum class VersionAudio { ORIGINAL, TRATADO }

/** Estado del mini‑reproductor (mismo tipo que en Android). Null en [ControlReproductor.estado] si no hay nada cargado. */
data class EstadoReproductor(
    val audioId: Long,
    val nombre: String,
    val version: VersionAudio,
    val posicionMs: Long,
    val duracionMs: Long,
    val reproduciendo: Boolean,
    val velocidad: Float,
    /** URI del archivo que suena (como en Android: la versión tratada cambia de archivo en cada render). */
    val ruta: String = "",
)

/** Cálculos del reproductor (iguales que en Android). */
object LogicaReproductor {
    val VELOCIDADES = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)

    fun saltar(posicionMs: Long, deltaMs: Long, duracionMs: Long): Long {
        val tope = if (duracionMs > 0) duracionMs else Long.MAX_VALUE
        return (posicionMs + deltaMs).coerceIn(0L, tope)
    }

    fun posicionDeFraccion(fraccion: Float, duracionMs: Long): Long =
        (fraccion.coerceIn(0f, 1f) * duracionMs.coerceAtLeast(0)).toLong()

    fun fraccion(posicionMs: Long, duracionMs: Long): Float =
        if (duracionMs <= 0) 0f else (posicionMs.toFloat() / duracionMs).coerceIn(0f, 1f)

    fun duracion(delReproductor: Long, guardada: Long): Long = if (delReproductor > 0) delReproductor else guardada.coerceAtLeast(0)
}

/** En el PC no hay servicio de reproducción de Android: solo la constante que usa el mini‑reproductor compartido. */
object ServicioReproduccion {
    const val SALTO_MS = 10_000L
}

/**
 * Versión de escritorio de ControlReproductor, con la API de la de Android, sobre el reproductor del PC
 * ([ReproductorEscritorio], el del mini‑reproductor de la ventana).
 */
@Singleton
class ControlReproductor @Inject constructor(
    val reproductor: ReproductorEscritorio,
    private val archivos: ArchivosAudio,
) {
    private val ambito = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val estado: StateFlow<EstadoReproductor?> = reproductor.estado
        .map { convertir(it) }
        .stateIn(ambito, SharingStarted.Eagerly, convertir(reproductor.estado.value))

    private val _errores = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val errores: SharedFlow<Unit> = _errores

    init {
        reproductor.estado.map { it.error }.distinctUntilChanged().filter { it }.onEach { _errores.tryEmit(Unit) }.launchIn(ambito)
    }

    private fun convertir(e: com.vozclara.escritorio.reproductor.EstadoReproductor): EstadoReproductor? {
        val id = e.audioId ?: return null
        if (!e.visible) return null
        return EstadoReproductor(
            audioId = id, nombre = e.nombre, version = if (e.tratado) VersionAudio.TRATADO else VersionAudio.ORIGINAL,
            posicionMs = e.posicionMs, duracionMs = e.duracionMs, reproduciendo = e.reproduciendo, velocidad = e.velocidad,
            ruta = if (e.ruta.isEmpty()) "" else File(e.ruta).toUri().toString(),
        )
    }

    fun reproducir(audio: Audio, version: VersionAudio = VersionAudio.ORIGINAL, desdeMs: Long? = null, archivo: File? = null) {
        val f = archivo ?: archivos.absoluta(audio.rutaOriginal)
        val actual = reproductor.estado.value
        if (actual.visible && actual.audioId == audio.id && actual.tratado == (version == VersionAudio.TRATADO) && actual.ruta == f.path) {
            desdeMs?.let { reproductor.buscar(it.coerceAtLeast(0)) }
            if (!reproductor.estado.value.reproduciendo) reproductor.continuar()
            return
        }
        reproductor.reproducir(audio.id, audio.nombre, f, audio.duracionMs, version == VersionAudio.TRATADO, (desdeMs ?: 0L).coerceAtLeast(0))
    }

    /** En el PC la posición ya se publica a menudo (cada pocos ms): no hace falta un sondeo más rápido. */
    fun sondeoRapido(activo: Boolean) {}

    fun alternar() = reproductor.alternar()
    fun pausar() { if (reproductor.estado.value.reproduciendo) reproductor.pausar() }
    fun parar() = reproductor.parar()
    fun irA(posicionMs: Long) = reproductor.buscar(posicionMs.coerceAtLeast(0))
    fun saltar(deltaMs: Long) = reproductor.saltar(deltaMs)
    fun cambiarVelocidad(v: Float) = reproductor.cambiarVelocidad(v)
}
