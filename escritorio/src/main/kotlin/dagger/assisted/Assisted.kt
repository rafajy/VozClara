package dagger.assisted

/** Sustitutos de escritorio de las anotaciones de Dagger (el Inyector del PC usa reflexión, no generación de código). */
@Target(AnnotationTarget.VALUE_PARAMETER) @Retention(AnnotationRetention.RUNTIME) annotation class Assisted(val value: String = "")
@Target(AnnotationTarget.CONSTRUCTOR) @Retention(AnnotationRetention.RUNTIME) annotation class AssistedInject
