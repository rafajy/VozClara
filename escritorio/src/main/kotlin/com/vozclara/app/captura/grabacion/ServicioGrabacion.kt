package com.vozclara.app.captura.grabacion

/**
 * En el PC no hay servicio de grabación de Android (graba GrabadorEscritorio, dentro de la app). Solo las constantes que
 * usa el código compartido.
 */
object ServicioGrabacion {
    const val ACCION_INICIAR = "com.vozclara.grabacion.INICIAR"
    const val ACCION_PAUSAR = "com.vozclara.grabacion.PAUSAR"
    const val ACCION_REANUDAR = "com.vozclara.grabacion.REANUDAR"
    const val ACCION_MARCAR = "com.vozclara.grabacion.MARCAR"
    const val ACCION_PARAR = "com.vozclara.grabacion.PARAR"
    /** Clave de error del vivo: falta la clave del proveedor. */
    const val ERROR_SIN_CLAVE = "SIN_CLAVE"
}
