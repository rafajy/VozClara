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

    /** Grabaciones desde [desde] (para el número `{n}` del nombre automático). */
    @Query("SELECT COUNT(*) FROM audio WHERE creadoEn >= :desde AND origen = :origen")
    suspend fun contarGrabadosDesde(desde: Long, origen: OrigenAudio): Int

    @Query("SELECT * FROM audio")
    suspend fun todos(): List<Audio>

    @Insert
    suspend fun insertar(audio: Audio): Long

    @Update
    suspend fun actualizar(audio: Audio)

    @Query("UPDATE audio SET nombre = :nombre WHERE id = :id")
    suspend fun renombrar(id: Long, nombre: String)

    @Query("UPDATE audio SET rutaOriginal = :ruta WHERE id = :id")
    suspend fun cambiarRuta(id: Long, ruta: String)

    @Query("DELETE FROM audio WHERE id = :id")
    suspend fun borrarDefinitivo(id: Long)

    @Query("SELECT * FROM audio WHERE id = :id")
    fun observar(id: Long): Flow<Audio?>

    /** Selección y cabezal del editor de onda (en la línea de tiempo del original). */
    @Query("UPDATE audio SET seleccionInicioMs = :inicio, seleccionFinMs = :fin WHERE id = :id")
    suspend fun guardarSeleccion(id: Long, inicio: Long?, fin: Long?)

    @Query("UPDATE audio SET cabezalMs = :ms WHERE id = :id")
    suspend fun guardarCabezal(id: Long, ms: Long)
}

@Dao
interface MarcadorDao {
    @Insert
    suspend fun insertar(marcadores: List<Marcador>)

    @Query("SELECT * FROM marcador WHERE audioId = :audioId ORDER BY tiempoMs")
    fun observar(audioId: Long): Flow<List<Marcador>>

    @Insert
    suspend fun insertar(m: Marcador): Long

    @androidx.room.Update
    suspend fun actualizar(m: Marcador)

    @androidx.room.Delete
    suspend fun borrar(m: Marcador)

    @Query("SELECT * FROM marcador WHERE audioId = :audioId ORDER BY tiempoMs")
    suspend fun de(audioId: Long): List<Marcador>
}
