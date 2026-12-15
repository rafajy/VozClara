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

    @Insert
    suspend fun insertarHablante(h: Hablante): Long

    @Query("UPDATE transcripcion SET conHablantes = 1 WHERE id = :id")
    suspend fun marcarConHablantes(id: Long)

    /**
     * Sustituye los segmentos de [id] por los mismos con hablante (los de la vista previa se guardaron sin él).
     * [segmentos] lleva en `hablanteId` el índice en [hablantes]; aquí se cambia por el id real.
     */
    @Transaction
    suspend fun ponerHablantes(id: Long, hablantes: List<Hablante>, segmentos: List<Segmento>) {
        borrarSegmentos(id)
        borrarHablantes(id)
        val ids = hablantes.map { insertarHablante(it.copy(transcripcionId = id)) }
        insertarSegmentos(segmentos.map { s -> s.copy(id = 0, transcripcionId = id, hablanteId = s.hablanteId?.let { ids.getOrNull(it.toInt()) }) })
        marcarConHablantes(id)
    }

    @Query("DELETE FROM hablante WHERE transcripcionId = :id")
    suspend fun borrarHablantes(id: Long)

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
interface HablanteDao {
    @Insert
    suspend fun insertar(h: Hablante): Long

    @Query("SELECT * FROM hablante WHERE transcripcionId = :id ORDER BY orden, id")
    fun observar(id: Long): Flow<List<Hablante>>

    @Query("SELECT * FROM hablante WHERE transcripcionId = :id ORDER BY orden, id")
    suspend fun deTranscripcion(id: Long): List<Hablante>

    @Query("UPDATE hablante SET nombre = :nombre WHERE id = :id")
    suspend fun renombrar(id: Long, nombre: String)

    @Query("UPDATE hablante SET vozConocidaId = :vozId, nombre = :nombre WHERE id = :id")
    suspend fun asociarVoz(id: Long, vozId: Long, nombre: String)

    @Insert
    suspend fun insertarVoz(v: VozConocida): Long

    @Query("SELECT * FROM voz_conocida ORDER BY nombre COLLATE NOCASE")
    fun observarVoces(): Flow<List<VozConocida>>

    @Query("SELECT * FROM voz_conocida")
    suspend fun voces(): List<VozConocida>

    @Query("DELETE FROM voz_conocida WHERE id = :id")
    suspend fun borrarVozSolo(id: Long)

    @Query("UPDATE hablante SET vozConocidaId = NULL WHERE vozConocidaId = :id")
    suspend fun olvidarVoz(id: Long)

    /** Borra una voz conocida (los hablantes que la usaban conservan el nombre). */
    @Transaction
    suspend fun borrarVoz(id: Long) { olvidarVoz(id); borrarVozSolo(id) }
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

    /** Último trabajo de cualquiera de esos tipos para un audio. */
    @Query("SELECT * FROM trabajo WHERE audioId = :audioId AND tipo IN (:tipos) ORDER BY creadoEn DESC LIMIT 1")
    fun observarUltimoDe(audioId: Long, tipos: List<String>): Flow<Trabajo?>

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
