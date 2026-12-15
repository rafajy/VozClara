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

/** Etiqueta definida por el usuario (Gestión › etiquetas). */
@Entity(tableName = "etiqueta", indices = [Index(value = ["nombre"], unique = true)])
data class Etiqueta(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val nombre: String,
)

/** Relación N:M entre audios y etiquetas. */
@Entity(
    tableName = "audio_etiqueta",
    primaryKeys = ["audioId", "etiquetaId"],
    foreignKeys = [
        ForeignKey(entity = Audio::class, parentColumns = ["id"], childColumns = ["audioId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = Etiqueta::class, parentColumns = ["id"], childColumns = ["etiquetaId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("etiquetaId")],
)
data class AudioEtiqueta(val audioId: Long, val etiquetaId: Long)

/**
 * Estados simulados (solo los escribe Laboratorio en builds de depuración) para probar los filtros de Gestión
 * antes de que existan tratamientos, transcripciones y resúmenes reales. Los estados derivados combinan
 * estos valores con las tablas reales (que se añaden en sus fases) mediante OR.
 */
@Entity(
    tableName = "estado_simulado",
    foreignKeys = [ForeignKey(entity = Audio::class, parentColumns = ["id"], childColumns = ["audioId"], onDelete = ForeignKey.CASCADE)],
)
data class EstadoSimulado(
    @PrimaryKey val audioId: Long,
    val tratado: Boolean = false,
    val transcrito: Boolean = false,
    val conHablantes: Boolean = false,
    val resumido: Boolean = false,
)

/** Audio con sus estados derivados (docs/02_ARQUITECTURA.md › Datos › Estados derivados para Gestión). */
data class AudioConEstado(
    @androidx.room.Embedded val audio: Audio,
    val tratado: Boolean,
    val transcrito: Boolean,
    val conHablantes: Boolean,
    val resumido: Boolean,
)
