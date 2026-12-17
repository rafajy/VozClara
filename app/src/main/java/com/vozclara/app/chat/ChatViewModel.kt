package com.vozclara.app.chat

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.vozclara.app.R
import com.vozclara.app.comun.EstadoGlobal
import com.vozclara.app.comun.ModoUso
import com.vozclara.app.datos.bd.Audio
import com.vozclara.app.datos.bd.AudioDao
import com.vozclara.app.datos.bd.ChatDao
import com.vozclara.app.datos.bd.MensajeChat
import com.vozclara.app.datos.bd.Transcripcion
import com.vozclara.app.datos.bd.TranscripcionDao
import com.vozclara.app.motores.modelos.CatalogoModelos
import com.vozclara.app.motores.modelos.GestorModelos
import com.vozclara.app.motores.nube.AjustesNube
import com.vozclara.app.motores.nube.EstadoUso
import com.vozclara.app.motores.nube.GestorNube
import com.vozclara.app.motores.nube.Proveedor
import com.vozclara.app.reproductor.ControlReproductor
import com.vozclara.app.resumen.AjustesResumen
import com.vozclara.app.resumen.EleccionResumen
import com.vozclara.app.resumen.MotorResumenElegido
import com.vozclara.app.resumen.SelectorResumen
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

data class EstadoChat(
    val audio: Audio,
    val transcripcion: Transcripcion?,
    val mensajes: List<MensajeChat>,
    val enCurso: Boolean,
    /** La respuesta espera a que Gemma termine otro trabajo. */
    val enCola: Boolean = false,
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class ChatViewModel @Inject constructor(
    private val global: EstadoGlobal,
    audios: AudioDao,
    transcripciones: TranscripcionDao,
    chat: ChatDao,
    private val gestor: GestorChat,
    private val modelos: GestorModelos,
    private val nube: GestorNube,
    private val control: ControlReproductor,
    @ApplicationContext private val contexto: Context,
) : ViewModel() {
    val modo: StateFlow<ModoUso> = global.modoUso
    val ajustes: StateFlow<AjustesResumen> = global.ajustes.map { it?.resumen ?: AjustesResumen() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, AjustesResumen())
    private val ajustesNube: StateFlow<AjustesNube> = global.ajustes.map { it?.nube ?: AjustesNube() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, AjustesNube())
    private val usos: StateFlow<Map<String, EstadoUso>> = nube.usos().stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())
    private val configurados: StateFlow<Set<String>> = nube.claves.guardadas.map { nube.configurados(it) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, nube.configurados(nube.claves.guardadas.value))
    val avisos: SharedFlow<String> = gestor.avisos

    val estado: StateFlow<EstadoChat?> = global.ajustes.map { it?.audioActivoId }.distinctUntilChanged().flatMapLatest { id ->
        if (id == null) flowOf(null)
        else combine(audios.observar(id), transcripciones.observarActiva(id), chat.observar(id), gestor.enCurso, gestor.enCola) { a, t, ms, enCurso, enCola ->
            a?.let { EstadoChat(it, t, ms, it.id in enCurso, it.id in enCola) }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Motor para la próxima pregunta (en Simple, Automático; Avanzado respeta el proveedor y modelo de Resumir). */
    fun eleccion(): EleccionResumen = calcular(modo.value, ajustes.value, ajustesNube.value, configurados.value, usos.value)

    /** Se recalcula al cambiar ajustes, claves o cupos (los cupos llegan de Room un instante después de abrir). */
    val eleccionActual: StateFlow<EleccionResumen> = combine(modo, ajustes, ajustesNube, configurados, usos) { m, a, n, c, u -> calcular(m, a, n, c, u) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), eleccion())

    private fun calcular(modo: ModoUso, a: AjustesResumen, n: AjustesNube, conf: Set<String>, usos: Map<String, EstadoUso>): EleccionResumen {
        return SelectorResumen.elegir(
            modo, a.copy(motor = a.motorChat), nube.catalogo, n, conf, usos, hayRed(),
            (listOfNotNull(CatalogoModelos.llmPredeterminado(modelos.catalogo)) + modelos.catalogo.llm).firstOrNull { modelos.instalado(it.id) }?.id
                ?: CatalogoModelos.llmPredeterminado(modelos.catalogo)?.id,
            modelos::instalado,
        )
    }

    fun cambiarMotor(m: MotorResumenElegido) = global.cambiarResumen { it.copy(motorChat = m.name) }

    fun descripcionMotor(e: EleccionResumen): String = when (e) {
        is EleccionResumen.Local -> contexto.getString(R.string.chat_usara_local, modelos.modelo(e.modelo)?.nombre ?: e.modelo)
        is EleccionResumen.Nube -> contexto.getString(R.string.chat_usara_nube, e.cadena.firstOrNull()?.let { nube.proveedor(it)?.nombre } ?: "—")
        else -> ""
    }

    /** Proveedores de la cadena que entrenan con los datos (aviso permanente). */
    fun queEntrenan(e: EleccionResumen): List<String> = (e as? EleccionResumen.Nube)?.cadena.orEmpty()
        .mapNotNull { nube.catalogo.deResumen(it) }.filter { it.entrenaConDatos }.map { it.nombre }

    private val aceptadosAhora = mutableSetOf<String>()

    /** Primer proveedor de la cadena que entrena con los datos y cuyo aviso aún no se aceptó (null = se puede enviar). */
    fun avisoPendiente(e: EleccionResumen): Proveedor? {
        val cadena = (e as? EleccionResumen.Nube)?.cadena.orEmpty().mapNotNull { nube.catalogo.deResumen(it) }
        cadena.firstOrNull { it.entrenaConDatos && it.id !in ajustesNube.value.avisosAceptados && it.id !in aceptadosAhora }?.let { return it }
        // Ajustes › Privacidad › «Avisar antes de enviar a la nube»: una confirmación por pantalla con cualquier servicio.
        return if (global.ajustes.value?.privacidad?.avisarNube == true) cadena.firstOrNull()?.takeIf { it.id !in aceptadosAhora } else null
    }

    fun aceptarAviso(p: Proveedor) {
        aceptadosAhora += p.id
        if (p.entrenaConDatos) global.cambiarNube { it.copy(avisosAceptados = it.avisosAceptados + p.id) }
    }

    fun preguntar(pregunta: String, e: EleccionResumen) {
        val s = estado.value ?: return
        val t = s.transcripcion ?: return
        gestor.preguntar(s.audio.id, t.id, pregunta, e, ajustes.value.temperatura.takeIf { modo.value == ModoUso.AVANZADO })
    }

    fun cancelar() { estado.value?.let { gestor.cancelar(it.audio.id) } }
    fun vaciar() { estado.value?.let { gestor.vaciar(it.audio.id) } }
    fun borrar(m: MensajeChat) = gestor.borrar(m)

    /** Cita [mm:ss] tocada: salta a ese instante (y reproduce). */
    fun saltar(ms: Long) {
        val a = estado.value?.audio ?: return
        val e = control.estado.value
        if (e?.audioId == a.id) control.irA(ms) else control.reproducir(a, desdeMs = ms)
    }

    fun nombreMotor(m: MensajeChat): String = when {
        m.motor.isBlank() -> ""
        m.motor == com.vozclara.app.datos.bd.Resumen.MOTOR_LOCAL -> modelos.modelo(m.modelo)?.nombre ?: m.modelo
        else -> nube.proveedor(m.motor)?.nombre ?: m.motor
    }

    /** Red apta para la nube (respeta «Usar la nube solo con Wi‑Fi» de Ajustes › Rendimiento). */
    private fun hayRed(): Boolean = com.vozclara.app.comun.Red.nubeDisponible(contexto, global.ajustes.value?.rendimiento?.nubeSoloWifi == true)
}
