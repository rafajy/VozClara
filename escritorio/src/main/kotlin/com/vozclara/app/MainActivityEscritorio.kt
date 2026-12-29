package com.vozclara.app

/** En el PC no hay MainActivity: solo sus acciones (las usan los avisos compartidos para saber qué pantalla abrir). */
object MainActivity {
    const val ACCION_GRABAR = "com.vozclara.app.action.GRABAR"
    const val ACCION_ABRIR_GRABAR = "com.vozclara.app.action.ABRIR_GRABAR"
    const val ACCION_ABRIR_TEXTO = "com.vozclara.app.action.ABRIR_TEXTO"
    const val ACCION_ABRIR_TRANSCRIBIR = "com.vozclara.app.action.ABRIR_TRANSCRIBIR"
    const val ACCION_ABRIR_TRATAR = "com.vozclara.app.action.ABRIR_TRATAR"
    const val ACCION_ABRIR_RESUMIR = "com.vozclara.app.action.ABRIR_RESUMIR"
}
