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
import com.vozclara.app.datos.bd.Hablante
import com.vozclara.app.datos.bd.HablanteDao
import com.vozclara.app.datos.bd.Segmento
import com.vozclara.app.datos.bd.Trabajo
import com.vozclara.app.datos.bd.TrabajoDao
import com.vozclara.app.datos.bd.Transcripcion
import com.vozclara.app.datos.bd.TranscripcionDao
import com.vozclara.app.datos.bd.TratamientoDao
import com.vozclara.app.tratamiento.DatosTratar
import com.vozclara.app.tratamiento.MapaCadena
import com.vozclara.app.motores.asr.AudioPcm
import com.vozclara.app.motores.asr.ErrorTranscripcion
import com.vozclara.app.motores.asr.FusionTranscripciones
import com.vozclara.app.motores.asr.OpcionesAsr
import com.vozclara.app.motores.asr.MotorWhisperLocal
import com.vozclara.app.motores.asr.PalabraAsr
import com.vozclara.app.motores.asr.SegmentoAsr
import com.vozclara.app.motores.audio.FormatoNoCompatible
import com.vozclara.app.motores.hablantes.AlineadorHablantes
import com.vozclara.app.motores.hablantes.ColoresHablantes
import com.vozclara.app.motores.hablantes.HablanteDetectado
import com.vozclara.app.motores.hablantes.HuellaConocida
import com.vozclara.app.motores.hablantes.MotorHablantesLocal
import com.vozclara.app.motores.hablantes.OpcionesHablantes
import com.vozclara.app.motores.hablantes.TurnoHablante
import com.vozclara.app.motores.hablantes.VocesConocidas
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
 * Con hablantes (fase 08), después reconoce quién habla (etiquetas de la nube o sherpa-onnx en el móvil).
 * Con [CLAVE_BASE] solo reconoce hablantes sobre una transcripción ya hecha: crea una versión nueva con ellos.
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
    private val hablantes: MotorHablantesLocal,
    private val hablanteDao: HablanteDao,
    private val flujo: FlujoAutomatico,
    private val llm: com.vozclara.app.motores.llm.MotorLlmLocal,
    private val tratamiento: TratamientoDao,
    private val gestorModelos: com.vozclara.app.motores.modelos.GestorModelos,
) : CoroutineWorker(contexto, parametros) {

    private val idTrabajo = id.toString()
    private val idNotificacion = 3000 + (id.hashCode() and 0x3ff)
    /** Los avisos finales usan otro id: WorkManager borra la notificación de primer plano al terminar. */
    private val idAviso = idNotificacion + 10_000
    private var nombreAudio = ""
    /** Modelo local del resumen que sigue en el flujo (para precargarlo); null si no hay. */
    @Volatile private var resumenPrevisto: String? = null
    @Volatile private var precargaPedida = false
    /** Bloque 7: fichas que se prevé que necesite el resumen (Gemma se precarga con ese contexto). */
    @Volatile private var fichasPrevistas = com.vozclara.app.motores.llm.MotorLlmLocal.MAX_TOKENS

    private fun quizaPrecargar(restanteS: Long?) {
        val m = resumenPrevisto ?: return
        if (precargaPedida || restanteS == null || restanteS > PRECARGA_LLM_S) return
        precargaPedida = true
        llm.precargar(m, fichasPrevistas)
    }
    private var ultimaActualizacion = 0L

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        // Primer plano desde el principio (sin el límite de 10 min de los trabajos normales) mientras espera su turno.
        nombreAudio = audios.obtener(inputData.getLong(CLAVE_AUDIO, -1))?.nombre.orEmpty()
        runCatching { setForeground(primerPlano(-1f, texto(R.string.etapa_en_cola))) }
        try {
            cola.turnoAsr.withLock {
                Condiciones.esperarTemperatura(applicationContext)
                transcribir()
            }
        } catch (e: CancellationException) {
            // Cancelado mientras esperaba el turno.
            marcarParada(null)
            throw e
        } finally {
            publicador.cerrar()
        }
    }

    private suspend fun transcribir(): Result = withContext(Dispatchers.IO) {
        trabajos.obtener(idTrabajo)?.takeIf { it.estado == Trabajo.CANCELADO }?.let { t ->
            t.resultadoId?.let { cola.borrarAMedias(it) }
            return@withContext Result.success()
        }
        val audioId = inputData.getLong(CLAVE_AUDIO, -1)
        val opciones = runCatching { ColaTrabajos.leerOpciones(inputData.getString(CLAVE_OPCIONES).orEmpty()) }.getOrNull()
        val opcionesHablantes = inputData.getString(CLAVE_HABLANTES)?.let { runCatching { ColaTrabajos.leerHablantes(it) }.getOrNull() }
        val baseId = inputData.getLong(CLAVE_BASE, -1).takeIf { it > 0 }
        val audio = audios.obtener(audioId)
        if (audio == null || opciones == null || (baseId != null && opcionesHablantes == null)) {
            trabajos.terminar(idTrabajo, Trabajo.ERROR, texto(R.string.trabajo_error_audio), null)
            return@withContext Result.failure()
        }
        nombreAudio = audio.nombre
        val inicio = System.currentTimeMillis()
        var transcripcionId: Long? = null
        var avisoHablantes: String? = null
        try {
            etapa(ETAPA_PREPARANDO, 0f, null)
            runCatching { setForeground(primerPlano(0f, texto(R.string.etapa_preparando))) }
            // La versión tratada vigente (si se pidió y existe); «Volver a reconocer hablantes» usa el original,
            // como los tiempos de la transcripción base.
            val tratada = if (baseId == null && opciones.usarTratado) versionTratada(audio.id) else null
            val original = tratada?.archivo ?: archivos.absoluta(audio.rutaOriginal)
            val wav = File(archivos.carpeta(audio.id), tratada?.cache ?: ArchivosAudio.NOMBRE_PCM16K)
            // Solo se guarda la caché de la versión vigente.
            if (tratada != null) archivos.carpeta(audio.id).listFiles().orEmpty()
                .filter { it.name.startsWith(ArchivosAudio.PREFIJO_PCM16K_TRATADO) && it.name != tratada.cache && !it.name.endsWith(".tmp") }
                .forEach { it.delete() }
            val mapa = tratada?.mapa?.takeIf { it.cambia }
            val duracion = PreparadorAsr.preparar(applicationContext, original, wav, { p ->
                actualizar(ETAPA_PREPARANDO, p * PESO_PREPARAR, null)
            }, { isStopped })
            coroutineContext.ensureActive()

            if (baseId != null) {
                // El id se guarda nada más crear la copia: si el reconocimiento falla o se cancela, el catch la borra.
                val copia = copiarBase(audio.id, baseId)
                transcripcionId = copia.id
                hablantesDeCopia(copia, wav, duracion, opcionesHablantes!!)
                terminarBien(copia.id, audio.id, inicio)
                return@withContext Result.success()
            }
            // Los límites del fragmento llegan en la línea de tiempo del original.
            val desdeOrig = inputData.getLong(CLAVE_DESDE, -1).takeIf { it >= 0 }
            val hastaOrig = inputData.getLong(CLAVE_HASTA, -1).takeIf { it > (desdeOrig ?: 0L) }
            val desde = desdeOrig?.let { mapa?.aTratado(it) ?: it }?.coerceAtMost(duracion) ?: 0L
            val hasta = hastaOrig?.let { mapa?.aTratado(it) ?: it }?.takeIf { it > desde }?.coerceAtMost(duracion) ?: duracion
            val esFragmento = desde > 0 || hasta < duracion
            val enNube = opciones.nube.isNotEmpty()
            val opcionesJson = ColaTrabajos.escribirOpciones(opciones)
            val fuente = if (tratada != null) Transcripcion.FUENTE_TRATADO else Transcripcion.FUENTE_ORIGINAL
            // Reanudación (bloque 2): si este mismo trabajo ya transcribió una parte antes de que el sistema lo parara o
            // se cerrara el proceso, se sigue desde su último tramo completo en vez de empezar de cero.
            val reanudada = reanudable(audio.id, enNube, opcionesJson, fuente, wav.name, desde, hasta)
            val reanudarDesde = reanudada?.second
            transcripcionId = reanudada?.first ?: transcripciones.insertar(
                Transcripcion(
                    audioId = audio.id,
                    motor = opciones.nube.firstOrNull() ?: motor.id,
                    modelo = opciones.nube.firstOrNull()?.let { opciones.modelosNube[it] } ?: opciones.modelo,
                    fragmentoInicioMs = (desdeOrig ?: 0L).takeIf { esFragmento },
                    fragmentoFinMs = (hastaOrig ?: audio.duracionMs).takeIf { esFragmento },
                    fuente = fuente,
                    opcionesJson = opcionesJson,
                ),
            )
            trabajos.ponerResultado(idTrabajo, transcripcionId)
            val punto = PuntoAsr.archivo(archivos.carpeta(audio.id), transcripcionId)
            if (enNube) {
                etapa(ETAPA_NUBE + opciones.nube.first(), PESO_PREPARAR, null)
                runCatching { setForeground(primerPlano(PESO_PREPARAR, texto(R.string.etapa_enviando))) }
            } else {
                etapa(ETAPA_CARGANDO, PESO_PREPARAR, null)
                runCatching { setForeground(primerPlano(PESO_PREPARAR, texto(R.string.etapa_cargando))) }
            }

            val inicioAsr = System.currentTimeMillis()
            val finAsr = if (opcionesHablantes != null) 1f - PESO_HABLANTES else 1f
            // Corrección 16: con fusión, el modelo base es una de [partes] pasadas (el progreso se reparte entre ellas).
            val fusion = if (enNube) emptyList() else opciones.fusion
            val partes = 1 + fusion.size
            val idT = transcripcionId
            val p0 = (reanudarDesde?.let { PuntoAsr.progreso(desde, hasta, it, 0f) } ?: 0f) / partes
            val resultado = if (reanudarDesde != null && reanudarDesde >= hasta) {
                // Ya estaba todo transcrito: solo faltaban los hablantes.
                com.vozclara.app.motores.asr.ResultadoAsr(motor.id, opciones.modelo, emptyList())
            } else coroutineScope {
                // Los segmentos llegan desde el hilo nativo: se guardan en orden con un canal. Un Long marca el fin de un
                // tramo: se guarda el punto de control cuando ya están escritos todos sus segmentos.
                val canal = Channel<Any>(Channel.UNLIMITED)
                val guardador = launch {
                    // Último segmento del último tramo terminado: si un tramo se repite sin VAD, lo posterior se borra.
                    var ultimoTramo = transcripciones.ultimoSegmentoId(idT) ?: 0L
                    for (x in canal) when (x) {
                        is SegmentoAsr -> transcripciones.insertarSegmentos(listOf(aEntidad(idT, aOriginal(x, mapa))))
                        is Long -> {
                            ultimoTramo = transcripciones.ultimoSegmentoId(idT) ?: 0L
                            runCatching { PuntoAsr.guardar(punto, PuntoAsr(x, ultimoTramo, wav.name)) }
                        }
                        REPETIR_TRAMO -> transcripciones.borrarSegmentosTras(idT, ultimoTramo)
                    }
                }
                // Bloque 5: si el flujo sigue con un resumen local, Gemma se carga (≈10 s) cuando quedan unos 20 s de
                // transcripción, en la GPU y a la vez, en lugar de después.
                // Con hablantes después, la precarga espera al final de esa etapa (si no, Gemma se descargaría por reposo).
                fichasPrevistas = com.vozclara.app.motores.llm.MotorLlmLocal.fichasPrevistasResumen(
                    hasta - desde, runCatching { flujo.salidaResumenPrevista() }.getOrDefault(1_650),
                )
                resumenPrevisto = try {
                    inputData.getString(ColaTrabajos.CLAVE_FLUJO)?.let { flujo.resumenLocalPrevisto(FlujoAutomatico.decodificar(it)) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    null
                }
                fun avance(p: Float, etapa: String) {
                    // Al reanudar, el motor cuenta solo lo que falta: se pasa a progreso del total, y el tiempo restante
                    // se calcula con el ritmo de esta ejecución.
                    val pt = (reanudarDesde?.let { PuntoAsr.progreso(desde, hasta, it, p) } ?: p) / partes
                    val total = PESO_PREPARAR + pt * (finAsr - PESO_PREPARAR)
                    val transcurrido = System.currentTimeMillis() - inicioAsr
                    val hecho = pt - p0
                    val restante = if (hecho > 0.03f) ((transcurrido / hecho) * (1 - pt) / 1000).toLong() else null
                    // Al final (p = 1) también, por si el progreso saltó sin pasar por «quedan ≤ 20 s».
                    if (opcionesHablantes == null && partes == 1) quizaPrecargar(if (p >= 0.999f) 0L else restante)
                    actualizar(etapa, total, restante)
                }
                try {
                    val pcm = AudioPcm(wav, duracion, reanudarDesde ?: desde, hasta)
                    if (enNube) {
                        nube.transcribir(pcm, opciones, { p, prov ->
                            avance(p, prov?.let { ETAPA_NUBE + it.id } ?: ETAPA_TRANSCRIBIENDO)
                        }, { s -> canal.trySend(s) }, ::avisarCambio)
                    } else {
                        motor.transcribir(pcm, opciones, { p, _ -> avance(p, ETAPA_TRANSCRIBIENDO) }, { s -> canal.trySend(s) },
                            alRepetirTramo = { canal.trySend(REPETIR_TRAMO) }) { fin -> canal.trySend(fin) }
                    }
                } finally {
                    canal.close()
                    guardador.join()
                }
            }
            if (resultado.cancelado) throw CancellationException()
            if (enNube) transcripciones.cambiarMotor(transcripcionId, resultado.motor, resultado.modelo)
            var avisoFusion: String? = null
            if (fusion.isNotEmpty()) {
                val fallidos = fusionar(transcripcionId, AudioPcm(wav, duracion, desde, hasta), opciones, fusion, mapa, finAsr, inicioAsr)
                if (fallidos.isNotEmpty()) {
                    avisoFusion = texto(R.string.trabajo_fusion_fallos, fallidos.joinToString(", "))
                    // El nombre («Fusión: A + B») solo con los modelos que sí entraron.
                    val usados = fusion.filter { id -> gestorModelos.modelo(id)?.nombre.let { it != null && it !in fallidos } }
                    withContext(NonCancellable) {
                        transcripciones.cambiarOpciones(transcripcionId, ColaTrabajos.escribirOpciones(opciones.copy(fusion = usados)))
                    }
                }
            }
            if (opcionesHablantes != null) {
                val pcm = AudioPcm(wav, duracion, desde, hasta)
                // Los hablantes se buscan en el audio transcrito (el tratado), así que los tiempos vuelven a su línea.
                val segs = transcripciones.segmentos(transcripcionId).map(::aAsr).map { aTratado(it, mapa) }
                // Si falla el reconocimiento de hablantes, la transcripción (que ya costó tiempo o cupo) se guarda sin ellos.
                avisoHablantes = try {
                    reconocer(transcripcionId, pcm, segs, resultado.segmentos, opcionesHablantes, finAsr, mapa); null
                } catch (e: ErrorTranscripcion) { mensajeHablantes(e) } catch (e: OutOfMemoryError) { texto(R.string.trabajo_error_memoria) }
                catch (e: CancellationException) { throw e }
                catch (e: InterruptedException) { throw e }
                catch (e: Exception) {
                    // Auditoría c31: un fallo inesperado del motor de hablantes tampoco borra la transcripción.
                    com.vozclara.app.comun.RegistroErrores.anotar(applicationContext, "Hablantes", e)
                    texto(R.string.trabajo_error_hablantes)
                }
            }
            terminarBien(transcripcionId, audio.id, inicio, avisoHablantes, avisoFusion)
            Result.success()
        } catch (e: CancellationException) {
            marcarParada(transcripcionId, audio.id)
            throw e
        } catch (e: InterruptedException) {
            marcarParada(transcripcionId, audio.id)
            Result.failure()
        } catch (e: Throwable) {
            com.vozclara.app.comun.RegistroErrores.anotar(applicationContext, "Transcripción", e)
            val mensaje = when (e) {
                is ErrorTranscripcion -> when (e.message) {
                    MotorWhisperLocal.MODELO_NO_INSTALADO -> texto(R.string.trabajo_error_sin_modelo)
                    MotorWhisperLocal.MODELO_NO_CARGA -> texto(R.string.trabajo_error_modelo_carga)
                    MotorHablantesLocal.HUELLA_NO_INSTALADA -> texto(R.string.trabajo_error_sin_huella)
                    MotorHablantesLocal.MODELO_NO_CARGA -> texto(R.string.trabajo_error_hablantes_carga)
                    BASE_NO_EXISTE -> texto(R.string.trabajo_error_base)
                    else -> texto(R.string.trabajo_error_motor)
                }
                is ErrorNube -> mensajeNube(e)
                is FormatoNoCompatible -> texto(R.string.trabajo_error_formato)
                is OutOfMemoryError -> texto(R.string.trabajo_error_memoria)
                else -> texto(R.string.trabajo_error_generico)
            }
            withContext(NonCancellable) {
                publicador.cerrar()
                transcripcionId?.let { transcripciones.borrar(it); PuntoAsr.archivo(archivos.carpeta(audio.id), it).delete() }
                trabajos.terminar(idTrabajo, Trabajo.ERROR, mensaje, null)
            }
            Notificaciones.avisar(applicationContext, idAviso, texto(R.string.notif_transcripcion_error), mensaje,
                R.drawable.ic_notif_transcribir, MainActivity.ACCION_ABRIR_TRANSCRIBIR)
            Result.failure()
        }
    }

    /**
     * Corrección 16: transcribe el mismo tramo con cada modelo de [fusion] y cambia el texto de los segmentos guardados
     * (los del modelo base, con sus tiempos) por el fusionado. Peso de cada modelo: su precisión en el catálogo; el
     * base, además, desempata frente a «nada». Si un modelo falla, se fusiona con los demás (y si fallan todos, queda el
     * base). Devuelve los nombres de los modelos que fallaron o faltan, para avisar.
     */
    private suspend fun fusionar(
        id: Long, pcm: AudioPcm, o: OpcionesAsr, fusion: List<String>, mapa: MapaCadena?, finAsr: Float, inicioAsr: Long,
    ): List<String> {
        val fallidos = ArrayList<String>()
        val partes = 1 + fusion.size
        val otros = ArrayList<Pair<List<SegmentoAsr>, Float>>()
        for ((k, mid) in fusion.withIndex()) {
            coroutineContext.ensureActive()
            val m = gestorModelos.modelo(mid) ?: run { fallidos += mid; null } ?: continue
            val etapa = ETAPA_FUSION + m.nombre
            actualizar(etapa, PESO_PREPARAR + (k + 1f) / partes * (finAsr - PESO_PREPARAR), null)
            try {
                val r = motor.transcribir(pcm, o.copy(modelo = mid, fusion = emptyList(),
                    haz = if (o.hazManual) o.haz else com.vozclara.app.motores.asr.SelectorMotores.hazAuto(m.calidad, pcm.duracionMs)), { p, _ ->
                    val pt = (k + 1 + p) / partes
                    val transcurrido = System.currentTimeMillis() - inicioAsr
                    val restante = if (pt > 0.03f) ((transcurrido / pt) * (1 - pt) / 1000).toLong() else null
                    actualizar(etapa, PESO_PREPARAR + pt * (finAsr - PESO_PREPARAR), restante)
                }, {}) {}
                if (r.cancelado) throw CancellationException()
                otros += r.segmentos.map { aOriginal(it, mapa) } to m.precision / 5f
            } catch (e: CancellationException) {
                throw e
            } catch (e: InterruptedException) {
                throw e
            } catch (e: Exception) {
                com.vozclara.app.comun.RegistroErrores.anotar(applicationContext, "Fusión ($mid)", e); fallidos += m.nombre
            } catch (e: OutOfMemoryError) {
                com.vozclara.app.comun.RegistroErrores.anotar(applicationContext, "Fusión ($mid)", e); fallidos += m.nombre
            }
        }
        if (otros.isEmpty()) return fallidos
        val base = transcripciones.segmentos(id)
        val pesoBase = (gestorModelos.modelo(o.modelo)?.precision ?: 3) / 5f
        val fusionados = withContext(Dispatchers.Default) { FusionTranscripciones.fusionarSegmentos(base.map(::aAsr), pesoBase, otros) }
        withContext(NonCancellable) { transcripciones.reemplazarSegmentos(id, fusionados.map { aEntidad(id, it) }) }
        return fallidos
    }

    /** [aviso]: la transcripción se guardó, pero sin hablantes (motivo); se muestra en Trabajos y en la notificación. */

    private suspend fun terminarBien(transcripcionId: Long, audioId: Long, inicio: Long, aviso: String? = null, avisoFusion: String? = null) {
        publicador.cerrar()
        transcripciones.activar(transcripcionId, audioId, System.currentTimeMillis() - inicio)
        PuntoAsr.archivo(archivos.carpeta(audioId), transcripcionId).delete()
        trabajos.actualizar(idTrabajo, Trabajo.EN_CURSO, 1f, ETAPA_TRANSCRIBIENDO, 0)
        val nota = listOfNotNull(avisoFusion, aviso?.let { texto(R.string.trabajo_sin_hablantes, it) }).joinToString("\n").ifEmpty { null }
        trabajos.terminar(idTrabajo, Trabajo.HECHO, nota, transcripcionId)
        Notificaciones.avisar(applicationContext, idAviso, texto(R.string.notif_transcripcion_lista), nota ?: nombreAudio,
            R.drawable.ic_notif_transcribir, MainActivity.ACCION_ABRIR_TEXTO)
        // «Hacerlo todo»: siguiente paso (resumir).
        inputData.getString(ColaTrabajos.CLAVE_FLUJO)?.let { runCatching { flujo.continuar(audioId, FlujoAutomatico.decodificar(it)) } }
    }

    private fun mensajeHablantes(e: ErrorTranscripcion): String = when (e.message) {
        MotorHablantesLocal.HUELLA_NO_INSTALADA -> texto(R.string.trabajo_error_sin_huella)
        MotorHablantesLocal.MODELO_NO_CARGA -> texto(R.string.trabajo_error_hablantes_carga)
        else -> texto(R.string.trabajo_error_hablantes)
    }

    /** [cache]: nombre de su caché de 16 kHz, con la firma de la cadena (otra versión → otra caché). */
    private class Tratada(val archivo: File, val mapa: MapaCadena, val cache: String)

    /** Versión tratada vigente con su mapa de tiempos (solo las operaciones que contiene), o null si no hay o falta el archivo. */
    private suspend fun versionTratada(audioId: Long): Tratada? {
        val v = tratamiento.version(audioId) ?: return null
        val archivo = archivos.absoluta(v.ruta).takeIf { it.isFile && it.length() > 0 } ?: return null
        val datos = DatosTratar(audios.obtener(audioId) ?: return null, tratamiento.todas(audioId), v)
        // Una versión que no corresponde a ningún prefijo de la cadena activa (cambio a medias) no se usa.
        if (datos.renderizadas.isEmpty()) return null
        val firma = v.firmaCadena.filter { it.isLetterOrDigit() }.take(24)
        return Tratada(archivo, datos.mapa, "${ArchivosAudio.PREFIJO_PCM16K_TRATADO}$firma.wav")
    }

    /** «Reconocer hablantes» sobre una transcripción ya hecha: copia sus segmentos en una versión nueva con hablantes. */
    private class Copia(val id: Long, val base: Transcripcion, val segs: List<SegmentoAsr>)

    private suspend fun copiarBase(audioId: Long, baseId: Long): Copia {
        val base = transcripciones.obtener(baseId)?.takeIf { it.audioId == audioId } ?: throw ErrorTranscripcion(BASE_NO_EXISTE)
        val segs = transcripciones.segmentos(baseId).map(::aAsr)
        if (segs.isEmpty()) throw ErrorTranscripcion(BASE_NO_EXISTE)
        val id = transcripciones.insertar(base.copy(id = 0, activa = false, enCurso = true, conHablantes = false, creadaEn = System.currentTimeMillis()))
        trabajos.ponerResultado(idTrabajo, id)
        return Copia(id, base, segs)
    }

    private suspend fun hablantesDeCopia(c: Copia, wav: File, duracion: Long, o: OpcionesHablantes) {
        val desde = (c.base.fragmentoInicioMs ?: 0L).coerceIn(0, duracion)
        val hasta = (c.base.fragmentoFinMs ?: duracion).coerceIn(desde, duracion)
        reconocer(c.id, AudioPcm(wav, duracion, desde, hasta), c.segs, emptyList(), o, PESO_PREPARAR)
    }

    /**
     * Reconoce los hablantes de [segs] y los guarda en la transcripción [id]. Usa las etiquetas de la nube ([deNube])
     * si todas vienen de un único trozo; si no (o no hay), sherpa-onnx en el móvil. Sin huella de voz descargada y
     * con etiquetas de varios trozos de la nube, se usan esas (cada trozo con sus propios hablantes).
     */
    private suspend fun reconocer(
        id: Long, pcm: AudioPcm, segs: List<SegmentoAsr>, deNube: List<SegmentoAsr>, o: OpcionesHablantes, desde: Float,
        mapa: MapaCadena? = null,
    ) {
        if (segs.isEmpty()) return
        etapa(ETAPA_HABLANTES, desde, null)
        runCatching { setForeground(primerPlano(desde, texto(R.string.etapa_hablantes))) }
        val etiquetas = deNube.mapNotNull { it.hablante }
        val todasEtiquetadas = deNube.isNotEmpty() && etiquetas.size == deNube.size
        val trozos = etiquetas.map { it.substringBefore('|') }.distinct().size
        val usarNube = todasEtiquetadas && (trozos == 1 || !hablantes.disponible())
        val (turnos, detectados) = if (usarNube) {
            val grupos = LinkedHashMap<String, Int>()
            deNube.map { TurnoHablante(it.inicioMs, it.finMs, grupos.getOrPut(it.hablante!!) { grupos.size }) } to emptyList<HablanteDetectado>()
        } else {
            // Solo las voces registradas con el mismo modelo de huella (las de otro modelo no son comparables).
            val modeloHuella = hablantes.modeloHuella()
            val conocidas = hablanteDao.voces().filter { it.modelo == modeloHuella }
                .mapNotNull { v -> VocesConocidas.huella(v)?.let { HuellaConocida(v.id, it) } }
            val inicio = System.currentTimeMillis()
            val r = hablantes.diarizar(pcm, o, conocidas) { p ->
                if (p >= 0.999f) quizaPrecargar(0L)
                else if (p > 0.05f) quizaPrecargar(((System.currentTimeMillis() - inicio) / p * (1 - p) / 1000).toLong())
                actualizar(ETAPA_HABLANTES, desde + p * (1f - desde) * 0.95f, null)
            }
            r.turnos to r.hablantes
        }
        coroutineContext.ensureActive()
        val (alineados, grupos) = AlineadorHablantes.renumerar(AlineadorHablantes.alinear(segs, turnos, o.solapamiento, o.turnoMinimoMs))
        val voces = hablanteDao.voces().associateBy { it.id }
        val lista = grupos.mapIndexed { n, g ->
            val voz = detectados.getOrNull(g)?.vozConocidaId?.let { voces[it] }
            Hablante(transcripcionId = id, etiqueta = "H${n + 1}", nombre = voz?.nombre ?: texto(R.string.hablante_n, n + 1),
                colorArgb = ColoresHablantes.color(n), vozConocidaId = voz?.id, orden = n)
        }.toMutableList()
        val hayVarios = alineados.any { it.hablante == AlineadorHablantes.VARIOS }
        val indiceVarios = lista.size
        if (hayVarios) lista += Hablante(transcripcionId = id, etiqueta = "VARIOS", nombre = texto(R.string.hablante_varios),
            colorArgb = ColoresHablantes.VARIOS, orden = indiceVarios, varios = true)
        val entidades = alineados.map { s ->
            val h = if (s.hablante == AlineadorHablantes.VARIOS) indiceVarios else s.hablante
            aEntidad(id, aOriginal(s.segmento, mapa)).copy(hablanteId = h.toLong())
        }
        withContext(NonCancellable) { transcripciones.ponerHablantes(id, lista, entidades) }
    }

    /**
     * Si este trabajo dejó una transcripción a medias con punto de control válido (mismo audio, opciones, fuente y
     * versión tratada [origen]; solo en el móvil), devuelve (id, ms desde el que seguir) tras quitar lo del tramo que quedó a medias.
     * Si dejó una que no sirve (p. ej. de la nube), la borra.
     */
    private suspend fun reanudable(audioId: Long, enNube: Boolean, opcionesJson: String, fuente: String, origen: String, desde: Long, hasta: Long): Pair<Long, Long>? {
        val previa = trabajos.obtener(idTrabajo)?.resultadoId?.let { transcripciones.obtener(it) } ?: return null
        if (!previa.enCurso || previa.audioId != audioId) return null
        val archivo = PuntoAsr.archivo(archivos.carpeta(audioId), previa.id)
        val punto = PuntoAsr.leer(archivo)
        if (punto == null || enNube || previa.opcionesJson != opcionesJson || previa.fuente != fuente ||
            punto.origen != origen || punto.hastaMs <= desde || punto.hastaMs > hasta
        ) {
            transcripciones.borrar(previa.id)
            archivo.delete()
            return null
        }
        // Con todo transcrito no se toca nada (los segmentos pueden haberse rehecho ya con hablantes).
        if (punto.hastaMs < hasta) transcripciones.borrarSegmentosTras(previa.id, punto.ultimoSegmentoId)
        android.util.Log.i("VozClaraAsr", "Transcripción reanudada desde ${punto.hastaMs / 1000} s")
        return previa.id to punto.hastaMs
    }

    /**
     * Parada. Si la pidió el usuario queda «cancelada» y se borra la transcripción a medias. Si la paró el sistema
     * (memoria, batería, restricciones, límite de 6 h de Android), vuelve a la cola y WorkManager la reanudará: con
     * punto de control se conserva lo hecho (seguirá desde ahí); sin él, se borra.
     */
    private suspend fun marcarParada(transcripcionId: Long?, audioId: Long? = null) = withContext(NonCancellable) {
        publicador.cerrar()
        val t = trabajos.obtener(idTrabajo)
        // Ya terminado (la app se cerró justo después de guardarlo): no se marca como interrumpido ni se borra nada.
        if (t != null && t.estado in setOf(Trabajo.HECHO, Trabajo.ERROR)) return@withContext
        // Cancelar desde la notificación no pasa por ColaTrabajos: WorkManager ya habrá dejado el trabajo como CANCELLED.
        val canceladoEnWm = runCatching {
            androidx.work.WorkManager.getInstance(applicationContext).getWorkInfoByIdFlow(id).first()?.state == WorkInfo.State.CANCELLED
        }.getOrDefault(false)
        val porUsuario = t == null || t.estado == Trabajo.CANCELADO || t.etapa == ColaTrabajos.ETAPA_CANCELANDO || canceladoEnWm
        val punto = if (transcripcionId != null && audioId != null) PuntoAsr.archivo(archivos.carpeta(audioId), transcripcionId) else null
        if (transcripcionId != null && (porUsuario || punto == null || PuntoAsr.leer(punto) == null)) {
            transcripciones.borrar(transcripcionId)
            punto?.delete()
        }
        // Cancelada mientras esperaba turno tras una parada del sistema: lo hecho antes tampoco se conserva.
        if (porUsuario && transcripcionId == null) t?.resultadoId?.let { cola.borrarAMedias(it) }
        if (porUsuario) trabajos.terminar(idTrabajo, Trabajo.CANCELADO, null, null)
        else {
            trabajos.actualizar(idTrabajo, Trabajo.EN_COLA, 0f, "", null)
            Notificaciones.avisarSiLimite(applicationContext, this@TranscripcionWorker, idAviso + 2, nombreAudio, R.drawable.ic_notif_transcribir)
        }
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
    private class Avance(val etapa: String, val progreso: Float, val restante: Long?)
    private val publicador = PublicadorAvance { a -> (a as Avance).let { publicarAvance(it.etapa, it.progreso, it.restante) } }

    /** Se llama desde el hilo que calcula: la publicación va en otro hilo (corrección 8). */
    private fun actualizar(etapa: String, progreso: Float, restante: Long?) {
        val ahora = System.currentTimeMillis()
        if (ahora - ultimaActualizacion < 500) return
        ultimaActualizacion = ahora
        publicador.enviar(Avance(etapa, progreso, restante))
    }

    private fun publicarAvance(etapa: String, progreso: Float, restante: Long?) {
        // Si el trabajo ya no está en curso (terminó o se paró), tampoco se toca la notificación.
        if (kotlinx.coroutines.runBlocking { trabajos.avanzar(idTrabajo, progreso, etapa, restante) } == 0) return
        val textoEtapa = when {
            etapa == ETAPA_PREPARANDO -> texto(R.string.etapa_preparando)
            etapa == ETAPA_HABLANTES -> texto(R.string.etapa_hablantes_pct, (progreso * 100).toInt())
            etapa.startsWith(ETAPA_NUBE) -> texto(R.string.etapa_nube_pct, nube.nombre(etapa.removePrefix(ETAPA_NUBE)), (progreso * 100).toInt())
            etapa.startsWith(ETAPA_FUSION) -> texto(R.string.etapa_fusion_pct, etapa.removePrefix(ETAPA_FUSION), (progreso * 100).toInt())
            else -> texto(R.string.etapa_transcribiendo_pct, (progreso * 100).toInt())
        }
        runCatching { kotlinx.coroutines.runBlocking { setForeground(primerPlano(progreso, conRestante(applicationContext, textoEtapa, restante))) } }
    }

    private fun primerPlano(progreso: Float, textoEtapa: String) = Notificaciones.primerPlano(
        applicationContext, id, idNotificacion, texto(R.string.notif_transcribiendo, nombreAudio), textoEtapa, progreso,
        R.drawable.ic_notif_transcribir, MainActivity.ACCION_ABRIR_TRANSCRIBIR,
    )

    companion object {
        /** Marca en el canal de segmentos: el tramo en curso se repite sin VAD (se borra lo que dio). */
        private val REPETIR_TRAMO = Any()
        /** Segundos de transcripción que quedan cuando se empieza a cargar Gemma para el resumen que sigue. */
        private const val PRECARGA_LLM_S = 20L
        const val CLAVE_AUDIO = "audio"
        const val CLAVE_OPCIONES = "opciones"
        const val CLAVE_DESDE = "desde"
        const val CLAVE_HASTA = "hasta"
        /** Opciones de hablantes (JSON); sin ella, transcripción sin hablantes. */
        const val CLAVE_HABLANTES = "hablantes"
        /** Transcripción sobre la que solo se reconocen hablantes. */
        const val CLAVE_BASE = "base"
        const val ETAPA_HABLANTES = "hablantes"
        const val BASE_NO_EXISTE = "base_no_existe"
        private const val PESO_HABLANTES = 0.2f
        const val ETAPA_PREPARANDO = "preparando"
        const val ETAPA_CARGANDO = "cargando"
        const val ETAPA_TRANSCRIBIENDO = "transcribiendo"
        /** Seguido del id del proveedor: «nube:groq». */
        const val ETAPA_NUBE = "nube:"
        /** Corrección 16: seguido del nombre del modelo con el que se transcribe para fusionar. */
        const val ETAPA_FUSION = "fusion:"
        private const val PESO_PREPARAR = 0.1f
        private val json = Json { encodeDefaults = true }

        /** Tiempos del audio tratado → tiempos del original (segmento y palabras). */
        fun aOriginal(s: SegmentoAsr, mapa: MapaCadena?): SegmentoAsr = if (mapa == null) s else convertir(s, mapa::aOriginal, true)

        fun aTratado(s: SegmentoAsr, mapa: MapaCadena?): SegmentoAsr = if (mapa == null) s else convertir(s, mapa::aTratado, false)

        /**
         * Al pasar al original, un fin que cae justo en una unión no debe cubrir el hueco quitado (aOriginal lleva
         * la unión al final del hueco): se convierte el último instante incluido, como en MapaCadena.reubicar.
         */
        private fun convertir(s: SegmentoAsr, f: (Long) -> Long, finExclusivo: Boolean): SegmentoAsr {
            fun fin(inicio: Long, finMs: Long): Long =
                (if (finExclusivo && finMs > inicio) f(finMs - 1) + 1 else f(finMs))
            val i = f(s.inicioMs)
            return s.copy(
                inicioMs = i, finMs = fin(s.inicioMs, s.finMs).coerceAtLeast(i),
                palabras = s.palabras.map { p -> val pi = f(p.inicioMs); p.copy(inicioMs = pi, finMs = fin(p.inicioMs, p.finMs).coerceAtLeast(pi)) },
            )
        }

        fun aAsr(s: Segmento) = SegmentoAsr(
            s.inicioMs, s.finMs, s.texto, s.confianza,
            runCatching { json.decodeFromString(ListSerializer(PalabraAsr.serializer()), s.palabrasJson) }.getOrDefault(emptyList()),
        )

        fun aEntidad(transcripcionId: Long, s: SegmentoAsr) = Segmento(
            transcripcionId = transcripcionId, inicioMs = s.inicioMs, finMs = s.finMs, texto = s.texto, confianza = s.confianza,
            palabrasJson = json.encodeToString(ListSerializer(PalabraAsr.serializer()), s.palabras),
        )
    }
}
