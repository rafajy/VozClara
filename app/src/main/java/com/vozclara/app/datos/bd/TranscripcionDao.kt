package com.vozclara.app.datos.bd

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface TranscripcionDao {
    @Insert
    suspend fun insertar(t: Transcripcion): Long

    @Insert
    suspend fun insertarSegmentos(s: List<Segmento>)

    @Query("SELECT * FROM transcripcion WHERE id = :id")
    suspend fun obtener(id: Long): Transcripcion?

    /** Transcripción activa (la que se muestra en Texto) de un audio. */
    @Query("SELECT * FROM transcripcion WHERE audioId = :audioId AND activa = 1 ORDER BY creadaEn DESC LIMIT 1")
    fun observarActiva(audioId: Long): Flow<Transcripcion?>

    @Query("SELECT * FROM segmento WHERE transcripcionId = :id ORDER BY inicioMs, id")
    fun observarSegmentos(id: Long): Flow<List<Segmento>>

    @Query("SELECT * FROM segmento WHERE transcripcionId = :id ORDER BY inicioMs, id")
    suspend fun segmentos(id: Long): List<Segmento>

    @Query("UPDATE transcripcion SET motor = :motor, modelo = :modelo WHERE id = :id")
    suspend fun cambiarMotor(id: Long, motor: String, modelo: String)

    @Query("DELETE FROM segmento WHERE transcripcionId = :id")
    suspend fun borrarSegmentos(id: Long)

    @Query("DELETE FROM transcripcion WHERE id = :id")
    suspend fun borrar(id: Long)

    /** Borra transcripciones a medias (cierre del proceso durante el trabajo). */
    @Query("DELETE FROM transcripcion WHERE enCurso = 1 AND id NOT IN (SELECT resultadoId FROM trabajo WHERE resultadoId IS NOT NULL AND estado IN ('EN_COLA','EN_CURSO'))")
    suspend fun borrarHuerfanas()

    @Query("UPDATE transcripcion SET activa = 0 WHERE audioId = :audioId")
    suspend fun desactivarTodas(audioId: Long)

    @Query("UPDATE transcripcion SET activa = 1, enCurso = 0, duracionProcesoMs = :duracionMs WHERE id = :id")
    suspend fun marcarTerminada(id: Long, duracionMs: Long)

    /** Deja como activa la nueva transcripción (las anteriores quedan como versiones). */
    @Transaction
    suspend fun activar(id: Long, audioId: Long, duracionMs: Long) {
        desactivarTodas(audioId)
        marcarTerminada(id, duracionMs)
    }
}

@Dao
interface TrabajoDao {
    @Upsert
    suspend fun guardar(t: Trabajo)

    @Query("SELECT * FROM trabajo WHERE id = :id")
    suspend fun obtener(id: String): Trabajo?

    @Query("SELECT * FROM trabajo WHERE id = :id")
    fun observar(id: String): Flow<Trabajo?>

    @Query("SELECT * FROM trabajo ORDER BY creadoEn DESC LIMIT 100")
    fun observarTodos(): Flow<List<Trabajo>>

    @Query("SELECT * FROM trabajo WHERE estado IN ('EN_COLA','EN_CURSO') ORDER BY creadoEn")
    fun observarActivos(): Flow<List<Trabajo>>

    /** Último trabajo de un tipo para un audio (activo o terminado). */
    @Query("SELECT * FROM trabajo WHERE audioId = :audioId AND tipo = :tipo ORDER BY creadoEn DESC LIMIT 1")
    fun observarUltimo(audioId: Long, tipo: String): Flow<Trabajo?>

    @Query("UPDATE trabajo SET estado = :estado, progreso = :progreso, etapa = :etapa, restanteS = :restanteS, actualizadoEn = :ahora WHERE id = :id")
    suspend fun actualizar(id: String, estado: String, progreso: Float, etapa: String, restanteS: Long?, ahora: Long = System.currentTimeMillis())

    @Query("UPDATE trabajo SET estado = :estado, error = :error, resultadoId = COALESCE(:resultadoId, resultadoId), actualizadoEn = :ahora WHERE id = :id")
    suspend fun terminar(id: String, estado: String, error: String?, resultadoId: Long?, ahora: Long = System.currentTimeMillis())

    @Query("UPDATE trabajo SET resultadoId = :resultadoId WHERE id = :id")
    suspend fun ponerResultado(id: String, resultadoId: Long)

    /** Trabajos que quedaron «en curso» tras un cierre del proceso. */
    @Query("UPDATE trabajo SET estado = 'ERROR', error = :motivo WHERE estado IN ('EN_COLA','EN_CURSO') AND id NOT IN (:vivos)")
    suspend fun marcarInterrumpidos(vivos: List<String>, motivo: String)

    @Query("DELETE FROM trabajo WHERE estado NOT IN ('EN_COLA','EN_CURSO')")
    suspend fun limpiarTerminados()
}
