package com.vozclara.app.motores.nube

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject
import javax.inject.Singleton

/** Punto de acceso a la nube: catálogo, claves cifradas, contador de uso y «Probar conexión». */
@Singleton
class GestorNube @Inject constructor(
    @ApplicationContext private val contexto: Context,
    val claves: AlmacenClaves,
    val contador: ContadorUso,
) {
    val catalogo: CatalogoNube by lazy { CatalogoProveedores.leer(contexto) }

    fun proveedor(id: String): Proveedor? = catalogo.proveedor(id)

    /** Credenciales completas del proveedor (null si falta la clave o, en Cloudflare, el ID de cuenta). */
    fun credenciales(p: Proveedor): Credenciales? {
        val clave = claves.leer(p.id)?.takeIf { it.isNotBlank() } ?: return null
        val cuenta = if (p.necesitaCuenta) claves.leer(AlmacenClaves.nombreCuenta(p.id))?.takeIf { it.isNotBlank() } ?: return null else null
        return Credenciales(clave, cuenta)
    }

    /** Proveedores con credenciales completas, según los nombres guardados en el almacén. */
    fun configurados(guardadas: Set<String>): Set<String> = catalogo.transcripcion.filter { p ->
        p.id in guardadas && (!p.necesitaCuenta || AlmacenClaves.nombreCuenta(p.id) in guardadas)
    }.map { it.id }.toSet()

    fun usos(): Flow<Map<String, EstadoUso>> = contador.observar()

    /** Comprueba la clave con una petición barata. Devuelve null si va bien o el error. */
    suspend fun probar(p: Proveedor, c: Credenciales): ErrorNube? = try {
        ApisNube.probar(p, c); null
    } catch (e: ErrorNube) {
        e
    }

    fun modelo(p: Proveedor, a: AjustesNube): String = a.modelos[p.id]?.takeIf { it.isNotBlank() } ?: p.modelos.first()
}
