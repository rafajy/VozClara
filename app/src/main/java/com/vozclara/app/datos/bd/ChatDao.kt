package com.vozclara.app.datos.bd

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface ChatDao {
    @Insert
    suspend fun insertar(m: MensajeChat): Long

    @Query("SELECT * FROM mensaje_chat WHERE audioId = :audioId ORDER BY id ASC")
    fun observar(audioId: Long): Flow<List<MensajeChat>>

    @Query("SELECT * FROM mensaje_chat WHERE audioId = :audioId ORDER BY id ASC")
    suspend fun de(audioId: Long): List<MensajeChat>

    @Query("UPDATE mensaje_chat SET texto = :texto WHERE id = :id AND estado = 'EN_CURSO'")
    suspend fun avance(id: Long, texto: String)

    @Query("UPDATE mensaje_chat SET texto = :texto, estado = 'HECHO', error = NULL, motor = :motor, modelo = :modelo WHERE id = :id")
    suspend fun terminar(id: Long, texto: String, motor: String, modelo: String)

    @Query("UPDATE mensaje_chat SET estado = 'ERROR', error = :error WHERE id = :id")
    suspend fun fallar(id: Long, error: String)

    @Query("DELETE FROM mensaje_chat WHERE id = :id")
    suspend fun borrar(id: Long)

    @Query("DELETE FROM mensaje_chat WHERE audioId = :audioId")
    suspend fun vaciar(audioId: Long)

    /** Al arrancar: respuestas que quedaron a medias (la app se cerró) pasan a error. */
    @Query("UPDATE mensaje_chat SET estado = 'ERROR', error = :motivo WHERE estado = 'EN_CURSO'")
    suspend fun marcarInterrumpidos(motivo: String)
}
