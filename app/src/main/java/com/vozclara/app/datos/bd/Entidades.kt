package com.vozclara.app.datos.bd

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Fts4
import androidx.room.Index
import androidx.room.PrimaryKey

/** Origen de un audio. */
enum class OrigenAudio { GRABADO, IMPORTADO, COMPARTIDO }

/**
 * Audio guardado por la app (ver docs/02_ARQUITECTURA.md › Datos).
 * El resto de entidades (marcadores, transcripciones, hablantes…) se añaden en sus fases con migraciones.
 */
@Entity(tableName = "audio")
data class Audio(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val nombre: String,
    val rutaOriginal: String,
    val duracionMs: Long = 0,
    val formato: String = "",
    val frecuencia: Int = 0,
    val canales: Int = 0,
    val tamanoBytes: Long = 0,
    val creadoEn: Long = System.currentTimeMillis(),
    val origen: OrigenAudio = OrigenAudio.IMPORTADO,
    val favorito: Boolean = false,
    val enPapelera: Boolean = false,
    val borradoEn: Long? = null,
    val seleccionInicioMs: Long? = null,
    val seleccionFinMs: Long? = null,
    val cabezalMs: Long = 0,
    @ColumnInfo(defaultValue = "") val notas: String = "",
)

/** Índice de texto completo de nombres y notas de audio (búsqueda en Gestión y búsqueda global). */
@Fts4(contentEntity = Audio::class)
@Entity(tableName = "audio_fts")
data class AudioFts(
    val nombre: String,
    val notas: String,
)

/** Marca de tiempo puesta durante la grabación (botón «Marcar»; en Avanzado con nota). */
@Entity(
    tableName = "marcador",
    foreignKeys = [ForeignKey(entity = Audio::class, parentColumns = ["id"], childColumns = ["audioId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("audioId")],
)
data class Marcador(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val audioId: Long,
    val tiempoMs: Long,
    val nota: String = "",
)
