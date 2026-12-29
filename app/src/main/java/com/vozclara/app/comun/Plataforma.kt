package com.vozclara.app.comun

/**
 * En qué se ejecuta el código compartido. En Android, [PC] es false; la versión de escritorio de este archivo
 * (escritorio/…/comun/Plataforma.kt) lo pone a true para ocultar lo que solo tiene sentido en el móvil (batería, Wi‑Fi,
 * vibración, pantalla encendida, KleidiAI…).
 */
object Plataforma {
    const val PC = false
}
