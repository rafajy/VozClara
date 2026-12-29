package dagger.hilt.android.qualifiers

/** Sustituto de escritorio de la anotación de Hilt (en el PC no hay Hilt: los objetos se crean a mano en EstadoApp). */
@Target(AnnotationTarget.VALUE_PARAMETER, AnnotationTarget.FIELD, AnnotationTarget.FUNCTION, AnnotationTarget.PROPERTY_GETTER)
@Retention(AnnotationRetention.BINARY)
annotation class ApplicationContext
