package com.vozclara.app.datos.bd

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface AudioDao {
    @Query("SELECT * FROM audio WHERE enPapelera = 0 ORDER BY creadoEn DESC")
    fun observarTodos(): Flow<List<Audio>>

    @Query("SELECT * FROM audio WHERE enPapelera = 0 ORDER BY creadoEn DESC LIMIT :limite")
    fun observarRecientes(limite: Int): Flow<List<Audio>>

    @Query("SELECT * FROM audio WHERE id = :id")
    suspend fun obtener(id: Long): Audio?

    @Insert
    suspend fun insertar(audio: Audio): Long

    @Update
    suspend fun actualizar(audio: Audio)
}
