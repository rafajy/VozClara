package com.vozclara.app.motores.hablantes

import com.vozclara.app.motores.asr.AudioPcm

/** Grupo de voz detectado: su huella media y, si se reconoció, la voz conocida. */
class HablanteDetectado(val grupo: Int, val huella: FloatArray, val vozConocidaId: Long?)

data class ResultadoHablantes(val turnos: List<TurnoHablante>, val hablantes: List<HablanteDetectado>)

/** Voz registrada por el usuario: huella normalizada. */
class HuellaConocida(val id: Long, val huella: FloatArray)

/** Motor de hablantes (docs/02_ARQUITECTURA.md). Implementación local con sherpa-onnx. */
interface MotorHablantes {
    suspend fun diarizar(
        audio: AudioPcm, opciones: OpcionesHablantes, conocidas: List<HuellaConocida>, progreso: (Float) -> Unit,
    ): ResultadoHablantes
}
