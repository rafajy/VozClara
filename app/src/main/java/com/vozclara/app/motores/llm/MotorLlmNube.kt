package com.vozclara.app.motores.llm

import com.vozclara.app.comun.EstadoGlobal
import com.vozclara.app.motores.nube.CambioProveedor
import com.vozclara.app.motores.nube.ErrorNube
import com.vozclara.app.motores.nube.GestorNube
import com.vozclara.app.motores.nube.Proveedor
import com.vozclara.app.motores.nube.TipoErrorNube
import kotlinx.coroutines.delay
import javax.inject.Inject
import javax.inject.Singleton

/** Resultado de una petición a la nube: la respuesta y quién la dio. */
data class RespuestaNube(val respuesta: RespuestaLlm, val proveedor: Proveedor, val modelo: String)

/**
 * Generación de texto en la nube con una cadena de proveedores (05_MODELOS_IA.md §4.3): respeta el límite por minuto,
 * espera y reintenta los límites cortos y los fallos de red o de servidor, y si un proveedor agota su cupo, se queda
 * sin crédito, rechaza la clave o no acepta la petición, sigue con el siguiente y avisa. Cuenta peticiones y tokens.
 */
@Singleton
class MotorLlmNube @Inject constructor(
    private val gestor: GestorNube,
    private val global: EstadoGlobal,
) {
    /**
     * [cadena]: ids de proveedor en orden; [modelos]: modelo de cada uno. Lanza el último [ErrorNube] si no queda
     * ninguno (con `proveedor` puesto).
     */
    suspend fun generar(
        cadena: List<String>, modelos: Map<String, String>, pet: PeticionLlm, alCambiar: (CambioProveedor) -> Unit = {},
    ): RespuestaNube {
        val proveedores = cadena.mapNotNull { gestor.catalogo.deResumen(it) }
        if (proveedores.isEmpty()) throw ErrorNube(TipoErrorNube.CLAVE, detalle = "sin proveedores")
        var ultimo: ErrorNube? = null
        for ((i, p) in proveedores.withIndex()) {
            try {
                return intentar(p, modelos[p.id] ?: p.modelos.first(), pet)
            } catch (e: ErrorNube) {
                e.proveedor = p
                ultimo = e
                if (e.tipo == TipoErrorNube.SOLO_LOCAL) throw e
                if (e.tipo == TipoErrorNube.CUPO || e.tipo == TipoErrorNube.CREDITO) gestor.contador.marcarAgotado(p.id)
                alCambiar(CambioProveedor(p, proveedores.getOrNull(i + 1), e.tipo))
            }
        }
        throw ultimo ?: ErrorNube(TipoErrorNube.CLAVE)
    }

    private suspend fun intentar(p: Proveedor, modelo: String, pet: PeticionLlm): RespuestaNube {
        var fallos = 0
        while (true) {
            if (global.ajustes.value?.nube?.soloLocal == true) throw ErrorNube(TipoErrorNube.SOLO_LOCAL)
            val c = gestor.credenciales(p) ?: throw ErrorNube(TipoErrorNube.CLAVE, detalle = "sin clave")
            gestor.contador.pausadoHasta(p.id)?.let { throw ErrorNube(TipoErrorNube.LIMITE, esperaS = (it - System.currentTimeMillis()) / 1000) }
            gestor.contador.esperarTurno(p.id, p.limites.peticionesMin)
            try {
                val r = ApisLlm.generar(p, c, modelo, pet)
                gestor.contador.registrar(p.id, 1, 0, r.tokens.takeIf { it > 0 } ?: estimarTokens(pet, r))
                return RespuestaNube(r, p, modelo)
            } catch (e: ErrorNube) {
                gestor.contador.registrar(p.id, 1, 0, 0)
                val espera = e.esperaS ?: 0
                when {
                    e.tipo == TipoErrorNube.LIMITE && espera <= MAX_ESPERA_S && fallos < 3 -> { fallos++; delay((espera.coerceAtLeast(2)) * 1000) }
                    e.tipo == TipoErrorNube.LIMITE -> {
                        gestor.contador.pausar(p.id, System.currentTimeMillis() + (if (espera > 0) espera else 600) * 1000)
                        throw e
                    }
                    (e.tipo == TipoErrorNube.RED || e.tipo == TipoErrorNube.SERVIDOR) && fallos < 2 -> { fallos++; delay(2_000L shl fallos) }
                    else -> throw e
                }
            }
        }
    }

    /** Si el proveedor no informa de los tokens, se estiman por caracteres (para el contador de cupo). */
    private fun estimarTokens(pet: PeticionLlm, r: RespuestaLlm): Long =
        ((pet.sistema.length + pet.usuario.length + r.texto.length) / 4).toLong()

    private companion object {
        /** Límites por minuto: se espera en el sitio si piden ≤ 60 s; si piden más, se pasa al siguiente proveedor. */
        const val MAX_ESPERA_S = 60L
    }
}
