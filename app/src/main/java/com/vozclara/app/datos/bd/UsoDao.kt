package com.vozclara.app.datos.bd

import androidx.room.Dao
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface UsoDao {
    @Query("INSERT OR IGNORE INTO uso_proveedor (proveedor, dia, peticiones, audioMs, tokens, agotado) VALUES (:proveedor, :dia, 0, 0, 0, 0)")
    suspend fun asegurar(proveedor: String, dia: String)

    @Query("UPDATE uso_proveedor SET peticiones = peticiones + :peticiones, audioMs = audioMs + :audioMs, tokens = tokens + :tokens WHERE proveedor = :proveedor AND dia = :dia")
    suspend fun sumar(proveedor: String, dia: String, peticiones: Int, audioMs: Long, tokens: Long)

    @Query("UPDATE uso_proveedor SET agotado = :agotado WHERE proveedor = :proveedor AND dia = :dia")
    suspend fun marcarAgotado(proveedor: String, dia: String, agotado: Boolean)

    @Query("SELECT * FROM uso_proveedor WHERE dia LIKE :prefijo || '%'")
    fun observarDesde(prefijo: String): Flow<List<UsoProveedor>>

    @Query("SELECT * FROM uso_proveedor WHERE dia LIKE :prefijo || '%'")
    suspend fun leerDesde(prefijo: String): List<UsoProveedor>

    /** Uso de toda la vida (para el saldo estimado de los de crédito). */
    @Query("SELECT COALESCE(SUM(peticiones), 0) AS peticiones, COALESCE(SUM(audioMs), 0) AS audioMs, COALESCE(SUM(tokens), 0) AS tokens FROM uso_proveedor WHERE proveedor = :proveedor")
    suspend fun total(proveedor: String): SumaUso

    @Query("SELECT proveedor, COALESCE(SUM(audioMs), 0) AS audioMs FROM uso_proveedor GROUP BY proveedor")
    fun observarTotales(): Flow<List<TotalProveedor>>
}

data class TotalProveedor(val proveedor: String, val audioMs: Long)
