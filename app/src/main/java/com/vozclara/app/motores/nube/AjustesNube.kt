package com.vozclara.app.motores.nube

import kotlinx.serialization.Serializable

/** Ajustes de la nube (DataStore, JSON). Las claves van aparte, cifradas ([AlmacenClaves]). */
@Serializable
data class AjustesNube(
    /** «Solo servicios gratuitos» (activado por defecto): los DE PAGO no se usan. */
    val soloGratis: Boolean = true,
    /** Modo solo local: ninguna petición a la nube (salvo descargas de modelos que pida el usuario). */
    val soloLocal: Boolean = false,
    /** Modelo elegido por proveedor (id → modelo); si falta, el primero de `proveedores.json`. */
    val modelos: Map<String, String> = emptyMap(),
    /** Orden de preferencia (Avanzado); se respeta dentro de cada tipo. Los que no aparecen van detrás, en el orden del catálogo. */
    val orden: List<String> = emptyList(),
    /** Avanzado: proveedor exacto para «Nube» (null = el primero disponible). */
    val proveedor: String? = null,
    /** Proveedores que entrenan con los datos cuyo aviso de privacidad ya se aceptó. */
    val avisosAceptados: Set<String> = emptySet(),
)
