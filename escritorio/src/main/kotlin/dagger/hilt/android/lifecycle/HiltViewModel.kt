package dagger.hilt.android.lifecycle

/** Sustituto de escritorio: en el PC los ViewModel los crea el Inyector (com.vozclara.escritorio.di). */
@Target(AnnotationTarget.CLASS) @Retention(AnnotationRetention.RUNTIME) annotation class HiltViewModel
