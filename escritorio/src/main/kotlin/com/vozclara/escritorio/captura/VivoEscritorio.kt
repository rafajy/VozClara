package com.vozclara.escritorio.captura

import com.vozclara.escritorio.recursos.Res
import com.vozclara.escritorio.recursos.esc_vivo_error_guardar
import android.content.Context
import com.vozclara.app.R
import com.vozclara.app.captura.AjustesGrabacion
import com.vozclara.app.captura.grabacion.ControlGrabacion
import com.vozclara.app.captura.grabacion.SesionVivo
import com.vozclara.app.comun.EstadoGlobal
import com.vozclara.app.datos.bd.Transcripcion
import com.vozclara.app.datos.bd.TranscripcionDao
import com.vozclara.app.motores.asr.ContextoNube
import com.vozclara.app.motores.asr.Cpu
import com.vozclara.app.motores.asr.MotorWhisperLocal
import com.vozclara.app.motores.asr.SegmentoAsr
import com.vozclara.app.motores.asr.vivo.ConfigVivo
import com.vozclara.app.motores.asr.vivo.EleccionVivo
import com.vozclara.app.motores.asr.vivo.FabricaVivo
import com.vozclara.app.motores.asr.vivo.MotorVivoLocal
import com.vozclara.app.motores.asr.vivo.MotorVivoSherpa
import com.vozclara.app.motores.asr.vivo.SelectorVivo
import com.vozclara.app.motores.modelos.GestorModelos
import com.vozclara.app.motores.modelos.ModeloWhisper
import com.vozclara.app.motores.nube.GestorNube
import com.vozclara.app.motores.nube.Proveedor
import com.vozclara.app.motores.nube.vivo.MotorVivoNube
import com.vozclara.app.trabajos.TranscripcionWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

/**
 * «Transcribir mientras grabo» en el PC: lo mismo que hacen en Android CapturaViewModel (elegir el motor) y
 * ServicioGrabacion (crear la sesión y guardar el texto), con las piezas compartidas: SelectorVivo, SesionVivo, los
 * motores en vivo (whisper.cpp, sherpa-onnx/Vosk/Moonshine, nube) y TranscripcionDao.
 */
@Singleton
class VivoEscritorio @Inject constructor(
    private val contexto: Context,
    private val global: EstadoGlobal,
    private val modelos: GestorModelos,
    private val nube: GestorNube,
    private val transcripciones: TranscripcionDao,
) {
    private val ambito = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val json = Json { encodeDefaults = true }

    /** Estado del texto en vivo de la grabación en curso (solo se usa su parte `vivo`). */
    val control = ControlGrabacion()

    /** Motor que usaría ahora el vivo (para el texto del interruptor). */
    val eleccion: StateFlow<EleccionVivo?> = combine(global.ajustes, global.modoUso, modelos.estados, nube.claves.guardadas, nube.usos()) { a, m, _, guardadas, usos ->
        a ?: return@combine null
        SelectorVivo.elegir(m, a.grabacion, modelos.catalogo, modelos::instalado, contextoNube(a.nube, guardadas, usos))
    }.stateIn(ambito, SharingStarted.Eagerly, null)

    val proveedores: List<Proveedor> get() = nube.catalogo.transcripcion.filter { it.vivo && it.vivoModelos.isNotEmpty() }
    val modelosInstalados: StateFlow<List<ModeloWhisper>> = modelos.estados.map { modelos.instaladosVivo() }
        .stateIn(ambito, SharingStarted.Eagerly, emptyList())

    fun etiqueta(e: EleccionVivo): String = when (e) {
        is EleccionVivo.Local -> contexto.getString(R.string.vivo_motor_local, e.modelo.nombre)
        is EleccionVivo.Nube -> e.proveedor.nombre
        is EleccionVivo.NoDisponible -> ""
    }

    private fun contextoNube(n: com.vozclara.app.motores.nube.AjustesNube, guardadas: Set<String>, usos: Map<String, com.vozclara.app.motores.nube.EstadoUso>) =
        ContextoNube(catalogo = nube.catalogo, ajustes = n, configurados = nube.configurados(guardadas), usos = usos, hayRed = true)

    /** Configuración del vivo para empezar a grabar; null si está apagado. */
    suspend fun config(): ConfigVivo? {
        // Al abrir con --grabar los ajustes aún pueden no haberse leído: se esperan (como mucho 5 s).
        val a = kotlinx.coroutines.withTimeoutOrNull(5_000) { global.ajustes.filterNotNull().first() } ?: return null
        if (!a.grabacion.vivo) return null
        val modo = global.modoUso.value
        val ctx = contextoNube(a.nube, nube.claves.guardadas.value, nube.usos().first())
        val e = SelectorVivo.elegir(modo, a.grabacion, modelos.catalogo, modelos::instalado, ctx)
        return SelectorVivo.config(e, a.grabacion, modo, a.transcripcion.vocabulario, Cpu.nucleosGrandes(), etiqueta(e), modelos.catalogo, modelos::instalado)
    }

    /** Empieza el estado del vivo y crea la sesión (null si falta el modelo o la clave: se graba sin texto). */
    fun empezar(c: ConfigVivo, frecuencia: Int): SesionVivo? {
        control.reiniciar()
        control.publicar { it.copy(fase = com.vozclara.app.captura.grabacion.FaseGrabacion.GRABANDO, vivo = com.vozclara.app.captura.grabacion.EstadoVivo(c.etiqueta)) }
        val sesion = runCatching { crear(c, frecuencia) }.getOrNull()
        if (sesion == null) control.publicarVivo {
            val local = c.motor == MotorWhisperLocal.ID || c.motor == MotorVivoSherpa.ID
            it.copy(preparando = false, error = if (local) MotorWhisperLocal.MODELO_NO_CARGA else com.vozclara.app.captura.grabacion.ServicioGrabacion.ERROR_SIN_CLAVE)
        }
        return sesion
    }

    private fun crear(c: ConfigVivo, frecuencia: Int): SesionVivo? {
        val motor = when (c.motor) {
            MotorWhisperLocal.ID -> MotorVivoLocal(contexto.assets, modelos.archivo(c.modelo), c)
            MotorVivoSherpa.ID -> FabricaVivo.crear(modelos, c) ?: return null
            else -> {
                val p = nube.proveedor(c.motor) ?: return null
                val cred = nube.credenciales(p) ?: return null
                MotorVivoNube(p, cred, c)
            }
        }
        return SesionVivo(motor, frecuencia, control)
    }

    /** Al parar: espera el texto pendiente (como mucho 20 s) y lo devuelve. */
    fun terminar(sesion: SesionVivo): List<SegmentoAsr> {
        control.publicarVivo { it.copy(terminando = true) }
        return runCatching { sesion.terminar(ESPERA_MS) }.getOrDefault(emptyList())
    }

    /** Texto en vivo → transcripción VIVO activa del audio guardado (como ServicioGrabacion.guardarVivo). */
    suspend fun guardar(audioId: Long, v: ConfigVivo, segmentos: List<SegmentoAsr>, duracion: Long, audioEnviadoMs: Long) {
        if (nube.proveedor(v.motor) != null && audioEnviadoMs > 0) runCatching { nube.contador.registrar(v.motor, 1, audioEnviadoMs) }
        if (segmentos.isEmpty()) return
        val tid = transcripciones.insertar(
            Transcripcion(audioId = audioId, motor = v.motor, modelo = v.modelo, tipo = Transcripcion.TIPO_VIVO,
                opcionesJson = json.encodeToString(ConfigVivo.serializer(), v)),
        )
        transcripciones.insertarSegmentos(segmentos.filter { it.texto.isNotBlank() }.map { TranscripcionWorker.aEntidad(tid, it.copy(finMs = it.finMs.coerceAtMost(duracion))) })
        transcripciones.activar(tid, audioId, duracion)
    }

    fun limpiar() = control.reiniciar()

    /** No se pudo guardar el texto en vivo: aviso en la ventana (la grabación sí está guardada). */
    fun avisarError() = com.vozclara.escritorio.sistema.AccionesEscritorio.avisar(
        kotlinx.coroutines.runBlocking { org.jetbrains.compose.resources.getString(Res.string.esc_vivo_error_guardar) })

    companion object {
        private const val ESPERA_MS = 20_000L
    }
}
