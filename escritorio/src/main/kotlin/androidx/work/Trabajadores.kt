package androidx.work

import android.content.Context
import java.util.UUID

/** Parámetros con los que el gestor crea un worker. */
class WorkerParameters internal constructor(
    val id: UUID, val inputData: Data, val tags: Set<String>, val runAttemptCount: Int, internal val gestor: GestorTrabajosEscritorio,
)

/** Lo que muestra un trabajo en primer plano (en el PC, el aviso lo pinta la propia app: ver Notificaciones). */
class ForegroundInfo(val notificationId: Int, val notification: Any?, val foregroundServiceType: Int = 0)

abstract class ListenableWorker(private val contexto: Context, private val parametros: WorkerParameters) {
    val applicationContext: Context get() = contexto
    val id: UUID get() = parametros.id
    val inputData: Data get() = parametros.inputData
    val tags: Set<String> get() = parametros.tags
    val runAttemptCount: Int get() = parametros.runAttemptCount
    @Volatile var isStopped: Boolean = false
        internal set
    /** En el PC un trabajo solo se para porque se cancela (no hay límites del sistema). */
    val stopReason: Int get() = WorkInfo.STOP_REASON_CANCELLED_BY_APP
    internal val gestorEscritorio get() = parametros.gestor

    /** Versiones «Async» de Android (ListenableWorker): en el PC se aplican al momento. */
    fun setProgressAsync(d: Data): java.util.concurrent.Future<Unit> =
        java.util.concurrent.CompletableFuture.completedFuture(kotlinx.coroutines.runBlocking { gestorEscritorio.progreso(id, d) })
    fun setForegroundAsync(f: ForegroundInfo): java.util.concurrent.Future<Unit> =
        java.util.concurrent.CompletableFuture.completedFuture(kotlinx.coroutines.runBlocking { gestorEscritorio.primerPlano(id, f) })

    sealed class Result(val outputData: Data) {
        class Success(d: Data = Data.EMPTY) : Result(d)
        class Failure(d: Data = Data.EMPTY) : Result(d)
        class Retry : Result(Data.EMPTY)
        companion object {
            @JvmStatic fun success(): Result = Success()
            @JvmStatic fun success(d: Data): Result = Success(d)
            @JvmStatic fun failure(): Result = Failure()
            @JvmStatic fun failure(d: Data): Result = Failure(d)
            @JvmStatic fun retry(): Result = Retry()
        }
    }
}

/** Como en Android: doWork en una corrutina; setProgress y setForeground actualizan el estado visible del trabajo. */
abstract class CoroutineWorker(contexto: Context, parametros: WorkerParameters) : ListenableWorker(contexto, parametros) {
    abstract suspend fun doWork(): Result
    open suspend fun getForegroundInfo(): ForegroundInfo = ForegroundInfo(0, null)
    suspend fun setProgress(d: Data) { gestorEscritorio.progreso(id, d) }
    suspend fun setForeground(f: ForegroundInfo) { gestorEscritorio.primerPlano(id, f) }

    /** Como en Android (propiedad obsoleta de CoroutineWorker): el despachador del trabajo, sin Job. */
    @Deprecated("Como en Android")
    open val coroutineContext: kotlinx.coroutines.CoroutineDispatcher = kotlinx.coroutines.Dispatchers.Default
}
