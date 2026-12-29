package com.vozclara.escritorio.sistema

/**
 * Bloqueo de VozClara en el PC (lo que en Android hace la huella o el PIN del móvil). Hasta la fase E8 no hay
 * credencial: [disponible] es falso y Ajustes › Privacidad lo muestra como no disponible.
 */
object BloqueoEscritorio {
    fun disponible(): Boolean = false

    /** Pide desbloquear y llama a [resultado] con true si se desbloqueó. */
    fun pedir(titulo: String, subtitulo: String, resultado: (Boolean) -> Unit) { resultado(!disponible()) }
}
