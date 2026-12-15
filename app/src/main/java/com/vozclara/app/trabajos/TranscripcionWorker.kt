package com.vozclara.app.trabajos

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkInfo
import androidx.work.WorkerParameters
import com.vozclara.app.MainActivity
import com.vozclara.app.R
import com.vozclara.app.datos.archivos.ArchivosAudio
import com.vozclara.app.datos.bd.AudioDao
import com.vozclara.app.datos.bd.Segmento
import com.vozclara.app.datos.bd.Trabajo
import com.vozclara.app.datos.bd.TrabajoDao
import com.vozclara.app.datos.bd.Transcripcion
import com.vozclara.app.datos.bd.TranscripcionDao
import com.vozclara.app.motores.asr.AudioPcm
import com.vozclara.app.motores.asr.ErrorTranscripcion
import com.vozclara.app.motores.asr.MotorWhisperLocal
import com.vozclara.app.motores.asr.PalabraAsr
import com.vozclara.app.motores.asr.SegmentoAsr
import com.vozclara.app.motores.audio.FormatoNoCompatible
import com.vozclara.app.motores.audio.PreparadorAsr
import com.vozclara.app.motores.nube.CambioProveedor
import com.vozclara.app.motores.nube.ErrorNube
import com.vozclara.app.motores.nube.MotorNube
import com.vozclara.app.motores.nube.TipoErrorNube
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File
import kotlin.coroutines.coroutineContext

/**
 * Transcribe un audio en primer plano: prepara el PCM de 16 kHz, carga el modelo y guarda cada segmento
 * en cuanto sale (vista previa). Al terminar deja la transcripción como activa; si se cancela o falla, la borra.
 */
@HiltWorker
class TranscripcionWorker @AssistedInject constructor(
    @Assisted contexto: Context,
    @Assisted parametros: WorkerParameters,
    private val audios: AudioDao,
    private val archivos: ArchivosAudio,
    private val transcripciones: TranscripcionDao,
    private val trabajos: TrabajoDao,
    private val motor: MotorWhisperLocal,
    private val nube: MotorNube,
    private val cola: ColaTrabajos,
) : CoroutineWorker(contexto, parametros) {

    private val idTrabajo = id.toString()
    private val idNotificacion = 3000 + (id.hashCode() and 0x3ff)
    /** Los avisos finales usan otro id: WorkManager borra la notificación de primer plano al terminar. */
    private val idAviso = idNotificacion + 10_000
    private var nombreAudio = ""
    private var ultimaActualizacion = 0L

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        // Primer plano desde el principio (sin el límite de 10 min de los trabajos normales) mientras espera su turno.
        nombreAudio = audios.obtener(inputData.getLong(CLAVE_AUDIO, -1))?.nombre.orEmpty()
        runCatching { setForeground(primerPlano(-1f, texto(R.string.etapa_en_cola))) }
        try {
            cola.turnoAsr.withLock { transcribir() }
        } catch (e: CancellationException) {
            // Cancelado mientras esperaba el turno.
            marcarParada(null)
            throw e
        }
    }

    private suspend fun transcribir(): Result = withContext(Dispatchers.IO) {
        if (trabajos.obtener(idTrabajo)?.estado == Trabajo.CANCELADO) return@withContext Result.success()
        val audioId = inputData.getLong(CLAVE_AUDIO, -1)
        val opciones = runCatching { ColaTrabajos.leerOpciones(inputData.getString(CLAVE_OPCIONES).orEmpty()) }.getOrNull()
        val audio = audios.obtener(audioId)
        if (audio == null || opciones == null) {
            trabajos.terminar(idTrabajo, Trabajo.ERROR, texto(R.string.trabajo_error_audio), null)
            return@withContext Result.failure()
        }
        nombreAudio = audio.nombre
        val inicio = System.currentTimeMillis()
        var transcripcionId: Long? = null
        try {
            etapa(ETAPA_PREPARANDO, 0f, null)
            runCatching { setForeground(primerPlano(0f, texto(R.string.etapa_preparando))) }
            val original = archivos.absoluta(audio.rutaOriginal)
            val wav = File(archivos.carpeta(audio.id), ArchivosAudio.NOMBRE_PCM16K)
            val duracion = PreparadorAsr.preparar(applicationContext, original, wav, { p ->
                actualizar(ETAPA_PREPARANDO, p * PESO_PREPARAR, null)
            }, { isStopped })
            coroutineContext.ensureActive()

            val desde = inputData.getLong(CLAVE_DESDE, -1).takeIf { it >= 0 }?.coerceAtMost(duracion) ?: 0L
            val hasta = inputData.getLong(CLAVE_HASTA, -1).takeIf { it > desde }?.coerceAtMost(duracion) ?: duracion
            val esFragmento = desde > 0 || hasta < duracion
            transcripcionId = transcripciones.insertar(
                Transcripcion(
                    audioId = audio.id,
                    motor = opciones.nube.firstOrNull() ?: motor.id,
                    modelo = opciones.nube.firstOrNull()?.let { opciones.modelosNube[it] } ?: opciones.modelo,
                    fragmentoInicioMs = desde.takeIf { esFragmento }, fragmentoFinMs = hasta.takeIf { esFragmento },
                    opcionesJson = ColaTrabajos.escribirOpciones(opciones),
                ),
            )
            trabajos.ponerResultado(idTrabajo, transcripcionId)
            val enNube = opciones.nube.isNotEmpty()
            if (enNube) {
                etapa(ETAPA_NUBE + opciones.nube.first(), PESO_PREPARAR, null)
                runCatching { setForeground(primerPlano(PESO_PREPARAR, texto(R.string.etapa_enviando))) }
            } else {
                etapa(ETAPA_CARGANDO, PESO_PREPARAR, null)
                runCatching { setForeground(primerPlano(PESO_PREPARAR, texto(R.string.etapa_cargando))) }
            }

            val inicioAsr = System.currentTimeMillis()
            val resultado = coroutineScope {
                // Los segmentos llegan desde el hilo nativo: se guardan en orden con un canal.
                val canal = Channel<SegmentoAsr>(Channel.UNLIMITED)
                val guardador = launch {
                    for (s in canal) transcripciones.insertarSegmentos(listOf(aEntidad(transcripcionId, s)))
                }
                fun avance(p: Float, etapa: String) {
                    val total = PESO_PREPARAR + p * (1 - PESO_PREPARAR)
                    val transcurrido = System.currentTimeMillis() - inicioAsr
                    val restante = if (p > 0.03f) ((transcurrido / p) * (1 - p) / 1000).toLong() else null
                    actualizar(etapa, total, restante)
                }
                try {
                    val pcm = AudioPcm(wav, duracion, desde, hasta)
                    if (enNube) {
                        nube.transcribir(pcm, opciones, { p, prov ->
                            avance(p, prov?.let { ETAPA_NUBE + it.id } ?: ETAPA_TRANSCRIBIENDO)
                        }, { s -> canal.trySend(s) }, ::avisarCambio)
                    } else {
                        motor.transcribir(pcm, opciones, { p, _ -> avance(p, ETAPA_TRANSCRIBIENDO) }, { s -> canal.trySend(s) })
                    }
                } finally {
                    canal.close()
                    guardador.join()
                }
            }
            if (resultado.cancelado) throw CancellationException()
            if (enNube) transcripciones.cambiarMotor(transcripcionId, resultado.motor, resultado.modelo)
            transcripciones.activar(transcripcionId, audio.id, System.currentTimeMillis() - inicio)
            trabajos.actualizar(idTrabajo, Trabajo.EN_CURSO, 1f, ETAPA_TRANSCRIBIENDO, 0)
            trabajos.terminar(idTrabajo, Trabajo.HECHO, null, transcripcionId)
            Notificaciones.avisar(applicationContext, idAviso, texto(R.string.notif_transcripcion_lista), nombreAudio,
                R.drawable.ic_notif_transcribir, MainActivity.ACCION_ABRIR_TEXTO)
            Result.success()
        } catch (e: CancellationException) {
            marcarParada(transcripcionId)
            throw e
        } catch (e: InterruptedException) {
            marcarParada(transcripcionId)
            Result.failure()
        } catch (e: Throwable) {
            val mensaje = when (e) {
                is ErrorTranscripcion -> when (e.message) {
                    MotorWhisperLocal.MODELO_NO_INSTALADO -> texto(R.string.trabajo_error_sin_modelo)
                    MotorWhisperLocal.MODELO_NO_CARGA -> texto(R.string.trabajo_error_modelo_carga)
                    else -> texto(R.string.trabajo_error_motor)
                }
                is ErrorNube -> mensajeNube(e)
                is FormatoNoCompatible -> texto(R.string.trabajo_error_formato)
                is OutOfMemoryError -> texto(R.string.trabajo_error_memoria)
                else -> texto(R.string.trabajo_error_generico)
            }
            withContext(NonCancellable) {
                transcripcionId?.let { transcripciones.borrar(it) }
                trabajos.terminar(idTrabajo, Trabajo.ERROR, mensaje, null)
            }
            Notificaciones.avisar(applicationContext, idAviso, texto(R.string.notif_transcripcion_error), mensaje,
                R.drawable.ic_notif_transcribir, MainActivity.ACCION_ABRIR_TRANSCRIBIR)
            Result.failure()
        }
    }

    /**
     * Parada: borra la transcripción a medias. Si la pidió el usuario queda «cancelada»; si la paró el sistema
     * (memoria, batería, restricciones), vuelve a la cola y WorkManager la reanudará.
     */
    private suspend fun marcarParada(transcripcionId: Long?) = withContext(NonCancellable) {
        transcripcionId?.let { transcripciones.borrar(it) }
        val t = trabajos.obtener(idTrabajo)
        // Cancelar desde la notificación no pasa por ColaTrabajos: WorkManager ya habrá dejado el trabajo como CANCELLED.
        val canceladoEnWm = runCatching {
            androidx.work.WorkManager.getInstance(applicationContext).getWorkInfoByIdFlow(id).first()?.state == WorkInfo.State.CANCELLED
        }.getOrDefault(false)
        val porUsuario = t == null || t.estado == Trabajo.CANCELADO || t.etapa == ColaTrabajos.ETAPA_CANCELANDO || canceladoEnWm
        if (porUsuario) trabajos.terminar(idTrabajo, Trabajo.CANCELADO, null, null)
        else trabajos.actualizar(idTrabajo, Trabajo.EN_COLA, 0f, "", null)
    }

    /** «Groq ha agotado el cupo de hoy; uso Mistral» (notificación aparte, que no desaparece sola). */
    private fun avisarCambio(c: CambioProveedor) {
        val motivo = when (c.motivo) {
            TipoErrorNube.CUPO -> texto(R.string.nube_motivo_cupo, c.de.nombre)
            TipoErrorNube.CREDITO -> texto(R.string.nube_motivo_credito, c.de.nombre)
            TipoErrorNube.CLAVE -> texto(R.string.nube_motivo_clave, c.de.nombre)
            TipoErrorNube.LIMITE -> texto(R.string.nube_motivo_limite, c.de.nombre)
            else -> texto(R.string.nube_motivo_fallo, c.de.nombre)
        }
        val siguiente = c.a?.nombre?.let { texto(R.string.nube_cambio_a, it) } ?: texto(R.string.nube_cambio_local)
        Notificaciones.avisar(applicationContext, idAviso + 1, texto(R.string.nube_cambio_titulo), "$motivo; $siguiente",
            R.drawable.ic_notif_transcribir, MainActivity.ACCION_ABRIR_TRANSCRIBIR)
    }

    private fun mensajeNube(e: ErrorNube): String {
        val nombre = e.proveedor?.nombre ?: texto(R.string.nube_el_servicio)
        return when (e.tipo) {
            TipoErrorNube.CLAVE -> texto(R.string.nube_error_clave, nombre)
            TipoErrorNube.CUPO -> texto(R.string.nube_error_cupo)
            TipoErrorNube.CREDITO -> texto(R.string.nube_error_credito, nombre)
            TipoErrorNube.RED -> texto(R.string.nube_error_red)
            TipoErrorNube.SERVIDOR -> texto(R.string.nube_error_servidor, nombre)
            TipoErrorNube.GRANDE -> texto(R.string.nube_error_grande, nombre)
            TipoErrorNube.LIMITE -> texto(R.string.nube_error_limite)
            TipoErrorNube.SOLO_LOCAL -> texto(R.string.nube_error_solo_local)
            TipoErrorNube.PETICION, TipoErrorNube.RESPUESTA -> texto(R.string.nube_error_peticion, nombre, e.codigo.takeIf { it > 0 }?.toString() ?: "—")
        }
    }

    /** Android 10–11 ejecutan los trabajos urgentes como servicio en primer plano y piden esta notificación. */
    override suspend fun getForegroundInfo() = primerPlano(0f, texto(R.string.etapa_preparando))

    private fun texto(res: Int, vararg args: Any): String = applicationContext.getString(res, *args)

    private suspend fun etapa(etapa: String, progreso: Float, restante: Long?) =
        trabajos.actualizar(idTrabajo, Trabajo.EN_CURSO, progreso, etapa, restante)

    /** Desde callbacks (hilos nativo o de decodificación): guarda como mucho dos veces por segundo. */
    private fun actualizar(etapa: String, progreso: Float, restante: Long?) {
        val ahora = System.currentTimeMillis()
        if (ahora - ultimaActualizacion < 500) return
        ultimaActualizacion = ahora
        kotlinx.coroutines.runBlocking { etapa(etapa, progreso, restante) }
        val textoEtapa = when {
            etapa == ETAPA_PREPARANDO -> texto(R.string.etapa_preparando)
            etapa.startsWith(ETAPA_NUBE) -> texto(R.string.etapa_nube_pct, nube.nombre(etapa.removePrefix(ETAPA_NUBE)), (progreso * 100).toInt())
            else -> texto(R.string.etapa_transcribiendo_pct, (progreso * 100).toInt())
        }
        runCatching { kotlinx.coroutines.runBlocking { setForeground(primerPlano(progreso, textoEtapa)) } }
    }

    private fun primerPlano(progreso: Float, textoEtapa: String) = Notificaciones.primerPlano(
        applicationContext, id, idNotificacion, texto(R.string.notif_transcribiendo, nombreAudio), textoEtapa, progreso,
        R.drawable.ic_notif_transcribir, MainActivity.ACCION_ABRIR_TRANSCRIBIR,
    )

    companion object {
        const val CLAVE_AUDIO = "audio"
        const val CLAVE_OPCIONES = "opciones"
        const val CLAVE_DESDE = "desde"
        const val CLAVE_HASTA = "hasta"
        const val ETAPA_PREPARANDO = "preparando"
        const val ETAPA_CARGANDO = "cargando"
        const val ETAPA_TRANSCRIBIENDO = "transcribiendo"
        /** Seguido del id del proveedor: «nube:groq». */
        const val ETAPA_NUBE = "nube:"
        private const val PESO_PREPARAR = 0.1f
        private val json = Json { encodeDefaults = true }

        fun aEntidad(transcripcionId: Long, s: SegmentoAsr) = Segmento(
            transcripcionId = transcripcionId, inicioMs = s.inicioMs, finMs = s.finMs, texto = s.texto, confianza = s.confianza,
            palabrasJson = json.encodeToString(ListSerializer(PalabraAsr.serializer()), s.palabras),
        )
    }
}
