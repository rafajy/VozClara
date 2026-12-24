package com.vozclara.app.trabajos

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.vozclara.app.MainActivity
import com.vozclara.app.R
import com.vozclara.app.datos.bd.AudioDao
import com.vozclara.app.datos.bd.HablanteDao
import com.vozclara.app.datos.bd.Resumen
import com.vozclara.app.datos.bd.ResumenDao
import com.vozclara.app.datos.bd.Trabajo
import com.vozclara.app.datos.bd.TrabajoDao
import com.vozclara.app.datos.bd.TranscripcionDao
import com.vozclara.app.comun.EstadoGlobal
import com.vozclara.app.motores.llm.MotorLlmLocal
import com.vozclara.app.motores.llm.MotorLlmNube
import com.vozclara.app.motores.llm.PeticionLlm
import com.vozclara.app.motores.nube.CambioProveedor
import com.vozclara.app.motores.nube.ErrorNube
import com.vozclara.app.motores.nube.TipoErrorNube
import com.vozclara.app.motores.modelos.GestorModelos
import com.vozclara.app.resumen.FaseResumen
import com.vozclara.app.resumen.ParcialesGuardados
import com.vozclara.app.resumen.PeticionResumen
import com.vozclara.app.resumen.Prompts
import com.vozclara.app.resumen.Resumidor
import com.vozclara.app.texto.Documento
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/**
 * Genera un resumen (en primer plano, con progreso y «Cancelar»). Con la nube, varios resúmenes van en paralelo; con
 * Gemma en el móvil esperan su turno (un solo modelo en memoria). El texto se guarda a medida que llega.
 */
@HiltWorker
class ResumenWorker @AssistedInject constructor(
    @Assisted contexto: Context,
    @Assisted parametros: WorkerParameters,
    private val audios: AudioDao,
    private val trabajos: TrabajoDao,
    private val resumenes: ResumenDao,
    private val transcripciones: TranscripcionDao,
    private val hablantes: HablanteDao,
    private val local: MotorLlmLocal,
    private val nube: MotorLlmNube,
    private val modelos: GestorModelos,
    private val global: EstadoGlobal,
    private val gestorNube: com.vozclara.app.motores.nube.GestorNube,
) : CoroutineWorker(contexto, parametros) {

    private val idTrabajo = id.toString()
    private val idNotificacion = 6000 + (id.hashCode() and 0x3ff)
    private var nombreAudio = ""
    private var ultimaEscritura = 0L
    /** Llamadas al modelo en este resumen (registro de rendimiento). */
    @Volatile private var llamadas = 0
    private var progresoActual = 0f
    private var etapaActual = ""
    private var hayRespaldo = false
    private var inicioRitmo = 0L
    private var progresoBase = 0f
    private var ultimoInforme = 0L
    /** Notas parciales de la transcripción, compartidas con sus otros resúmenes (R1); caducan a la semana sin uso. */
    private var guardados: ParcialesGuardados? = null

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val resumenId = inputData.getLong(CLAVE_RESUMEN, -1)
        val r = resumenes.obtener(resumenId)
        val audio = r?.let { audios.obtener(it.audioId) }
        if (r == null || audio == null) {
            trabajos.terminar(idTrabajo, Trabajo.ERROR, texto(R.string.trabajo_error_audio), null)
            return@withContext Result.failure()
        }
        if (trabajos.obtener(idTrabajo)?.estado == Trabajo.CANCELADO) {
            resumenes.fallar(r.id, Resumen.CANCELADO, null)
            return@withContext Result.success()
        }
        nombreAudio = audio.nombre
        guardados = r.transcripcionId?.let { ParcialesGuardados.deTranscripcion(applicationContext.filesDir, it) }?.also { it.usado() }
        runCatching { ParcialesGuardados.limpiarViejos(applicationContext.filesDir) }
        // Auditoría c31: primer plano desde el principio (con condiciones de batería no es urgente y la espera por calor
        // puede durar 10 min) y la espera dentro del try, para que «Cancelar» mientras espera no deje el resumen colgado.
        runCatching { setForeground(primerPlano(-1f, texto(R.string.etapa_preparando))) }
        var inicio = System.currentTimeMillis()
        try {
            Condiciones.esperarTemperatura(applicationContext)
            inicio = System.currentTimeMillis()
            val p = json.decodeFromString(PeticionResumen.serializer(), r.peticionJson)
            val t = r.transcripcionId?.let { transcripciones.obtener(it) } ?: throw ErrorResumen(texto(R.string.resumen_error_sin_texto))
            val doc = Documento(transcripciones.segmentos(t.id), hablantes.deTranscripcion(t.id))
            val lineas = Prompts.lineas(doc)
            if (lineas.isEmpty()) throw ErrorResumen(texto(R.string.resumen_error_sin_texto))
            val propia = p.propia ?: global.ajustes.value?.resumen?.plantillasPropias?.firstOrNull { it.id == p.plantilla }
            val textos = Prompts.leer(applicationContext)
            var motor = ""
            var modelo = ""
            // Corrección 10: el resumen entero también va al registro de rendimiento (cada llamada al modelo, aparte).
            val medida = com.vozclara.app.comun.RegistroRendimiento.empezar(applicationContext, "Resumen completo")
            llamadas = 0
            val md = try { if (p.local != null) {
                motor = Resumen.MOTOR_LOCAL; modelo = p.local
                resumirLocal(textos, p, p.local, lineas, propia)
            } else {
                try {
                    hayRespaldo = p.respaldoLocal?.let { modelos.instalado(it) } == true
                    // Si un proveedor falla por cupo o clave, el resumen se rehace con el siguiente y con su tamaño de trozo.
                    val (res, pv) = Condiciones.conTurnoResumen { nube.conCadena(p.nube, p.modelosNube, ::avisarCambio) { pv ->
                        Resumidor(textos, pv.maxEntrada, guardados, "${pv.proveedor.id}/${pv.modelo}") { pet, alTexto ->
                            val n = ++llamadas
                            val m = com.vozclara.app.comun.RegistroRendimiento.empezar(applicationContext, "Resumen · llamada $n")
                            val t = try { pv.generar(pet).texto } catch (e: Throwable) {
                                m.terminar(0, 0, "${pv.proveedor.id}/${pv.modelo} · error: ${e.javaClass.simpleName}"); throw e
                            }
                            m.terminar(0, 0, "${pv.proveedor.id}/${pv.modelo} · entrada ${pet.sistema.length + pet.usuario.length} caracteres · salida ${t.length} caracteres")
                            t.also(alTexto)
                        }
                            .resumir(p, lineas, propia, ::informar) { escribir(r.id, it) }
                    } }
                    motor = pv.proveedor.id; modelo = pv.modelo
                    res
                } catch (e: ErrorNube) {
                    val pasajero = e.tipo in listOf(TipoErrorNube.CUPO, TipoErrorNube.CREDITO, TipoErrorNube.LIMITE, TipoErrorNube.RED, TipoErrorNube.SERVIDOR)
                    val respaldo = p.respaldoLocal?.takeIf { pasajero && modelos.instalado(it) } ?: throw e
                    motor = Resumen.MOTOR_LOCAL; modelo = respaldo
                    resumirLocal(textos, p, respaldo, lineas, propia)
                }
            } } catch (e: Throwable) {
                medida.terminar(0, 0, "${modelo.ifBlank { "?" }} · ${lineas.size} líneas · $llamadas llamadas · " +
                    if (e is CancellationException) "parado" else "error: ${e.javaClass.simpleName}")
                throw e
            }
            medida.terminar(
                audio.duracionMs, 0,
                "${if (motor == Resumen.MOTOR_LOCAL) "local" else motor} · $modelo · ${lineas.size} líneas, ${lineas.sumOf { it.texto.length }} caracteres · " +
                    "$llamadas ${if (llamadas == 1) "llamada" else "llamadas"} al modelo · ${md.length} caracteres de resumen",
            )
            if (md.isBlank()) throw ErrorResumen(texto(R.string.resumen_error_vacio))
            resumenes.terminar(r.id, md.trim(), motor, modelo, System.currentTimeMillis() - inicio)
            // Regenerar: el anterior se quita solo ahora que el nuevo está listo.
            p.sustituye?.takeIf { it != r.id }?.let { resumenes.borrar(it) }
            trabajos.terminar(idTrabajo, Trabajo.HECHO, null, r.id)
            Notificaciones.avisar(applicationContext, idNotificacion + 10_000, texto(R.string.resumen_listo_titulo), nombreAudio,
                R.drawable.ic_notif_resumir, MainActivity.ACCION_ABRIR_RESUMIR)
            Result.success()
        } catch (e: CancellationException) {
            marcarParada(r.id)
            throw e
        } catch (e: Throwable) {
            com.vozclara.app.comun.RegistroErrores.anotar(applicationContext, "Resumen", e)
            val msg = when (e) {
                is ErrorResumen -> e.message.orEmpty()
                is ErrorNube -> MensajesNube.mensaje(applicationContext, e)
                is IllegalStateException -> when (e.message) {
                    MotorLlmLocal.FALTA_MODELO -> texto(R.string.resumen_error_falta_modelo)
                    MotorLlmLocal.NO_CARGA -> texto(R.string.resumen_error_no_carga)
                    else -> texto(R.string.resumen_error_generico)
                }
                is OutOfMemoryError -> texto(R.string.resumen_error_memoria)
                else -> texto(R.string.resumen_error_generico)
            }
            android.util.Log.w("VozClaraResumen", "Resumen fallido", e)
            withContext(NonCancellable) {
                resumenes.fallar(r.id, Resumen.ERROR, msg)
                trabajos.terminar(idTrabajo, Trabajo.ERROR, msg, null)
            }
            Notificaciones.avisar(applicationContext, idNotificacion + 10_000, texto(R.string.resumen_error_titulo, nombreAudio), msg,
                R.drawable.ic_notif_resumir, MainActivity.ACCION_ABRIR_RESUMIR)
            Result.failure()
        }
    }

    /**
     * Parada: si la pidió el usuario, el resumen queda «cancelado»; si la hizo el sistema (memoria, tiempo en segundo
     * plano, actualización), vuelve a la cola sin el texto a medias y WorkManager lo reanudará.
     */
    private suspend fun marcarParada(resumenId: Long) = withContext(NonCancellable) {
        val t = trabajos.obtener(idTrabajo)
        val canceladoEnWm = runCatching {
            androidx.work.WorkManager.getInstance(applicationContext).getWorkInfoByIdFlow(id).first()?.state == androidx.work.WorkInfo.State.CANCELLED
        }.getOrDefault(false)
        val porUsuario = t == null || t.estado == Trabajo.CANCELADO || t.etapa == ColaTrabajos.ETAPA_CANCELANDO || canceladoEnWm
        if (porUsuario) {
            trabajos.terminar(idTrabajo, Trabajo.CANCELADO, null, null)
            resumenes.fallar(resumenId, Resumen.CANCELADO, null)
        } else {
            // Las partes ya resumidas se conservan: al reanudarse no se vuelven a generar.
            trabajos.actualizar(idTrabajo, Trabajo.EN_COLA, 0f, "", null)
            resumenes.avance(resumenId, "")
            Notificaciones.avisarSiLimite(applicationContext, this@ResumenWorker, idNotificacion + 10_001, nombreAudio, R.drawable.ic_notif_resumir)
        }
    }

    private suspend fun resumirLocal(
        textos: com.vozclara.app.resumen.TextosPrompt, p: PeticionResumen, modeloId: String,
        lineas: List<com.vozclara.app.resumen.LineaTranscripcion>, propia: com.vozclara.app.resumen.PlantillaPropia?,
    ): String {
        if (local.ocupado) informarEtapa(texto(R.string.resumen_etapa_esperando))
        fun resumidor(limite: Int) = Resumidor(textos, limite, guardados, modeloId) { pet: PeticionLlm, alTexto ->
            local.generar(
                modeloId, pet, alTexto, alCargar = { informarEtapa(texto(R.string.resumen_etapa_cargando)) }, ajustarContexto = true,
                etapa = "Resumen · llamada ${++llamadas}",
            ).texto
        }
        val id = inputData.getLong(CLAVE_RESUMEN, -1)
        // El tamaño de los trozos depende del contexto con que cargue Gemma, que solo se sabe al cargarlo: si no pudo
        // usar el grande (16k) y se quedó en 8k, los trozos ya hechos no caben y se repite una vez con el límite real.
        val limite = local.maxTokensEntrada(modeloId)
        return try {
            resumidor(limite).resumir(p, lineas, propia, ::informar) { escribir(id, it) }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            if (local.maxTokensEntrada(modeloId) >= limite) throw e
            resumidor(local.maxTokensEntrada(modeloId)).resumir(p, lineas, propia, ::informar) { escribir(id, it) }
        }
    }


    /** Guarda el texto parcial como mucho cada 700 ms (el que se ve mientras se genera). */
    private fun escribir(id: Long, md: String) {
        val ahora = System.currentTimeMillis()
        if (ahora - ultimaEscritura < 700) return
        ultimaEscritura = ahora
        runBlocking { resumenes.avance(id, md) }
    }

    private fun informar(f: Float, fase: FaseResumen) {
        progresoActual = f
        // El ritmo se mide desde la última parte que llegó al instante (al reanudar, las ya guardadas no se generan):
        // si no, el tiempo restante saldría demasiado optimista.
        val ahora = System.currentTimeMillis()
        if (inicioRitmo == 0L || ahora - ultimoInforme < 1000) { progresoBase = f; inicioRitmo = ahora }
        ultimoInforme = ahora
        informarEtapa(when (fase) {
            FaseResumen.Directo -> texto(R.string.resumen_etapa_generando)
            is FaseResumen.Parte -> texto(R.string.resumen_etapa_parte, fase.n, fase.total)
            FaseResumen.Final -> texto(R.string.resumen_etapa_final)
        })
    }

    private fun informarEtapa(etapa: String) {
        etapaActual = etapa
        // Por partes: con al menos una hecha, lo que queda al ritmo de las anteriores.
        val transcurrido = System.currentTimeMillis() - inicioRitmo
        val hecho = progresoActual - progresoBase
        val restante = if (inicioRitmo > 0 && hecho >= 0.1f) (transcurrido / hecho * (1 - progresoActual) / 1000).toLong() else null
        runBlocking { trabajos.actualizar(idTrabajo, Trabajo.EN_CURSO, progresoActual, etapa, restante) }
        runCatching { runBlocking { setForeground(primerPlano(progresoActual, conRestante(applicationContext, etapa, restante))) } }
    }

    private fun avisarCambio(c: CambioProveedor) {
        Notificaciones.avisar(applicationContext, idNotificacion + 20_000, texto(R.string.nube_cambio_titulo),
            MensajesNube.cambio(applicationContext, c, hayRespaldo), R.drawable.ic_notif_resumir, MainActivity.ACCION_ABRIR_RESUMIR)
    }

    override suspend fun getForegroundInfo() = primerPlano(0f, texto(R.string.etapa_preparando))

    private fun texto(res: Int, vararg args: Any): String = applicationContext.getString(res, *args)

    private fun primerPlano(progreso: Float, etapa: String) = Notificaciones.primerPlano(
        applicationContext, id, idNotificacion, texto(R.string.notif_resumiendo, nombreAudio), etapa, progreso,
        R.drawable.ic_notif_resumir, MainActivity.ACCION_ABRIR_RESUMIR,
    )

    private class ErrorResumen(m: String) : Exception(m)

    companion object {
        const val CLAVE_RESUMEN = "resumen"
        private val json = Json { ignoreUnknownKeys = true }
    }
}
