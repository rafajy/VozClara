package com.vozclara.app.motores.asr

import com.vozclara.app.comun.ModoUso
import com.vozclara.app.motores.modelos.CalidadAsr
import com.vozclara.app.motores.modelos.Catalogo
import com.vozclara.app.motores.modelos.CatalogoModelos

/** Resultado de elegir motor y modelo para una transcripción. */
sealed interface Eleccion {
    data class Local(val opciones: OpcionesAsr) : Eleccion
    /** Falta el modelo [modeloId]: hay que descargarlo (o elegir otra calidad). */
    data class FaltaModelo(val modeloId: String) : Eleccion
    /** Se pidió la nube y aún no hay ningún proveedor configurado (fase 06). */
    data object NubeNoDisponible : Eleccion
}

/**
 * Elige motor y modelo según el modo de uso y los ajustes (lógica pura, con tests).
 * - Simple: el modelo predeterminado si está descargado; si no, el mejor modelo descargado.
 * - Medio: el modelo descargado de la calidad elegida (el predeterminado si es de esa calidad). Avanzado: el modelo exacto si se eligió.
 * Hasta la fase 06 «Automático» equivale a «Local».
 */
object SelectorMotores {
    fun elegir(modo: ModoUso, a: AjustesTranscripcion, catalogo: Catalogo, instalado: (String) -> Boolean, hilosAuto: Int): Eleccion {
        if (modo != ModoUso.SIMPLE && a.motor == MotorElegido.NUBE) return Eleccion.NubeNoDisponible
        val predeterminado = a.modelo ?: CatalogoModelos.predeterminado(catalogo).id
        val modelo: String = when (modo) {
            ModoUso.SIMPLE -> when {
                instalado(predeterminado) -> predeterminado
                else -> catalogo.whisper.filter { instalado(it.id) }.maxByOrNull { it.precision }?.id ?: predeterminado
            }
            // Medio: el predeterminado de Ajustes si es de la calidad elegida y está descargado; si no, cualquier
            // modelo descargado de esa calidad; si no hay ninguno, el recomendado para esa calidad (se pedirá descargarlo).
            ModoUso.MEDIO -> {
                val deCalidad = catalogo.whisper.filter { it.calidad == a.calidad }
                val recomendado = CatalogoModelos.paraCalidad(catalogo, a.calidad)?.id
                when {
                    a.modelo != null && deCalidad.any { it.id == a.modelo } && instalado(a.modelo) -> a.modelo
                    recomendado != null && instalado(recomendado) -> recomendado
                    else -> deCalidad.firstOrNull { instalado(it.id) }?.id ?: recomendado ?: predeterminado
                }
            }
            ModoUso.AVANZADO -> a.modelo ?: CatalogoModelos.paraCalidad(catalogo, a.calidad)?.id ?: predeterminado
        }
        if (!instalado(modelo)) return Eleccion.FaltaModelo(modelo)
        val calidad = catalogo.whisper.firstOrNull { it.id == modelo }?.calidad ?: CalidadAsr.EQUILIBRADO
        val hazAuto = when (calidad) { CalidadAsr.RAPIDO -> 1; CalidadAsr.EQUILIBRADO -> 3; CalidadAsr.PRECISO -> 5 }
        val avanzado = modo == ModoUso.AVANZADO
        return Eleccion.Local(
            OpcionesAsr(
                modelo = modelo,
                // El vocabulario es del usuario, no un parámetro: se aplica en todos los modos.
                vocabulario = a.vocabulario,
                quitarMuletillas = modo != ModoUso.SIMPLE && a.quitarMuletillas,
                numerosEnCifras = modo == ModoUso.SIMPLE || a.numerosEnCifras,
                haz = if (avanzado && a.haz > 0) a.haz.coerceIn(1, 8) else hazAuto,
                temperatura = if (avanzado) a.temperatura.coerceIn(0f, 1f) else 0f,
                umbralNoVoz = if (avanzado) a.umbralNoVoz.coerceIn(0f, 1f) else 0.6f,
                hilos = if (avanzado && a.hilos > 0) a.hilos.coerceIn(1, 16) else hilosAuto,
                maxLongitudSegmento = if (avanzado) a.maxLongitudSegmento.coerceIn(0, 500) else 0,
            ),
        )
    }
}
