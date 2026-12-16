package com.vozclara.app.datos.bd

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Fts4
import androidx.room.FtsOptions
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

/**
 * Índices de texto completo (búsqueda global, fase 13). Tokenizador unicode61: sin mayúsculas ni acentos («cancion»
 * encuentra «Canción»).
 */
/** Índice de texto completo de nombres y notas de audio (búsqueda en Gestión y búsqueda global). */
@Fts4(contentEntity = Audio::class, tokenizer = FtsOptions.TOKENIZER_UNICODE61)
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

// ── Transcripciones (fase 05) ──

/** Una transcripción de un audio. Mientras se está haciendo, `activa = false` y `enCurso = true`. */
@Entity(
    tableName = "transcripcion",
    foreignKeys = [ForeignKey(entity = Audio::class, parentColumns = ["id"], childColumns = ["audioId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("audioId")],
)
data class Transcripcion(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val audioId: Long,
    /** Motor que la hizo: `whisper_local`, o el id del proveedor de nube. */
    val motor: String,
    /** Modelo concreto (p. ej. `ggml-large-v3-turbo-q5_0`). */
    val modelo: String,
    /** ORIGINAL o TRATADO. */
    val fuente: String = FUENTE_ORIGINAL,
    /** VIVO o COMPLETA. */
    val tipo: String = TIPO_COMPLETA,
    val conHablantes: Boolean = false,
    val creadaEn: Long = System.currentTimeMillis(),
    val duracionProcesoMs: Long = 0,
    val activa: Boolean = false,
    val enCurso: Boolean = true,
    /** Si solo se transcribió un fragmento, sus límites en el audio original. */
    val fragmentoInicioMs: Long? = null,
    val fragmentoFinMs: Long? = null,
    /** Opciones usadas (JSON), para el resumen técnico y repetir con los mismos ajustes. */
    val opcionesJson: String = "",
) {
    companion object {
        const val FUENTE_ORIGINAL = "ORIGINAL"
        const val FUENTE_TRATADO = "TRATADO"
        const val TIPO_COMPLETA = "COMPLETA"
        const val TIPO_VIVO = "VIVO"
    }
}

/** Un segmento de texto con sus tiempos. `palabrasJson` = lista de {t, i, f, p} (texto, inicio, fin, probabilidad). */
@Entity(
    tableName = "segmento",
    foreignKeys = [ForeignKey(entity = Transcripcion::class, parentColumns = ["id"], childColumns = ["transcripcionId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("transcripcionId")],
)
data class Segmento(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val transcripcionId: Long,
    val inicioMs: Long,
    val finMs: Long,
    val texto: String,
    val hablanteId: Long? = null,
    val confianza: Float = 1f,
    val palabrasJson: String = "[]",
)

/** Índice de texto completo de los segmentos (búsqueda global, fase 13). */
@Fts4(contentEntity = Segmento::class, tokenizer = FtsOptions.TOKENIZER_UNICODE61)
@Entity(tableName = "segmento_fts")
data class SegmentoFts(val texto: String)

/** Estado de un trabajo largo (WorkManager) que la interfaz observa. */
@Entity(
    tableName = "trabajo",
    foreignKeys = [ForeignKey(entity = Audio::class, parentColumns = ["id"], childColumns = ["audioId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("audioId")],
)
data class Trabajo(
    /** UUID del trabajo de WorkManager. */
    @PrimaryKey val id: String,
    /** TRANSCRIBIR (y en otras fases TRATAR, HABLANTES, RESUMIR…). */
    val tipo: String,
    val audioId: Long,
    /** EN_COLA, EN_CURSO, HECHO, ERROR o CANCELADO. */
    val estado: String = EN_COLA,
    val progreso: Float = 0f,
    /** Etapa visible («Preparando audio», «Cargando modelo», «Transcribiendo»…). */
    val etapa: String = "",
    val error: String? = null,
    /** Id del resultado (p. ej. la transcripción) cuando existe. */
    val resultadoId: Long? = null,
    /** Segundos estimados que faltan (null = aún no se sabe). */
    val restanteS: Long? = null,
    val creadoEn: Long = System.currentTimeMillis(),
    val actualizadoEn: Long = System.currentTimeMillis(),
) {
    val activo: Boolean get() = estado == EN_COLA || estado == EN_CURSO

    companion object {
        const val TIPO_TRANSCRIBIR = "TRANSCRIBIR"
        /** Reconocer hablantes sobre una transcripción ya hecha (fase 08). */
        const val TIPO_HABLANTES = "HABLANTES"
        /** Generar la versión tratada (fase 10). */
        const val TIPO_TRATAR = "TRATAR"
        /** Generar un resumen (fase 12). */
        const val TIPO_RESUMIR = "RESUMIR"
        const val EN_COLA = "EN_COLA"
        const val EN_CURSO = "EN_CURSO"
        const val HECHO = "HECHO"
        const val ERROR = "ERROR"
        const val CANCELADO = "CANCELADO"
    }
}

// ── Hablantes (fase 08) ──

/**
 * Hablante de una transcripción. [etiqueta]: «H1», «H2»… (o la del proveedor de nube); [nombre]: el que ve el
 * usuario («Hablante 1», o el de la voz conocida). [orden] = orden de aparición. «Varios» = varios a la vez.
 */
@Entity(
    tableName = "hablante",
    foreignKeys = [ForeignKey(entity = Transcripcion::class, parentColumns = ["id"], childColumns = ["transcripcionId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("transcripcionId")],
)
data class Hablante(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val transcripcionId: Long,
    val etiqueta: String,
    val nombre: String,
    val colorArgb: Int,
    val vozConocidaId: Long? = null,
    val orden: Int = 0,
    val varios: Boolean = false,
)

/** Voz registrada por el usuario para reconocerla en otros audios. [huella]: vector float32 (little-endian) normalizado. */
@Entity(tableName = "voz_conocida")
data class VozConocida(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val nombre: String,
    val huella: ByteArray,
    /** Modelo de huella con que se calculó (si cambia el modelo, hay que volver a registrarla). */
    val modelo: String,
    /** Audio y segundos de voz de donde salió la muestra. */
    val muestraRuta: String = "",
    val muestraMs: Long = 0,
    val creadaEn: Long = System.currentTimeMillis(),
) {
    override fun equals(other: Any?) = other is VozConocida && other.id == id && other.nombre == nombre && other.huella.contentEquals(huella)
    override fun hashCode() = id.hashCode() * 31 + nombre.hashCode()
}

/**
 * Uso de un proveedor de nube en un día (UTC, `yyyy-MM-dd`): peticiones, audio enviado y tokens (resúmenes, fase 12).
 * [agotado] = el proveedor avisó de que el cupo del día (o el crédito) se acabó: el selector lo salta hasta el día siguiente.
 */
@Entity(tableName = "uso_proveedor", primaryKeys = ["proveedor", "dia"])
data class UsoProveedor(
    val proveedor: String,
    val dia: String,
    val peticiones: Int = 0,
    val audioMs: Long = 0,
    val tokens: Long = 0,
    val agotado: Boolean = false,
)

/** Suma de uso en un periodo. */
data class SumaUso(val peticiones: Int, val audioMs: Long, val tokens: Long)

// ── Tratamiento de audio (fase 10) ──

/**
 * Una operación de la cadena de tratamiento de un audio (no destructivo). [tramoInicioMs]/[tramoFinMs] = null: todo
 * el audio; si no, referidos a la línea de tiempo que resulta de las operaciones anteriores. [quitadosJson]: mapa de
 * tiempos de las que cambian la duración (intervalos quitados, en ms de su entrada), lo rellena el render.
 */
@Entity(
    tableName = "operacion_tratamiento",
    foreignKeys = [ForeignKey(entity = Audio::class, parentColumns = ["id"], childColumns = ["audioId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("audioId")],
)
data class OperacionTratamiento(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val audioId: Long,
    val orden: Int,
    /** Herramienta (nombre de `Herramienta`). */
    val tipo: String,
    /** Lista de números (JSON) en el orden que espera el DSP. */
    val parametrosJson: String,
    /** Perfil o «Mejorar automáticamente» que la añadió (deshacer en grupo, fase 11). */
    val grupoId: String? = null,
    val tramoInicioMs: Long? = null,
    val tramoFinMs: Long? = null,
    val fundidoMs: Int = 20,
    val cambiaDuracion: Boolean = false,
    val activa: Boolean = true,
    val creadaEn: Long = System.currentTimeMillis(),
    @ColumnInfo(defaultValue = "") val quitadosJson: String = "",
    /** Intensidad o resumen legible de los ajustes («Media», «−16 LUFS»…). */
    @ColumnInfo(defaultValue = "") val detalle: String = "",
)

/** Versión tratada vigente de un audio: WAV renderizado con las operaciones activas cuya firma es [firmaCadena]. */
@Entity(
    tableName = "version_tratada",
    foreignKeys = [ForeignKey(entity = Audio::class, parentColumns = ["id"], childColumns = ["audioId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("audioId")],
)
data class VersionTratada(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val audioId: Long,
    /** Ruta relativa a `files/` (`audios/<id>/tratado_<firma>.wav`). */
    val ruta: String,
    val firmaCadena: String,
    val duracionMs: Long,
    val frecuencia: Int,
    val canales: Int,
    val creadaEn: Long = System.currentTimeMillis(),
)

// ── Resúmenes (fase 12) ──

/**
 * Un resumen de un audio. Se crea al encolarlo (`estado` EN_CURSO, contenido vacío que se va rellenando) y el
 * trabajo lo termina. Los resúmenes pedidos a la vez comparten [lote] (cada uno es una pestaña). [peticionJson] guarda
 * todo lo necesario para regenerarlo igual.
 */
@Entity(
    tableName = "resumen",
    foreignKeys = [ForeignKey(entity = Audio::class, parentColumns = ["id"], childColumns = ["audioId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("audioId")],
)
data class Resumen(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val audioId: Long,
    val transcripcionId: Long?,
    val lote: Long,
    val plantilla: String,
    val tipo: String,
    val extension: String,
    val instrucciones: String = "",
    /** `local` o id del proveedor de nube (el que lo hizo al terminar). */
    val motor: String = "",
    val modelo: String = "",
    val contenidoMd: String = "",
    val estado: String = EN_CURSO,
    val error: String? = null,
    val trabajoId: String? = null,
    val peticionJson: String = "",
    val editado: Boolean = false,
    val creadoEn: Long = System.currentTimeMillis(),
    val duracionProcesoMs: Long = 0,
) {
    val terminado: Boolean get() = estado == HECHO

    companion object {
        const val EN_CURSO = "EN_CURSO"
        const val HECHO = "HECHO"
        const val ERROR = "ERROR"
        const val CANCELADO = "CANCELADO"
        const val MOTOR_LOCAL = "local"
    }
}

/** Índice de texto completo de los resúmenes (búsqueda global, fase 13). */
@Fts4(contentEntity = Resumen::class, tokenizer = FtsOptions.TOKENIZER_UNICODE61)
@Entity(tableName = "resumen_fts")
data class ResumenFts(val contenidoMd: String)

// ── Chat con el audio (fase 13) ──

/** Un mensaje del chat de un audio: pregunta del usuario o respuesta de la IA (con citas [mm:ss] en el texto). */
@Entity(
    tableName = "mensaje_chat",
    foreignKeys = [ForeignKey(entity = Audio::class, parentColumns = ["id"], childColumns = ["audioId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("audioId")],
)
data class MensajeChat(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val audioId: Long,
    /** USUARIO o IA. */
    val rol: String,
    val texto: String,
    val estado: String = HECHO,
    val error: String? = null,
    /** `local` o id del proveedor de nube que respondió. */
    val motor: String = "",
    val modelo: String = "",
    val creadoEn: Long = System.currentTimeMillis(),
) {
    val esUsuario: Boolean get() = rol == USUARIO

    companion object {
        const val USUARIO = "USUARIO"
        const val IA = "IA"
        const val EN_CURSO = "EN_CURSO"
        const val HECHO = "HECHO"
        const val ERROR = "ERROR"
    }
}
