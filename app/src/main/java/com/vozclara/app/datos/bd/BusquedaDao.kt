package com.vozclara.app.datos.bd

import androidx.room.Dao
import androidx.room.Query

/** Fila de una coincidencia en una frase de la transcripción activa. */
data class FilaSegmento(val audioId: Long, val inicioMs: Long, val texto: String)

/** Fila de una coincidencia en un resumen terminado. */
data class FilaResumen(val audioId: Long, val resumenId: Long, val tipo: String, val contenidoMd: String)

/** Fila de un marcador o nota con texto. */
data class FilaMarcador(val audioId: Long, val tiempoMs: Long, val nota: String)

/**
 * Búsqueda global (E §9.2) con los índices FTS4 (unicode61: sin acentos ni mayúsculas). [consulta] ya viene preparada
 * por `LogicaBusqueda.consulta` (términos con `*`). Solo audios fuera de la papelera.
 */
@Dao
interface BusquedaDao {
    @Query(
        """SELECT a.* FROM audio a JOIN audio_fts f ON f.docid = a.id
           WHERE audio_fts MATCH :consulta AND a.enPapelera = 0 ORDER BY a.creadoEn DESC LIMIT :max"""
    )
    suspend fun audios(consulta: String, max: Int = 100): List<Audio>

    @Query(
        """SELECT t.audioId AS audioId, s.inicioMs AS inicioMs, s.texto AS texto
           FROM segmento s JOIN segmento_fts f ON f.docid = s.id
           JOIN transcripcion t ON t.id = s.transcripcionId JOIN audio a ON a.id = t.audioId
           WHERE segmento_fts MATCH :consulta AND t.activa = 1 AND a.enPapelera = 0
           ORDER BY a.creadoEn DESC, s.inicioMs ASC LIMIT :max"""
    )
    suspend fun segmentos(consulta: String, max: Int = 400): List<FilaSegmento>

    @Query(
        """SELECT r.audioId AS audioId, r.id AS resumenId, r.tipo AS tipo, r.contenidoMd AS contenidoMd
           FROM resumen r JOIN resumen_fts f ON f.docid = r.id JOIN audio a ON a.id = r.audioId
           WHERE resumen_fts MATCH :consulta AND r.estado = 'HECHO' AND a.enPapelera = 0
           ORDER BY r.creadoEn DESC LIMIT :max"""
    )
    suspend fun resumenes(consulta: String, max: Int = 100): List<FilaResumen>

    /** Marcadores y notas (pocos: se filtran sin acentos en Kotlin). */
    @Query(
        """SELECT m.audioId AS audioId, m.tiempoMs AS tiempoMs, m.nota AS nota FROM marcador m JOIN audio a ON a.id = m.audioId
           WHERE m.nota != '' AND a.enPapelera = 0"""
    )
    suspend fun marcadores(): List<FilaMarcador>

    @Query("SELECT * FROM audio WHERE id IN (:ids)")
    suspend fun audiosPorId(ids: List<Long>): List<Audio>
}
