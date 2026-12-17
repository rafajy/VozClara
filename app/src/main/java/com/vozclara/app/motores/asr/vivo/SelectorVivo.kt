package com.vozclara.app.motores.asr.vivo

import com.vozclara.app.captura.AjustesGrabacion
import com.vozclara.app.comun.ModoUso
import com.vozclara.app.motores.asr.ContextoNube
import com.vozclara.app.motores.asr.MotorElegido
import com.vozclara.app.motores.asr.MotorWhisperLocal
import com.vozclara.app.motores.asr.SelectorMotores
import com.vozclara.app.motores.modelos.CalidadAsr
import com.vozclara.app.motores.modelos.Catalogo
import com.vozclara.app.motores.modelos.ModeloWhisper
import com.vozclara.app.motores.nube.EstadoUso
import com.vozclara.app.motores.nube.LogicaCupos
import com.vozclara.app.motores.nube.Proveedor

/** Por qué no se puede transcribir en vivo. */
enum class MotivoSinVivo { SIN_MODELO, SIN_NUBE, SIN_NADA }

sealed interface EleccionVivo {
    /** Local con [modelo] o nube con [proveedor] (y su modelo de streaming). */
    data class Local(val modelo: ModeloWhisper) : EleccionVivo
    data class Nube(val proveedor: Proveedor, val modelo: String) : EleccionVivo
    data class NoDisponible(val motivo: MotivoSinVivo) : EleccionVivo
}

/**
 * Elige el motor de la transcripción en vivo (lógica pura, con tests).
 * - Local: el modelo de Ajustes › Modelos de voz si está descargado; si no, el más rápido descargado.
 * - Nube: proveedores con streaming y clave, por orden (GRATIS → CRÉDITO GRATIS → DE PAGO si se permite),
 *   sin cupo agotado, respetando «solo local» y el aviso de privacidad de los que entrenan con los datos.
 * - Automático (siempre en Simple): local si hay un modelo «Rápido» descargado (el vivo necesita velocidad);
 *   si no, la nube; si tampoco, el modelo local que haya.
 */
object SelectorVivo {
    fun elegir(modo: ModoUso, g: AjustesGrabacion, catalogo: Catalogo, instalado: (String) -> Boolean, nube: ContextoNube): EleccionVivo {
        // El vivo usa whisper.cpp: Parakeet (otro motor) no entra.
        val instalados = catalogo.whisper.filter { it.esWhisper && instalado(it.id) }
        val elegido = g.vivoModelo?.let { id -> instalados.firstOrNull { it.id == id } }
        val local = elegido ?: instalados.maxWithOrNull(compareBy({ it.velocidad }, { it.precision }))
        val proveedores = proveedores(modo, g, nube)
        val motor = if (modo == ModoUso.SIMPLE) MotorElegido.AUTOMATICO else g.vivoMotor
        val enNube = proveedores.firstOrNull()?.let { EleccionVivo.Nube(it, it.vivoModelos.first()) }
        return when (motor) {
            MotorElegido.LOCAL -> local?.let { EleccionVivo.Local(it) } ?: EleccionVivo.NoDisponible(MotivoSinVivo.SIN_MODELO)
            MotorElegido.NUBE -> enNube ?: EleccionVivo.NoDisponible(MotivoSinVivo.SIN_NUBE)
            MotorElegido.AUTOMATICO -> when {
                local != null && (elegido != null || local.calidad == CalidadAsr.RAPIDO) -> EleccionVivo.Local(local)
                enNube != null -> enNube
                local != null -> EleccionVivo.Local(local)
                else -> EleccionVivo.NoDisponible(MotivoSinVivo.SIN_NADA)
            }
        }
    }

    /** Proveedores de streaming utilizables ahora, en orden de preferencia. */
    fun proveedores(modo: ModoUso, g: AjustesGrabacion, nube: ContextoNube): List<Proveedor> {
        val n = nube.ajustes
        if (n.soloLocal || !nube.hayRed) return emptyList()
        val exacto = g.vivoProveedor.takeIf { modo == ModoUso.AVANZADO && g.vivoMotor == MotorElegido.NUBE }
        return SelectorMotores.ordenar(nube.catalogo, n)
            .filter { it.vivo && it.vivoUrl.isNotBlank() && it.vivoModelos.isNotEmpty() && it.id in nube.configurados }
            .filter { !it.entrenaConDatos || it.id in n.avisosAceptados }
            .filter { !LogicaCupos.agotado(it, nube.usos[it.id] ?: EstadoUso()) }
            .filter { exacto == null || it.id == exacto }
    }

    /** Configuración final para el servicio de grabación. */
    fun config(e: EleccionVivo, g: AjustesGrabacion, modo: ModoUso, vocabulario: String, hilos: Int, etiqueta: String): ConfigVivo? = when (e) {
        is EleccionVivo.Local -> ConfigVivo(MotorWhisperLocal.ID, e.modelo.id, latencia(g, modo), vocabulario, hilos, etiqueta)
        is EleccionVivo.Nube -> ConfigVivo(e.proveedor.id, e.modelo, latencia(g, modo), vocabulario, hilos, etiqueta)
        is EleccionVivo.NoDisponible -> null
    }

    private fun latencia(g: AjustesGrabacion, modo: ModoUso) = if (modo == ModoUso.AVANZADO) g.vivoLatencia else LatenciaVivo.NORMAL
}
