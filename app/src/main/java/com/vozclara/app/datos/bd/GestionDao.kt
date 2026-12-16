package com.vozclara.app.datos.bd

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/**
 * Consultas de Gestión de audios: estados derivados, papelera, favoritos y etiquetas.
 * Los estados derivados se calculan en SQL; cada fase que añada su tabla (VersionTratada, Transcripcion, Resumen)
 * sumará su `EXISTS (…)` con OR al valor simulado.
 */
@Dao
interface GestionDao {
    @Query("$SELECT_CON_ESTADO WHERE a.enPapelera = 0 ORDER BY a.creadoEn DESC")
    fun observarConEstado(): Flow<List<AudioConEstado>>

    @Query("$SELECT_CON_ESTADO WHERE a.enPapelera = 0 ORDER BY a.creadoEn DESC LIMIT :limite")
    fun observarRecientesConEstado(limite: Int): Flow<List<AudioConEstado>>

    @Query("$SELECT_CON_ESTADO WHERE a.id = :id")
    fun observarConEstado(id: Long): Flow<AudioConEstado?>

    @Query("SELECT * FROM audio WHERE enPapelera = 1 ORDER BY borradoEn DESC")
    fun observarPapelera(): Flow<List<Audio>>

    @Query("SELECT * FROM audio WHERE id IN (:ids)")
    suspend fun obtenerVarios(ids: List<Long>): List<Audio>

    @Query("SELECT * FROM audio WHERE enPapelera = 0 ORDER BY creadoEn DESC LIMIT :limite")
    suspend fun recientes(limite: Int): List<Audio>

    @Query("SELECT * FROM audio WHERE enPapelera = 1")
    suspend fun enPapelera(): List<Audio>

    @Query("SELECT * FROM audio WHERE enPapelera = 1 AND borradoEn < :limite")
    suspend fun caducadosEnPapelera(limite: Long): List<Audio>

    @Query("UPDATE audio SET enPapelera = 1, borradoEn = :ahora WHERE id IN (:ids)")
    suspend fun moverAPapelera(ids: List<Long>, ahora: Long)

    @Query("UPDATE audio SET enPapelera = 0, borradoEn = NULL WHERE id IN (:ids)")
    suspend fun restaurar(ids: List<Long>)

    @Query("UPDATE audio SET favorito = :valor WHERE id IN (:ids)")
    suspend fun cambiarFavorito(ids: List<Long>, valor: Boolean)

    @Query("DELETE FROM audio WHERE id IN (:ids)")
    suspend fun borrarDefinitivo(ids: List<Long>)

    // ── Etiquetas ──
    @Query("SELECT * FROM etiqueta ORDER BY nombre COLLATE NOCASE")
    fun observarEtiquetas(): Flow<List<Etiqueta>>

    @Query("SELECT * FROM audio_etiqueta")
    fun observarRelaciones(): Flow<List<AudioEtiqueta>>

    @Query("SELECT * FROM etiqueta WHERE nombre = :nombre COLLATE NOCASE LIMIT 1")
    suspend fun etiquetaPorNombre(nombre: String): Etiqueta?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertarEtiqueta(e: Etiqueta): Long

    @Query("DELETE FROM etiqueta WHERE id = :id")
    suspend fun borrarEtiqueta(id: Long)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun asignar(relaciones: List<AudioEtiqueta>)

    @Query("DELETE FROM audio_etiqueta WHERE etiquetaId = :etiquetaId AND audioId IN (:ids)")
    suspend fun quitar(etiquetaId: Long, ids: List<Long>)

    @Query("SELECT * FROM marcador WHERE audioId = :audioId")
    suspend fun marcadoresDe(audioId: Long): List<Marcador>

    @Query("SELECT etiquetaId FROM audio_etiqueta WHERE audioId = :audioId")
    suspend fun etiquetasDe(audioId: Long): List<Long>

    // ── Estados simulados (Laboratorio, solo depuración) ──
    @Upsert
    suspend fun guardarSimulado(estados: List<EstadoSimulado>)

    @Query("DELETE FROM estado_simulado")
    suspend fun borrarSimulados()

    companion object {
        const val SELECT_CON_ESTADO = "SELECT a.*, " +
            "(COALESCE(e.tratado, 0) OR EXISTS (SELECT 1 FROM version_tratada v WHERE v.audioId = a.id)) AS tratado, " +
            "(COALESCE(e.transcrito, 0) OR EXISTS (SELECT 1 FROM transcripcion t WHERE t.audioId = a.id " +
            "AND t.activa = 1 AND t.tipo = 'COMPLETA')) AS transcrito, " +
            "(COALESCE(e.conHablantes, 0) OR EXISTS (SELECT 1 FROM transcripcion t WHERE t.audioId = a.id " +
            "AND t.activa = 1 AND t.conHablantes = 1)) AS conHablantes, " +
            "(COALESCE(e.resumido, 0) OR EXISTS (SELECT 1 FROM resumen r WHERE r.audioId = a.id AND r.estado = 'HECHO')) AS resumido " +
            "FROM audio a LEFT JOIN estado_simulado e ON e.audioId = a.id"
    }
}
