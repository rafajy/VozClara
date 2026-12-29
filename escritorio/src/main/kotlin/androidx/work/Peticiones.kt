package androidx.work

import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.reflect.KClass

enum class NetworkType { NOT_REQUIRED, CONNECTED, UNMETERED, NOT_ROAMING, METERED }
enum class OutOfQuotaPolicy { RUN_AS_NON_EXPEDITED_WORK_REQUEST, DROP_WORK_REQUEST }
enum class ExistingWorkPolicy { REPLACE, KEEP, APPEND, APPEND_OR_REPLACE }
enum class ExistingPeriodicWorkPolicy { REPLACE, KEEP, UPDATE, CANCEL_AND_REENQUEUE }

/** En el PC las condiciones (cargando, batería…) no aplican: se guardan y se ignoran, salvo la red (se intenta igual). */
class Constraints private constructor() {
    class Builder {
        fun setRequiresCharging(v: Boolean) = this
        fun setRequiresBatteryNotLow(v: Boolean) = this
        fun setRequiresStorageNotLow(v: Boolean) = this
        fun setRequiresDeviceIdle(v: Boolean) = this
        fun setRequiredNetworkType(v: NetworkType) = this
        fun build() = Constraints()
    }
    companion object { @JvmField val NONE = Constraints() }
}

/** Petición de trabajo: clase del worker, datos de entrada y etiquetas. */
abstract class WorkRequest(val id: UUID, val clase: KClass<out ListenableWorker>, val datos: Data, val tags: Set<String>, val retrasoMs: Long) {
    abstract class Builder<B : Builder<B, W>, W : WorkRequest>(internal val clase: KClass<out ListenableWorker>) {
        internal var datos = Data.EMPTY
        internal val etiquetas = LinkedHashSet<String>()
        internal var retrasoMs = 0L
        @Suppress("UNCHECKED_CAST") private fun yo() = this as B
        fun setInputData(d: Data): B { datos = d; return yo() }
        fun addTag(t: String): B { etiquetas += t; return yo() }
        fun setConstraints(c: Constraints): B = yo()
        fun setExpedited(p: OutOfQuotaPolicy): B = yo()
        fun setInitialDelay(n: Long, u: TimeUnit): B { retrasoMs = u.toMillis(n); return yo() }
        fun setInitialDelay(d: java.time.Duration): B { retrasoMs = d.toMillis(); return yo() }
        fun setBackoffCriteria(p: Any?, n: Long, u: TimeUnit): B = yo()
        fun keepResultsForAtLeast(n: Long, u: TimeUnit): B = yo()
        abstract fun build(): W
    }
}

class OneTimeWorkRequest(id: UUID, clase: KClass<out ListenableWorker>, datos: Data, tags: Set<String>, retrasoMs: Long) :
    WorkRequest(id, clase, datos, tags, retrasoMs) {
    open class Builder(clase: KClass<out ListenableWorker>) : WorkRequest.Builder<Builder, OneTimeWorkRequest>(clase) {
        override fun build() = OneTimeWorkRequest(UUID.randomUUID(), clase, datos, etiquetas.toSet() + clase.java.name, retrasoMs)
    }
}

class PeriodicWorkRequest(id: UUID, clase: KClass<out ListenableWorker>, datos: Data, tags: Set<String>, val periodoMs: Long) :
    WorkRequest(id, clase, datos, tags, 0) {
    class Builder(clase: KClass<out ListenableWorker>, private val periodoMs: Long) : WorkRequest.Builder<Builder, PeriodicWorkRequest>(clase) {
        override fun build() = PeriodicWorkRequest(UUID.randomUUID(), clase, datos, etiquetas.toSet() + clase.java.name, periodoMs)
    }
}

inline fun <reified W : ListenableWorker> OneTimeWorkRequestBuilder(): OneTimeWorkRequest.Builder = OneTimeWorkRequest.Builder(W::class)
inline fun <reified W : ListenableWorker> PeriodicWorkRequestBuilder(n: Long, u: TimeUnit): PeriodicWorkRequest.Builder =
    PeriodicWorkRequest.Builder(W::class, u.toMillis(n))
inline fun <reified W : ListenableWorker> PeriodicWorkRequestBuilder(d: java.time.Duration): PeriodicWorkRequest.Builder =
    PeriodicWorkRequest.Builder(W::class, d.toMillis())
