package com.vozclara.app.resumen

import com.vozclara.app.comun.ModoUso
import com.vozclara.app.motores.asr.MotivoSinNube
import com.vozclara.app.motores.nube.AjustesNube
import com.vozclara.app.motores.nube.CatalogoNube
import com.vozclara.app.motores.nube.EstadoUso
import com.vozclara.app.motores.nube.LogicaCupos
import com.vozclara.app.motores.nube.Proveedor
import com.vozclara.app.motores.nube.TipoProveedor

/** Motor elegido para resumir. */
sealed interface EleccionResumen {
    data class Local(val modelo: String) : EleccionResumen
    /** [respaldoLocal]: modelo local con el que terminar si la nube falla por cupos o red (null = no hay). */
    data class Nube(val cadena: List<String>, val modelos: Map<String, String>, val respaldoLocal: String?) : EleccionResumen
    data class FaltaModelo(val modelo: String) : EleccionResumen
    data class NubeNoDisponible(val motivo: MotivoSinNube) : EleccionResumen
}

/**
 * Elige motor para resumir (lógica pura, con tests). Automático (y siempre en Simple): Gemma en el móvil si está
 * descargado; si no, la nube por orden (GRATIS → CRÉDITO → DE PAGO si se permite). Local: Gemma. Nube: la cadena
 * de proveedores con clave y cupo, o el proveedor exacto elegido en Avanzado.
 */
object SelectorResumen {
    fun elegir(
        modo: ModoUso,
        a: AjustesResumen,
        catalogo: CatalogoNube,
        nube: AjustesNube,
        configurados: Set<String>,
        usos: Map<String, EstadoUso>,
        hayRed: Boolean,
        modeloLocal: String?,
        instalado: (String) -> Boolean,
    ): EleccionResumen {
        val motor = if (modo == ModoUso.SIMPLE) MotorResumenElegido.AUTOMATICO
        else MotorResumenElegido.entries.firstOrNull { it.name == a.motor } ?: MotorResumenElegido.AUTOMATICO
        // El predeterminado de Ajustes › Modelos de resumen vale en todos los modos; si no está, el que haya instalado.
        val local = a.modeloLocal?.takeIf(instalado) ?: modeloLocal
        val localOk = local != null && instalado(local)
        val exacto = a.proveedor.takeIf { modo == ModoUso.AVANZADO && motor == MotorResumenElegido.NUBE }
        val permitidos = ordenar(catalogo, nube).filter { it.id in configurados }.let { l -> if (exacto != null) l.filter { it.id == exacto } else l }
        val cadena = permitidos.filter { !LogicaCupos.agotado(it, usos[clave(it.id)] ?: EstadoUso()) }
        val sinNube = when {
            nube.soloLocal -> MotivoSinNube.SOLO_LOCAL
            permitidos.isEmpty() -> MotivoSinNube.SIN_CLAVES
            cadena.isEmpty() -> MotivoSinNube.AGOTADOS
            !hayRed -> MotivoSinNube.SIN_RED
            else -> null
        }
        fun enNube() = EleccionResumen.Nube(
            cadena.map { it.id },
            cadena.associate { it.id to (nube.modelos[clave(it.id)]?.takeIf { m -> m.isNotBlank() } ?: it.modelos.first()) },
            if (exacto == null && localOk) local else null,
        )
        return when (motor) {
            MotorResumenElegido.LOCAL -> if (localOk) EleccionResumen.Local(local!!) else EleccionResumen.FaltaModelo(local.orEmpty())
            MotorResumenElegido.NUBE -> if (sinNube != null) EleccionResumen.NubeNoDisponible(sinNube) else enNube()
            MotorResumenElegido.AUTOMATICO -> when {
                localOk -> EleccionResumen.Local(local!!)
                sinNube == null -> enNube()
                local != null -> EleccionResumen.FaltaModelo(local)
                else -> EleccionResumen.NubeNoDisponible(sinNube)
            }
        }
    }

    /** Proveedores de resumen por tipo (GRATIS, CRÉDITO, PAGO si se permite) y, dentro, el orden del usuario. */
    fun ordenar(catalogo: CatalogoNube, n: AjustesNube): List<Proveedor> {
        val posicion = { p: Proveedor -> n.orden.indexOf(p.id).let { if (it < 0) Int.MAX_VALUE else it } }
        return catalogo.resumen
            .filter { !(n.soloGratis && it.tipo == TipoProveedor.PAGO) }
            .withIndex()
            .sortedWith(compareBy({ it.value.tipo.ordinal }, { posicion(it.value) }, { it.index }))
            .map { it.value }
    }

    /** Clave del modelo elegido en [AjustesNube.modelos] y del contador de uso: con prefijo para no pisar los de voz. */
    fun clave(id: String) = com.vozclara.app.motores.llm.UsoLlm.clave(id)
}
