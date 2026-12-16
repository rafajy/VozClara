package com.vozclara.app.comun

import com.vozclara.app.captura.AjustesGrabacion
import com.vozclara.app.datos.ajustes.Ajustes
import com.vozclara.app.datos.ajustes.RepositorioAjustes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Estado global compartido por todas las pantallas: el [modoUso] (StateFlow<ModoUso>) y los ajustes.
 * [ajustes] es null hasta que DataStore se ha leído por primera vez (evita parpadeos de bienvenida/tema).
 */
@Singleton
class EstadoGlobal @Inject constructor(private val repositorio: RepositorioAjustes) {
    private val ambito = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val ajustes: StateFlow<Ajustes?> = repositorio.ajustes
        .stateIn(ambito, SharingStarted.Eagerly, null)

    val modoUso: StateFlow<ModoUso> = ajustes
        .map { it?.modoUso ?: ModoUso.SIMPLE }
        .stateIn(ambito, SharingStarted.Eagerly, ModoUso.SIMPLE)

    fun cambiarModo(modo: ModoUso) { ambito.launch { repositorio.cambiarModo(modo) } }
    fun cambiarTema(tema: TemaApp) { ambito.launch { repositorio.cambiarTema(tema) } }
    fun cambiarColorDinamico(activo: Boolean) { ambito.launch { repositorio.cambiarColorDinamico(activo) } }
    fun marcarBienvenidaVista() { ambito.launch { repositorio.marcarBienvenidaVista() } }
    fun cambiarGrabacion(cambio: (AjustesGrabacion) -> AjustesGrabacion) { ambito.launch { repositorio.cambiarGrabacion(cambio) } }
    fun cambiarAudioActivo(id: Long?) { ambito.launch { repositorio.cambiarAudioActivo(id) } }
    fun cambiarDiasPapelera(dias: Int) { ambito.launch { repositorio.cambiarDiasPapelera(dias) } }
    fun cambiarOrdenGestion(orden: String) { ambito.launch { repositorio.cambiarOrdenGestion(orden) } }
    fun cambiarTranscripcion(cambio: (com.vozclara.app.motores.asr.AjustesTranscripcion) -> com.vozclara.app.motores.asr.AjustesTranscripcion) {
        ambito.launch { repositorio.cambiarTranscripcion(cambio) }
    }
    fun cambiarResumen(cambio: (com.vozclara.app.resumen.AjustesResumen) -> com.vozclara.app.resumen.AjustesResumen) {
        ambito.launch { repositorio.cambiarResumen(cambio) }
    }
    fun cambiarNube(cambio: (com.vozclara.app.motores.nube.AjustesNube) -> com.vozclara.app.motores.nube.AjustesNube) {
        ambito.launch { repositorio.cambiarNube(cambio) }
    }
    fun cambiarSimulacion(activa: Boolean, uri: String?) { ambito.launch { repositorio.cambiarSimulacion(activa, uri) } }
    fun cambiarAislarVoz(activa: Boolean) { ambito.launch { repositorio.cambiarAislarVoz(activa) } }
}
