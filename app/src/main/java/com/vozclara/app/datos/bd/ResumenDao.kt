package com.vozclara.app.datos.bd

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface ResumenDao {
    @Insert
    suspend fun insertar(r: Resumen): Long

    @Query("SELECT * FROM resumen WHERE id = :id")
    suspend fun obtener(id: Long): Resumen?

    @Query("SELECT * FROM resumen WHERE audioId = :audioId ORDER BY lote DESC, id ASC")
    fun observarDe(audioId: Long): Flow<List<Resumen>>

    @Query("UPDATE resumen SET trabajoId = :trabajoId WHERE id = :id")
    suspend fun ponerTrabajo(id: Long, trabajoId: String)

    /** Texto parcial mientras se genera (solo si sigue en curso). */
    @Query("UPDATE resumen SET contenidoMd = :md WHERE id = :id AND estado = 'EN_CURSO'")
    suspend fun avance(id: Long, md: String)

    @Query("UPDATE resumen SET contenidoMd = :md, estado = 'HECHO', error = NULL, motor = :motor, modelo = :modelo, duracionProcesoMs = :ms WHERE id = :id")
    suspend fun terminar(id: Long, md: String, motor: String, modelo: String, ms: Long)

    @Query("UPDATE resumen SET estado = :estado, error = :error WHERE id = :id")
    suspend fun fallar(id: Long, estado: String, error: String?)


    @Query("UPDATE resumen SET contenidoMd = :md, editado = 1 WHERE id = :id")
    suspend fun editar(id: Long, md: String)

    @Query("DELETE FROM resumen WHERE id = :id")
    suspend fun borrar(id: Long)

    @Query("DELETE FROM resumen WHERE lote = :lote")
    suspend fun borrarLote(lote: Long)

    /** Al arrancar: los que quedaron «en curso» sin trabajo vivo pasan a error. */
    @Query("UPDATE resumen SET estado = 'ERROR', error = :motivo WHERE estado = 'EN_CURSO' AND (trabajoId IS NULL OR trabajoId NOT IN (:vivos))")
    suspend fun marcarInterrumpidos(vivos: List<String>, motivo: String)
}
