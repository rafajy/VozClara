package com.vozclara.app.datos.bd

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface TratamientoDao {
    @Query("SELECT * FROM operacion_tratamiento WHERE audioId = :audioId ORDER BY orden")
    fun observarOperaciones(audioId: Long): Flow<List<OperacionTratamiento>>

    @Query("SELECT * FROM operacion_tratamiento WHERE audioId = :audioId AND activa = 1 ORDER BY orden")
    suspend fun activas(audioId: Long): List<OperacionTratamiento>

    @Query("SELECT COALESCE(MAX(orden), -1) FROM operacion_tratamiento WHERE audioId = :audioId")
    suspend fun ultimoOrden(audioId: Long): Int

    @Insert
    suspend fun insertar(op: OperacionTratamiento): Long

    @Insert
    suspend fun insertar(ops: List<OperacionTratamiento>): List<Long>

    @Update
    suspend fun actualizar(op: OperacionTratamiento)

    @Query("UPDATE operacion_tratamiento SET quitadosJson = :json WHERE id = :id")
    suspend fun guardarQuitados(id: Long, json: String)

    @Query("DELETE FROM operacion_tratamiento WHERE id IN (:ids)")
    suspend fun borrar(ids: List<Long>)

    @Query("DELETE FROM operacion_tratamiento WHERE audioId = :audioId")
    suspend fun borrarTodas(audioId: Long)

    @Query("SELECT * FROM version_tratada WHERE audioId = :audioId ORDER BY creadaEn DESC LIMIT 1")
    fun observarVersion(audioId: Long): Flow<VersionTratada?>

    @Query("SELECT * FROM version_tratada WHERE audioId = :audioId ORDER BY creadaEn DESC LIMIT 1")
    suspend fun version(audioId: Long): VersionTratada?

    @Query("SELECT * FROM version_tratada WHERE audioId = :audioId")
    suspend fun versiones(audioId: Long): List<VersionTratada>

    @Query("DELETE FROM version_tratada WHERE audioId = :audioId")
    suspend fun borrarVersiones(audioId: Long)

    @Insert
    suspend fun insertarVersion(v: VersionTratada): Long

    /** Guarda [v] solo si la firma de la cadena activa sigue siendo la suya (en la misma transacción). */
    @Transaction
    suspend fun sustituirSiVigente(v: VersionTratada, firmaActual: suspend () -> String): Boolean {
        if (firmaActual() != v.firmaCadena) return false
        sustituirVersion(v)
        return true
    }

    /** Deja [v] como única versión tratada del audio. */
    @Transaction
    suspend fun sustituirVersion(v: VersionTratada) {
        borrarVersiones(v.audioId)
        insertarVersion(v)
    }
}
