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
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.vozclara.app.R
import com.vozclara.app.motores.asr.ContextoNube
import com.vozclara.app.motores.asr.Cpu
import com.vozclara.app.motores.asr.vivo.EleccionVivo
import com.vozclara.app.motores.asr.vivo.SelectorVivo
import com.vozclara.app.motores.modelos.GestorModelos
import com.vozclara.app.motores.modelos.ModeloWhisper
import com.vozclara.app.motores.nube.GestorNube
import com.vozclara.app.motores.nube.Proveedor
import kotlinx.coroutines.flow.combine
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
    private val modelos: GestorModelos,
    private val nube: GestorNube,
    private val flujo: com.vozclara.app.trabajos.FlujoAutomatico,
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

    /** Motor que usaría ahora la transcripción en vivo (para el texto del interruptor); se recalcula al cambiar ajustes, modelos o claves. */
    val eleccionVivo: StateFlow<EleccionVivo?> = combine(global.ajustes, global.modoUso, modelos.estados, nube.claves.guardadas, nube.usos()) { a, m, _, guardadas, usos ->
        a ?: return@combine null
        SelectorVivo.elegir(m, a.grabacion, modelos.catalogo, modelos::instalado, contextoNube(a.nube, guardadas, usos))
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** Proveedores con streaming (Avanzado) y modelos descargados (para elegir el del vivo). */
    val proveedoresVivo: List<Proveedor> get() = nube.catalogo.transcripcion.filter { it.vivo && it.vivoModelos.isNotEmpty() }
    val modelosInstalados: StateFlow<List<ModeloWhisper>> = modelos.estados.map { modelos.instaladosVivo() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private fun contextoNube(n: com.vozclara.app.motores.nube.AjustesNube, guardadas: Set<String>, usos: Map<String, com.vozclara.app.motores.nube.EstadoUso>) =
        ContextoNube(catalogo = nube.catalogo, ajustes = n, configurados = nube.configurados(guardadas), usos = usos, hayRed = hayRed())

    fun etiquetaVivo(e: EleccionVivo): String = when (e) {
        is EleccionVivo.Local -> contexto.getString(R.string.vivo_motor_local, e.modelo.nombre)
        is EleccionVivo.Nube -> e.proveedor.nombre
        is EleccionVivo.NoDisponible -> ""
    }

    fun empezar() {
        if (control.activa) return
        val a = global.ajustes.value
        val sim = if (BuildConfig.DEBUG && a?.simulacionActiva == true) a.simulacionUri else null
        val config = ajustes.value.efectiva(modo.value).copy(archivoSimulado = sim)
        if (!ajustes.value.vivo || a == null) { ServicioGrabacion.iniciar(contexto, config); return }
        viewModelScope.launch {
            val ctx = contextoNube(a.nube, nube.claves.guardadas.value, nube.contador.estados())
            val e = SelectorVivo.elegir(modo.value, a.grabacion, modelos.catalogo, modelos::instalado, ctx)
            val vivo = SelectorVivo.config(e, a.grabacion, modo.value, a.transcripcion.vocabulario, Cpu.nucleosGrandes(), etiquetaVivo(e), modelos.catalogo, modelos::instalado)
            ServicioGrabacion.iniciar(contexto, config.copy(vivo = vivo))
        }
    }

    /** Red apta para la nube (respeta «Usar la nube solo con Wi‑Fi» de Ajustes › Rendimiento). */
    private fun hayRed(): Boolean = com.vozclara.app.comun.Red.nubeDisponible(contexto, global.ajustes.value?.rendimiento?.nubeSoloWifi == true)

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

    /** «Hacerlo todo» en el diálogo de grabación guardada: guarda el nombre, la hace activa y lanza el flujo automático. */
    fun hacerloTodoGuardada(id: Long, nombre: String) {
        val limpio = nombre.trim()
        control.guardadaMostrada()
        global.cambiarAudioActivo(id)
        viewModelScope.launch {
            if (limpio.isNotEmpty()) audioDao.renombrar(id, limpio)
            try { flujo.hacerloTodo(id) } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { android.util.Log.w("VozClaraCaptura", "No se pudo lanzar «Hacerlo todo»", e); avisoFlujo.value = true }
        }
    }

    /** «Hacerlo todo» no se pudo lanzar (se muestra un aviso y se vuelve a false). */
    val avisoFlujo = kotlinx.coroutines.flow.MutableStateFlow(false)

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
