package com.vozclara.app.motores.asr.vivo

import com.vozclara.app.motores.modelos.GestorModelos
import com.vozclara.app.motores.modelos.ModeloWhisper

/** Crea el motor local por frases de un modelo en vivo (corrección 11): sherpa (Kroko, Nemotron), Vosk o Moonshine. */
object FabricaVivo {
    fun crear(modelos: GestorModelos, c: ConfigVivo): MotorVivoFrases? {
        val m = modelos.modelo(c.modelo) ?: return null
        val repaso = c.repaso?.takeIf { modelos.instalado(it) }?.let { id ->
            val r = modelos.modelo(id)
            RepasoVivo(modelos.archivo(id), r?.motor.orEmpty(), r?.idioma ?: "es")
        }
        val dir = modelos.archivo(m.id)
        return when (m.motor) {
            ModeloWhisper.MOTOR_VOSK -> MotorVivoVosk(dir, c, repaso)
            ModeloWhisper.MOTOR_MOONSHINE_VIVO -> MotorVivoMoonshine(dir, MotorVivoMoonshine.arquitectura(m.id), c, repaso)
            ModeloWhisper.MOTOR_STREAMING ->
                // Los modelos multilingües (Nemotron, ≥ 400 MB) fijan el idioma y usan hasta 4 hilos.
                if (m.bytes > GRANDE) MotorVivoSherpa(dir, c, repaso, idioma = m.idioma, maxHilos = 4) else MotorVivoSherpa(dir, c, repaso)
            else -> null
        }
    }

    private const val GRANDE = 400_000_000L
}
