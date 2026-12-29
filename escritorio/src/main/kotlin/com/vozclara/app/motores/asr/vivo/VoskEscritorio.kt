package com.vozclara.app.motores.asr.vivo

/**
 * La Vosk para PC (0.3.45, la última publicada para Java) no tiene setEndpointerDelays (sí la de Android, 0.3.75). Como
 * extensión en el mismo paquete que MotorVivoVosk, la llamada compartida compila y en el PC no hace nada: se usan los
 * tiempos de corte por defecto de Vosk.
 */
internal fun org.vosk.Recognizer.setEndpointerDelays(inicio: Float, fin: Float, maximo: Float) {}
