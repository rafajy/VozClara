package androidx.work

import android.content.Context
import com.vozclara.escritorio.di.Inyector
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import java.util.UUID

class WorkInfo(
    val id: UUID, val state: State, val tags: Set<String>, val progress: Data = Data.EMPTY, val outputData: Data = Data.EMPTY,
    val runAttemptCount: Int = 0,
) {
    enum class State { ENQUEUED, RUNNING, SUCCEEDED, FAILED, BLOCKED, CANCELLED;
        val isFinished: Boolean get() = this == SUCCEEDED || this == FAILED || this == CANCELLED }
    companion object {
        const val STOP_REASON_NOT_STOPPED = -256
        const val STOP_REASON_CANCELLED_BY_APP = 1
        const val STOP_REASON_FOREGROUND_SERVICE_TIMEOUT = 16
        const val STOP_REASON_TIMEOUT = 15
    }
}

/**
 * Sustituto de escritorio de WorkManager: los trabajos se ejecutan en la propia app como corrutinas (cuando VozClara se
 * cierra, se paran y la app Android los marca como interrumpidos igual que tras un cierre del proceso). Los workers los
 * crea el Inyector con su constructor @AssistedInject. [primerPlano] guarda lo que mostraría la notificación.
 */
abstract class WorkManager {
    abstract fun enqueue(peticion: WorkRequest): Operation
    abstract fun enqueueUniqueWork(nombre: String, politica: ExistingWorkPolicy, peticion: OneTimeWorkRequest): Operation
    abstract fun enqueueUniquePeriodicWork(nombre: String, politica: ExistingPeriodicWorkPolicy, peticion: PeriodicWorkRequest): Operation
    abstract fun cancelUniqueWork(nombre: String): Operation
    abstract fun cancelWorkById(id: UUID): Operation
    abstract fun cancelAllWorkByTag(etiqueta: String): Operation
    abstract fun getWorkInfoByIdFlow(id: UUID): Flow<WorkInfo?>
    abstract fun getWorkInfosByTagFlow(etiqueta: String): Flow<List<WorkInfo>>
    abstract fun getWorkInfosForUniqueWorkFlow(nombre: String): Flow<List<WorkInfo>>
    abstract fun getWorkInfosByTag(etiqueta: String): java.util.concurrent.Future<List<WorkInfo>>
    fun createCancelPendingIntent(id: UUID): Any = id

    companion object {
        @JvmStatic fun getInstance(contexto: Context): WorkManager = GestorTrabajosEscritorio.unico
    }
}

/** Resultado de una operación (en el PC todo es inmediato: [result] ya está completo). */
class Operation {
    val result: java.util.concurrent.Future<Operation> get() = java.util.concurrent.CompletableFuture.completedFuture(this)
}

class GestorTrabajosEscritorio internal constructor() : WorkManager() {
    private val ambito = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val infos = MutableStateFlow<Map<UUID, WorkInfo>>(emptyMap())
    private val trabajos = HashMap<UUID, Job>()
    private val workers = HashMap<UUID, ListenableWorker>()
    private val unicos = HashMap<String, MutableList<UUID>>()
    private val cerrojo = Any()
    /** Lo último que cada trabajo pidió mostrar en primer plano (título y progreso en la app). */
    val primerPlano = MutableStateFlow<Map<UUID, ForegroundInfo>>(emptyMap())
    /** Trabajos activos o recién terminados (para la vista de trabajos). */
    val estado: StateFlow<Map<UUID, WorkInfo>> get() = infos

    private fun poner(i: WorkInfo) { infos.update { it + (i.id to i) } }

    override fun enqueue(peticion: WorkRequest): Operation { lanzar(peticion, null); return Operation() }

    override fun enqueueUniqueWork(nombre: String, politica: ExistingWorkPolicy, peticion: OneTimeWorkRequest): Operation {
        // Comprobar y lanzar con el cerrojo: dos peticiones KEEP a la vez no lanzan dos trabajos.
        synchronized(cerrojo) {
            val previos = unicos[nombre].orEmpty().filter { infos.value[it]?.state?.isFinished == false }
            when (politica) {
                ExistingWorkPolicy.KEEP -> if (previos.isNotEmpty()) return Operation()
                ExistingWorkPolicy.REPLACE -> previos.forEach { cancelar(it) }
                ExistingWorkPolicy.APPEND, ExistingWorkPolicy.APPEND_OR_REPLACE -> {
                    lanzar(peticion, nombre, previos.mapNotNull { trabajos[it] }); return Operation()
                }
            }
            lanzar(peticion, nombre)
        }
        return Operation()
    }

    override fun enqueueUniquePeriodicWork(nombre: String, politica: ExistingPeriodicWorkPolicy, peticion: PeriodicWorkRequest): Operation {
        synchronized(cerrojo) { unicos[nombre].orEmpty().toList() }.forEach { cancelar(it) }
        val periodo = peticion.periodoMs.coerceAtLeast(15 * 60_000L)
        val id = peticion.id
        poner(WorkInfo(id, WorkInfo.State.ENQUEUED, peticion.tags))
        synchronized(cerrojo) {
            unicos.getOrPut(nombre) { mutableListOf() } += id
            trabajos[id] = ambito.launch {
                var intento = 0
                while (isActive) {
                    delay(periodo)
                    ejecutar(OneTimeWorkRequest(id, peticion.clase, peticion.datos, peticion.tags, 0), intento++, periodico = true)
                }
            }
        }
        return Operation()
    }

    private fun lanzar(p: WorkRequest, nombre: String?, esperarA: List<Job> = emptyList()) {
        poner(WorkInfo(p.id, if (esperarA.isEmpty()) WorkInfo.State.ENQUEUED else WorkInfo.State.BLOCKED, p.tags))
        synchronized(cerrojo) {
            if (nombre != null) unicos.getOrPut(nombre) { mutableListOf() } += p.id
            trabajos[p.id] = ambito.launch {
                esperarA.forEach { runCatching { it.join() } }
                if (p.retrasoMs > 0) delay(p.retrasoMs)
                var intento = 0
                while (isActive) {
                    val r = ejecutar(p, intento) ?: break
                    if (r !is ListenableWorker.Result.Retry) break
                    intento++
                    poner(WorkInfo(p.id, WorkInfo.State.ENQUEUED, p.tags, runAttemptCount = intento))
                    delay(minOf(30_000L shl minOf(intento, 6), 5 * 3_600_000L))
                }
            }
        }
    }

    /**
     * Tratamientos de audio a la vez (ffmpeg y el DSP usan varios núcleos y bastante memoria): importar diez audios con
     * «Mejorar» no los lanza todos juntos. Las transcripciones ya van de una en una (turno de ASR).
     */
    private val turnosTratar = kotlinx.coroutines.sync.Semaphore(2)

    /** Ejecuta el worker; null si se canceló. */
    private suspend fun ejecutar(p: WorkRequest, intento: Int, periodico: Boolean = false): ListenableWorker.Result? {
        val params = WorkerParameters(p.id, p.datos, p.tags, intento, this)
        return try {
            val contexto = Inyector.obtener(Context::class.java)
            val worker = Inyector.crear(p.clase.java, mapOf(Context::class.java to contexto, WorkerParameters::class.java to params))
            synchronized(cerrojo) { workers[p.id] = worker }
            poner(WorkInfo(p.id, WorkInfo.State.RUNNING, p.tags, runAttemptCount = intento))
            val r = if (p.clase.simpleName == "TratamientoWorker") turnosTratar.withPermitCompat { (worker as CoroutineWorker).doWork() }
                else (worker as CoroutineWorker).doWork()
            poner(WorkInfo(p.id, when {
                periodico -> WorkInfo.State.ENQUEUED
                r is ListenableWorker.Result.Success -> WorkInfo.State.SUCCEEDED
                r is ListenableWorker.Result.Failure -> WorkInfo.State.FAILED
                else -> WorkInfo.State.ENQUEUED
            }, p.tags, outputData = r.outputData, runAttemptCount = intento))
            r
        } catch (e: CancellationException) {
            // Al cerrar la app no se marca como cancelado (el worker lo deja en la cola; al abrir queda como interrumpido).
            if (!cerrando) poner(WorkInfo(p.id, WorkInfo.State.CANCELLED, p.tags, runAttemptCount = intento))
            throw e
        } catch (e: Throwable) {
            // Sin el mensaje: un error de la nube puede repetir parte de la clave.
            System.err.println("VozClara: el trabajo ${p.clase.simpleName} falló: ${e.javaClass.name}")
            poner(WorkInfo(p.id, WorkInfo.State.FAILED, p.tags, runAttemptCount = intento))
            ListenableWorker.Result.failure()
        } finally {
            synchronized(cerrojo) { workers.remove(p.id) }
            primerPlano.update { it - p.id }
        }
    }

    private fun cancelar(id: UUID) {
        val (job, w) = synchronized(cerrojo) { trabajos.remove(id) to workers[id] }
        // Primero el estado (CANCELLED) y luego parar: el worker distingue así «cancelado» de «parado por el sistema».
        if (!cerrando) infos.update { m ->
            val i = m[id]
            if (i != null && !i.state.isFinished) m + (id to WorkInfo(id, WorkInfo.State.CANCELLED, i.tags, runAttemptCount = i.runAttemptCount)) else m
        }
        w?.isStopped = true
        job?.cancel()
    }

    override fun cancelUniqueWork(nombre: String): Operation {
        synchronized(cerrojo) { unicos[nombre].orEmpty().toList() }.forEach { cancelar(it) }
        return Operation()
    }
    override fun cancelWorkById(id: UUID): Operation { cancelar(id); return Operation() }
    override fun cancelAllWorkByTag(etiqueta: String): Operation {
        infos.value.values.filter { etiqueta in it.tags }.forEach { cancelar(it.id) }
        return Operation()
    }

    override fun getWorkInfoByIdFlow(id: UUID): Flow<WorkInfo?> = infos.map { it[id] }
    override fun getWorkInfosByTagFlow(etiqueta: String): Flow<List<WorkInfo>> = infos.map { m -> m.values.filter { etiqueta in it.tags } }
    override fun getWorkInfosForUniqueWorkFlow(nombre: String): Flow<List<WorkInfo>> =
        infos.map { m -> synchronized(cerrojo) { unicos[nombre].orEmpty().toList() }.mapNotNull { m[it] } }
    override fun getWorkInfosByTag(etiqueta: String): java.util.concurrent.Future<List<WorkInfo>> =
        java.util.concurrent.CompletableFuture.completedFuture(infos.value.values.filter { etiqueta in it.tags })

    internal fun progreso(id: UUID, d: Data) {
        if (id !in infos.value) return
        infos.update { m -> m[id]?.let { a -> m + (id to WorkInfo(id, a.state, a.tags, progress = d, runAttemptCount = a.runAttemptCount)) } ?: m }
    }
    internal fun primerPlano(id: UUID, f: ForegroundInfo) { primerPlano.update { it + (id to f) } }

    /** Al cerrar la app: se cancelan todos (los workers dejan su estado como en una cancelación). */
    @Volatile private var cerrando = false

    /**
     * Al cerrar la app: se paran todos como una parada del sistema (no como «cancelado»: los workers los dejan en la
     * cola y al volver a abrir quedan como interrumpidos) y se espera hasta 10 s a que guarden su estado, antes de que
     * se cierre la base de datos.
     */
    fun cerrar() {
        cerrando = true
        synchronized(cerrojo) { trabajos.keys.toList() }.forEach { cancelar(it) }
        runBlocking { withTimeoutOrNull(10_000) { ambito.coroutineContext[Job]?.cancelAndJoin() } }
        ambito.cancel()
        synchronized(GestorTrabajosEscritorio) { if (instancia === this) instancia = null }
    }

    companion object {
        @Volatile private var instancia: GestorTrabajosEscritorio? = null
        /** El gestor de la app (uno nuevo tras [cerrar]: en las pruebas se abren y cierran varias apps en el mismo proceso). */
        val unico: GestorTrabajosEscritorio get() = synchronized(this) { instancia ?: GestorTrabajosEscritorio().also { instancia = it } }
    }
}

private suspend inline fun <T> kotlinx.coroutines.sync.Semaphore.withPermitCompat(accion: () -> T): T {
    acquire()
    try { return accion() } finally { release() }
}
