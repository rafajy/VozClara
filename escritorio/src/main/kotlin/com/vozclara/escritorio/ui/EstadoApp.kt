package com.vozclara.escritorio.ui

import com.vozclara.app.comun.ModoUso
import com.vozclara.app.comun.TemaApp
import com.vozclara.app.datos.ajustes.AjustesApariencia
import com.vozclara.escritorio.datos.AjustesEscritorio
import com.vozclara.escritorio.datos.BaseDatosEscritorio
import com.vozclara.escritorio.datos.Carpetas
import com.vozclara.escritorio.datos.RepositorioAjustesEscritorio
import com.vozclara.app.datos.ajustes.AjustesGenerales
import com.vozclara.app.datos.bd.Audio
import com.vozclara.escritorio.captura.AjustesGrabacionEscritorio
import com.vozclara.escritorio.captura.GrabadorEscritorio
import com.vozclara.escritorio.captura.ImportadorEscritorio
import com.vozclara.escritorio.datos.ArchivosEscritorio
import com.vozclara.escritorio.reproductor.ReproductorEscritorio
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Collections

/** Estado de la app de escritorio (en Android lo reparte Hilt; aquí se construye a mano al arrancar). */
class EstadoApp {
    // La ruta del motor nativo debe estar puesta antes de que nada toque `Nativo` (se carga una sola vez).
    init { com.vozclara.escritorio.sistema.Arranque.prepararNativo() }

    /** Ámbito propio de DataStore: se cancela solo al cerrar, después de terminar las escrituras pendientes. */
    private val ambitoAjustes = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val escrituras: MutableSet<Job> = Collections.synchronizedSet(mutableSetOf())

    private val bdPerezosa = lazy { BaseDatosEscritorio.abrir(Carpetas.baseDatos) }
    val bd: BaseDatosEscritorio by bdPerezosa
    private val repoAjustes = RepositorioAjustesEscritorio(java.io.File(Carpetas.ajustes, "ajustes.preferences_pb"), ambitoAjustes)

    /** Se leen antes de abrir la ventana para que no parpadee el tema. */
    val ajustes: StateFlow<AjustesEscritorio> = repoAjustes.ajustes.let { flujo ->
        flujo.stateIn(ambitoAjustes, SharingStarted.Eagerly, runBlocking { flujo.first() })
    }

    private fun escribir(bloque: suspend () -> Unit) {
        val j = ambitoAjustes.launch { bloque() }
        escrituras += j
        j.invokeOnCompletion { escrituras -= j }
    }

    // Fase E2: archivos, importación, grabación y reproductor.
    /** Ámbito de la app para trabajos (importar…); se cancela al cerrar. */
    val ambito = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val archivos = ArchivosEscritorio()
    val reproductor = ReproductorEscritorio()
    val importador: ImportadorEscritorio by lazy {
        ImportadorEscritorio(bd.audioDao(), archivos, ambito) { id -> repoAjustes.cambiarAudioActivo(id) }
    }
    private val grabadorLazy = lazy { GrabadorEscritorio(bd.audioDao(), bd.marcadorDao(), archivos) }
    val grabador: GrabadorEscritorio by grabadorLazy
    /** Hay una grabación en curso o guardándose (cerrar ahora la perdería). */
    fun grabacionOcupada() = grabadorLazy.isInitialized() && grabador.ocupado()

    init {
        // Temporales de importaciones o grabaciones cortadas por un cierre anterior.
        val arranque = System.currentTimeMillis()
        ambito.launch(Dispatchers.IO) { runCatching { archivos.limpiarTemporalesInterrumpidos(arranque) } }
    }

    fun cambiarAudioActivo(id: Long?) = escribir { repoAjustes.cambiarAudioActivo(id) }
    fun cambiarGrabacion(cambio: (AjustesGrabacionEscritorio) -> AjustesGrabacionEscritorio) = escribir { repoAjustes.cambiarGrabacion(cambio) }
    fun cambiarGenerales(cambio: (AjustesGenerales) -> AjustesGenerales) = escribir { repoAjustes.cambiarGenerales(cambio) }

    /** Reproduce el original de [audio] en el mini-reproductor. */
    fun reproducir(audio: Audio, desdeMs: Long = 0) {
        reproductor.reproducir(audio.id, audio.nombre, archivos.absoluta(audio.rutaOriginal), audio.duracionMs, desdeMs = desdeMs)
    }

    fun cambiarModo(m: ModoUso) = escribir { repoAjustes.cambiarModo(m) }
    fun cambiarTema(t: TemaApp) = escribir { repoAjustes.cambiarTema(t) }
    fun cambiarApariencia(cambio: (AjustesApariencia) -> AjustesApariencia) = escribir { repoAjustes.cambiarApariencia(cambio) }

    /** Espera (como mucho 3 s) a que se guarden los ajustes, cierra la base de datos si se abrió y para DataStore. */
    fun cerrar() {
        reproductor.parar()
        // Sin límite: cerrar la base de datos mientras se guarda perdería la grabación (Main lo hace fuera de la interfaz
        // y con el aviso «Guardando la grabación…»).
        if (grabacionOcupada()) { grabador.detener(); grabador.esperar() }
        runBlocking(Dispatchers.IO) {
            withTimeoutOrNull(3_000) { escrituras.toList().joinAll() }
            ambitoAjustes.coroutineContext[Job]?.cancelAndJoin()
        }
        ambito.coroutineContext[Job]?.cancel()
        if (bdPerezosa.isInitialized()) runCatching { bd.close() }
    }
}
