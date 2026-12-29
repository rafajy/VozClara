package com.vozclara.app.chat

import android.content.Context
import android.util.Log
import com.vozclara.app.R
import com.vozclara.app.datos.bd.ChatDao
import com.vozclara.app.datos.bd.HablanteDao
import com.vozclara.app.datos.bd.MensajeChat
import com.vozclara.app.datos.bd.Resumen
import com.vozclara.app.datos.bd.TranscripcionDao
import com.vozclara.app.motores.llm.MotorLlmLocal
import com.vozclara.app.motores.llm.MotorLlmNube
import com.vozclara.app.motores.modelos.GestorModelos
import com.vozclara.app.motores.nube.CambioProveedor
import com.vozclara.app.motores.nube.ErrorNube
import com.vozclara.app.motores.nube.TipoErrorNube
import com.vozclara.app.resumen.EleccionResumen
import com.vozclara.app.resumen.LineaTranscripcion
import com.vozclara.app.resumen.Prompts
import com.vozclara.app.texto.Documento
import com.vozclara.app.trabajos.MensajesNube
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Chat con el audio (E §9.1): guarda pregunta y respuesta en Room y genera la respuesta fuera de la pantalla (sigue si
 * se navega a otra), con Gemma en el móvil o con la cadena de proveedores de nube (el contexto se calcula para el que
 * responde). Si la nube falla por cupos o red y hay Gemma, se termina en el móvil.
 */
@Singleton
class GestorChat @Inject constructor(
    @ApplicationContext private val contexto: Context,
    private val dao: ChatDao,
    private val transcripciones: TranscripcionDao,
    private val hablantes: HablanteDao,
    private val local: MotorLlmLocal,
    private val nube: MotorLlmNube,
    private val modelos: GestorModelos,
) {
    private val ambito = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val trabajos = HashMap<Long, Job>()
    private val _enCurso = MutableStateFlow<Set<Long>>(emptySet())
    /** Audios con una respuesta en curso. */
    val enCurso: StateFlow<Set<Long>> = _enCurso.asStateFlow()
    private val _enCola = MutableStateFlow<Set<Long>>(emptySet())
    /** Audios cuya respuesta espera a que Gemma termine otro trabajo (un resumen): «En cola…» en vez de «Pensando…». */
    val enCola: StateFlow<Set<Long>> = _enCola.asStateFlow()
    private val _avisos = MutableSharedFlow<String>(extraBufferCapacity = 4)
    /** Avisos de cambio de proveedor (para la pantalla). */
    val avisos: SharedFlow<String> = _avisos.asSharedFlow()
    private val textos by lazy { PromptsChat.leer(contexto) }

    /** Se crea una vez por proceso: una respuesta «en curso» guardada es de un proceso anterior que se cerró. */
    private val limpieza = ambito.async { dao.marcarInterrumpidos(contexto.getString(R.string.chat_interrumpido)) }

    /** Pregunta sobre la transcripción activa de [audioId]. No hace nada si ya hay una respuesta en curso. */
    fun preguntar(audioId: Long, transcripcionId: Long, pregunta: String, e: EleccionResumen, temperatura: Float? = null) {
        if (pregunta.isBlank() || audioId in _enCurso.value) return
        if (e !is EleccionResumen.Local && e !is EleccionResumen.Nube) return
        _enCurso.update { it + audioId }
        val job = ambito.launch {
            limpieza.await()
            val anteriores = turnos(dao.de(audioId))
            dao.insertar(MensajeChat(audioId = audioId, rol = MensajeChat.USUARIO, texto = pregunta.trim()))
            val id = dao.insertar(MensajeChat(audioId = audioId, rol = MensajeChat.IA, texto = "", estado = MensajeChat.EN_CURSO))
            try {
                val t = transcripciones.obtener(transcripcionId) ?: throw ErrorChat(contexto.getString(R.string.chat_error_sin_texto))
                val lineas = Prompts.lineas(Documento(transcripciones.segmentos(t.id), hablantes.deTranscripcion(t.id)))
                if (lineas.isEmpty()) throw ErrorChat(contexto.getString(R.string.chat_error_sin_texto))
                val (texto, motor, modelo) = responder(id, audioId, e, lineas, anteriores, pregunta, temperatura)
                if (texto.isBlank()) throw ErrorChat(contexto.getString(R.string.chat_error_vacio))
                dao.terminar(id, texto.trim(), motor, modelo)
            } catch (c: CancellationException) {
                withContext(NonCancellable) { dao.fallar(id, contexto.getString(R.string.chat_cancelado)) }
                throw c
            } catch (x: Throwable) {
                Log.w(TAG, "Respuesta del chat fallida", x)
                dao.fallar(id, mensaje(x))
            } finally {
                withContext(NonCancellable) {
                    synchronized(trabajos) { trabajos.remove(audioId) }
                    _enCola.update { it - audioId }
                    _enCurso.update { it - audioId }
                }
            }
        }
        synchronized(trabajos) { trabajos[audioId] = job }
    }

    fun cancelar(audioId: Long) { synchronized(trabajos) { trabajos[audioId] }?.cancel() }

    /** Para todas las respuestas en curso y espera a que terminen (al cerrar la app en el PC). */
    suspend fun cancelarTodas() { synchronized(trabajos) { trabajos.values.toList() }.forEach { it.cancelAndJoin() } }

    /** Borra la conversación después de que pare la respuesta en curso (si no, podría quedar una a medias). */
    fun vaciar(audioId: Long) {
        val job = synchronized(trabajos) { trabajos[audioId] }
        ambito.launch { job?.cancelAndJoin(); dao.vaciar(audioId) }
    }

    fun borrar(m: MensajeChat) { ambito.launch { dao.borrar(m.id) } }

    private suspend fun responder(
        id: Long, audioId: Long, e: EleccionResumen, lineas: List<LineaTranscripcion>, anteriores: List<TurnoChat>, pregunta: String,
        temperatura: Float?,
    ): Triple<String, String, String> {
        val oyente = Escritor(id)
        return when (e) {
            is EleccionResumen.Local -> Triple(conLocal(e.modelo, lineas, anteriores, pregunta, temperatura, oyente, audioId), Resumen.MOTOR_LOCAL, e.modelo)
            is EleccionResumen.Nube -> try {
                val (texto, pv) = nube.conCadena(e.cadena, e.modelos, ::avisarCambio) { pv ->
                    pv.generar(peticion(lineas, anteriores, pregunta, pv.maxEntrada, temperatura)).texto
                }
                Triple(texto, pv.proveedor.id, pv.modelo)
            } catch (x: ErrorNube) {
                val pasajero = x.tipo in listOf(TipoErrorNube.CUPO, TipoErrorNube.CREDITO, TipoErrorNube.LIMITE, TipoErrorNube.RED, TipoErrorNube.SERVIDOR)
                val respaldo = e.respaldoLocal?.takeIf { pasajero && modelos.instalado(it) } ?: throw x
                Triple(conLocal(respaldo, lineas, anteriores, pregunta, temperatura, oyente, audioId), Resumen.MOTOR_LOCAL, respaldo)
            }
            else -> throw IllegalStateException()
        }
    }

    private suspend fun conLocal(
        modelo: String, lineas: List<LineaTranscripcion>, anteriores: List<TurnoChat>, pregunta: String, temperatura: Float?, oyente: Escritor,
        audioId: Long,
    ): String {
        if (local.ocupado) _enCola.update { it + audioId }
        suspend fun una() = local.generar(
            modelo, peticion(lineas, anteriores, pregunta, local.maxTokensChat(modelo), temperatura), alTexto = oyente::escribir,
            alEmpezar = { _enCola.update { it - audioId } },
        ).texto
        // Bloque 7: si Gemma cargó con menos contexto del previsto (memoria), la pregunta se rehace con el contexto real.
        return try { una() } catch (e: IllegalStateException) { if (e.message == MotorLlmLocal.NO_CABE) una() else throw e }
    }

    private fun peticion(lineas: List<LineaTranscripcion>, anteriores: List<TurnoChat>, pregunta: String, maxEntrada: Int, temperatura: Float?) =
        run {
            val limite = (maxEntrada - PromptsChat.tokensExtra(anteriores, pregunta) - RESERVA).coerceAtLeast(PromptsChat.TOKENS_TROZO)
            val ctx = PromptsChat.contexto(lineas, pregunta, limite)
            PromptsChat.peticion(textos, ctx, ctx.size == lineas.size, anteriores, pregunta, temperatura)
        }

    /** Texto parcial mientras Gemma genera (cada 500 ms como mucho). */
    private inner class Escritor(private val id: Long) {
        @Volatile private var ultima = 0L
        fun escribir(t: String) {
            val ahora = System.currentTimeMillis()
            if (ahora - ultima < 500) return
            ultima = ahora
            ambito.launch { dao.avance(id, com.vozclara.app.motores.llm.ApisLlm.quitarRazonamiento(t)) }
        }
    }

    private fun avisarCambio(c: CambioProveedor) { _avisos.tryEmit(MensajesNube.cambio(contexto, c, true)) }

    private fun mensaje(x: Throwable): String = when (x) {
        is ErrorChat -> x.message.orEmpty()
        is ErrorNube -> MensajesNube.mensaje(contexto, x)
        is IllegalStateException -> when (x.message) {
            MotorLlmLocal.FALTA_MODELO -> contexto.getString(R.string.resumen_error_falta_modelo)
            MotorLlmLocal.NO_CARGA -> contexto.getString(R.string.resumen_error_no_carga)
            else -> contexto.getString(R.string.chat_error_generico)
        }
        is OutOfMemoryError -> contexto.getString(R.string.resumen_error_memoria)
        else -> contexto.getString(R.string.chat_error_generico)
    }

    /** Historial que se envía: solo pares pregunta + respuesta terminada (una pregunta sin respuesta no cuenta). */
    private fun turnos(ms: List<MensajeChat>): List<TurnoChat> = buildList {
        for ((i, m) in ms.withIndex()) {
            if (!m.esUsuario) continue
            val r = ms.getOrNull(i + 1)?.takeIf { !it.esUsuario && it.estado == MensajeChat.HECHO } ?: continue
            add(TurnoChat(true, m.texto)); add(TurnoChat(false, r.texto))
        }
    }

    private class ErrorChat(m: String) : Exception(m)

    private companion object {
        const val TAG = "VozClaraChat"
        /** Margen para instrucciones y salida además de lo que cuenta [PromptsChat.tokensExtra]. */
        const val RESERVA = 300
    }
}
