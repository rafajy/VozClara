package androidx.hilt.work

/** Sustituto de escritorio: los workers los crea el Inyector del PC (com.vozclara.escritorio.di). */
@Target(AnnotationTarget.CLASS) @Retention(AnnotationRetention.RUNTIME) annotation class HiltWorker
