package com.vozclara.app.captura

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.vozclara.app.BuildConfig
import com.vozclara.app.captura.grabacion.ControlGrabacion
import com.vozclara.app.captura.grabacion.ServicioGrabacion
import com.vozclara.app.captura.importacion.ImportadorAudios
import com.vozclara.app.comun.EstadoGlobal
import com.vozclara.app.comun.PeticionesApp
import com.vozclara.app.datos.bd.AudioDao
import com.vozclara.app.datos.bd.OrigenAudio
import com.vozclara.app.motores.audio.Recorte
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import com.vozclara.app.reproductor.ControlReproductor
import javax.inject.Inject

@HiltViewModel
class CapturaViewModel @Inject constructor(
    @ApplicationContext private val contexto: Context,
    private val global: EstadoGlobal,
    private val control: ControlGrabacion,
    private val importador: ImportadorAudios,
    private val peticiones: PeticionesApp,
    private val audioDao: AudioDao,
    private val reproductor: ControlReproductor,
) : ViewModel() {
    val estado = control.estado
    val guardada = control.guardada
    val aviso = control.aviso
    val importacion = importador.estado
    val modo = global.modoUso
    val grabarAlAbrir = peticiones.grabar
    val ajustes: StateFlow<AjustesGrabacion> = global.ajustes.map { it?.grabacion ?: AjustesGrabacion() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, AjustesGrabacion())
    /** true si la build de depuración tiene activa la simulación del Laboratorio con un archivo elegido. */
    val simulacion: StateFlow<Boolean> = global.ajustes.map { BuildConfig.DEBUG && it?.simulacionActiva == true && it.simulacionUri != null }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    fun empezar() {
        if (control.activa) return
        val a = global.ajustes.value
        val sim = if (BuildConfig.DEBUG && a?.simulacionActiva == true) a.simulacionUri else null
        ServicioGrabacion.iniciar(contexto, ajustes.value.efectiva(modo.value).copy(archivoSimulado = sim))
    }

    fun pausar() = ServicioGrabacion.enviar(contexto, ServicioGrabacion.ACCION_PAUSAR)
    fun reanudar() = ServicioGrabacion.enviar(contexto, ServicioGrabacion.ACCION_REANUDAR)
    fun parar() = ServicioGrabacion.enviar(contexto, ServicioGrabacion.ACCION_PARAR)
    fun marcar(nota: String? = null) = ServicioGrabacion.enviar(contexto, ServicioGrabacion.ACCION_MARCAR, nota)

    fun grabarAlAbrirHecho() = peticiones.grabarHecho()
    fun avisoMostrado() = control.avisoMostrado()

    /** Cierra el diálogo «Grabación guardada» y aplica el nombre si se cambió. */
    fun cerrarGuardada(id: Long, nombre: String) {
        val limpio = nombre.trim()
        if (limpio.isNotEmpty()) viewModelScope.launch { audioDao.renombrar(id, limpio) }
        control.guardadaMostrada()
    }

    /** «Reproducir» en el diálogo de grabación guardada: guarda el nombre y la reproduce con el mini‑reproductor. */
    fun reproducirGuardada(id: Long, nombre: String) {
        val limpio = nombre.trim()
        control.guardadaMostrada()
        viewModelScope.launch {
            if (limpio.isNotEmpty()) audioDao.renombrar(id, limpio)
            audioDao.obtener(id)?.let { reproductor.reproducir(it) }
        }
    }

    fun cambiarGrabacion(cambio: (AjustesGrabacion) -> AjustesGrabacion) = global.cambiarGrabacion(cambio)

    fun importar(uris: List<Uri>, recorte: Recorte?) {
        if (uris.isNotEmpty()) importador.importar(uris, OrigenAudio.IMPORTADO, recorte?.takeUnless { it.vacio })
    }

    fun resultadoImportacionVisto() = importador.limpiarResultado()
}
