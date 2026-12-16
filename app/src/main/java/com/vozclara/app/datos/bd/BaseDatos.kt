package com.vozclara.app.datos.bd

import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [Audio::class, AudioFts::class, Marcador::class, Etiqueta::class, AudioEtiqueta::class, EstadoSimulado::class,
        Transcripcion::class, Segmento::class, SegmentoFts::class, Trabajo::class, UsoProveedor::class,
        Hablante::class, VozConocida::class, OperacionTratamiento::class, VersionTratada::class, Resumen::class, ResumenFts::class, MensajeChat::class],
    version = BaseDatos.VERSION,
    exportSchema = true,
    // v2 (fase 02): tabla `marcador`. Añadir tablas es seguro con migración automática (esquemas en app/schemas/).
    // v3 (fase 04): etiquetas y estados simulados (solo tablas nuevas).
    // v4 (fase 05): transcripcion, segmento (+FTS4) y trabajo (solo tablas nuevas).
    // v5 (fase 06): uso_proveedor (contador de uso de la nube; tabla nueva).
    // v6 (fase 08): hablante y voz_conocida (solo tablas nuevas).
    // v7 (fase 10): operacion_tratamiento y version_tratada (solo tablas nuevas).
    // v8 (fase 12): resumen (+FTS4) (solo tablas nuevas).
    // v9 (fase 13): índices FTS4 con unicode61 (sin acentos) y mensaje_chat: migración manual (Migraciones.M8_9).
    autoMigrations = [AutoMigration(from = 1, to = 2), AutoMigration(from = 2, to = 3), AutoMigration(from = 3, to = 4), AutoMigration(from = 4, to = 5), AutoMigration(from = 5, to = 6), AutoMigration(from = 6, to = 7), AutoMigration(from = 7, to = 8)],
)
@TypeConverters(Conversores::class)
abstract class BaseDatos : RoomDatabase() {
    abstract fun audioDao(): AudioDao
    abstract fun marcadorDao(): MarcadorDao
    abstract fun gestionDao(): GestionDao
    abstract fun transcripcionDao(): TranscripcionDao
    abstract fun trabajoDao(): TrabajoDao
    abstract fun usoDao(): UsoDao
    abstract fun hablanteDao(): HablanteDao
    abstract fun tratamientoDao(): TratamientoDao
    abstract fun resumenDao(): ResumenDao
    abstract fun busquedaDao(): BusquedaDao
    abstract fun chatDao(): ChatDao

    companion object {
        const val VERSION = 9
        const val NOMBRE = "vozclara.db"
    }
}

class Conversores {
    @TypeConverter fun origenATexto(o: OrigenAudio): String = o.name
    @TypeConverter fun textoAOrigen(t: String): OrigenAudio = OrigenAudio.entries.firstOrNull { it.name == t } ?: OrigenAudio.IMPORTADO
}

/**
 * Migraciones de la base de datos. Cada fase que cambie el esquema sube [BaseDatos.VERSION]
 * y añade aquí su `Migration(n, n + 1)`; los esquemas exportados están en app/schemas/.
 * Nunca se usa destrucción de datos en migraciones.
 */
object Migraciones {
    /**
     * v8 → v9 (fase 13): los índices FTS4 se rehacen con el tokenizador unicode61 (sin acentos ni mayúsculas) y se
     * reconstruyen desde sus tablas; tabla nueva `mensaje_chat`. SQL copiado de app/schemas/…/9.json.
     */
    val SQL_8_9: List<String> = listOf(
            "DROP TRIGGER IF EXISTS room_fts_content_sync_audio_fts_BEFORE_UPDATE",
            "DROP TRIGGER IF EXISTS room_fts_content_sync_audio_fts_BEFORE_DELETE",
            "DROP TRIGGER IF EXISTS room_fts_content_sync_audio_fts_AFTER_UPDATE",
            "DROP TRIGGER IF EXISTS room_fts_content_sync_audio_fts_AFTER_INSERT",
            "DROP TABLE IF EXISTS `audio_fts`",
            "CREATE VIRTUAL TABLE IF NOT EXISTS `audio_fts` USING FTS4(`nombre` TEXT NOT NULL, `notas` TEXT NOT NULL, tokenize=unicode61, content=`audio`)",
            "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_audio_fts_BEFORE_UPDATE BEFORE UPDATE ON `audio` BEGIN DELETE FROM `audio_fts` WHERE `docid`=OLD.`rowid`; END",
            "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_audio_fts_BEFORE_DELETE BEFORE DELETE ON `audio` BEGIN DELETE FROM `audio_fts` WHERE `docid`=OLD.`rowid`; END",
            "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_audio_fts_AFTER_UPDATE AFTER UPDATE ON `audio` BEGIN INSERT INTO `audio_fts`(`docid`, `nombre`, `notas`) VALUES (NEW.`rowid`, NEW.`nombre`, NEW.`notas`); END",
            "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_audio_fts_AFTER_INSERT AFTER INSERT ON `audio` BEGIN INSERT INTO `audio_fts`(`docid`, `nombre`, `notas`) VALUES (NEW.`rowid`, NEW.`nombre`, NEW.`notas`); END",
            "INSERT INTO `audio_fts`(`audio_fts`) VALUES('rebuild')",
            "DROP TRIGGER IF EXISTS room_fts_content_sync_segmento_fts_BEFORE_UPDATE",
            "DROP TRIGGER IF EXISTS room_fts_content_sync_segmento_fts_BEFORE_DELETE",
            "DROP TRIGGER IF EXISTS room_fts_content_sync_segmento_fts_AFTER_UPDATE",
            "DROP TRIGGER IF EXISTS room_fts_content_sync_segmento_fts_AFTER_INSERT",
            "DROP TABLE IF EXISTS `segmento_fts`",
            "CREATE VIRTUAL TABLE IF NOT EXISTS `segmento_fts` USING FTS4(`texto` TEXT NOT NULL, tokenize=unicode61, content=`segmento`)",
            "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_segmento_fts_BEFORE_UPDATE BEFORE UPDATE ON `segmento` BEGIN DELETE FROM `segmento_fts` WHERE `docid`=OLD.`rowid`; END",
            "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_segmento_fts_BEFORE_DELETE BEFORE DELETE ON `segmento` BEGIN DELETE FROM `segmento_fts` WHERE `docid`=OLD.`rowid`; END",
            "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_segmento_fts_AFTER_UPDATE AFTER UPDATE ON `segmento` BEGIN INSERT INTO `segmento_fts`(`docid`, `texto`) VALUES (NEW.`rowid`, NEW.`texto`); END",
            "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_segmento_fts_AFTER_INSERT AFTER INSERT ON `segmento` BEGIN INSERT INTO `segmento_fts`(`docid`, `texto`) VALUES (NEW.`rowid`, NEW.`texto`); END",
            "INSERT INTO `segmento_fts`(`segmento_fts`) VALUES('rebuild')",
            "DROP TRIGGER IF EXISTS room_fts_content_sync_resumen_fts_BEFORE_UPDATE",
            "DROP TRIGGER IF EXISTS room_fts_content_sync_resumen_fts_BEFORE_DELETE",
            "DROP TRIGGER IF EXISTS room_fts_content_sync_resumen_fts_AFTER_UPDATE",
            "DROP TRIGGER IF EXISTS room_fts_content_sync_resumen_fts_AFTER_INSERT",
            "DROP TABLE IF EXISTS `resumen_fts`",
            "CREATE VIRTUAL TABLE IF NOT EXISTS `resumen_fts` USING FTS4(`contenidoMd` TEXT NOT NULL, tokenize=unicode61, content=`resumen`)",
            "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_resumen_fts_BEFORE_UPDATE BEFORE UPDATE ON `resumen` BEGIN DELETE FROM `resumen_fts` WHERE `docid`=OLD.`rowid`; END",
            "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_resumen_fts_BEFORE_DELETE BEFORE DELETE ON `resumen` BEGIN DELETE FROM `resumen_fts` WHERE `docid`=OLD.`rowid`; END",
            "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_resumen_fts_AFTER_UPDATE AFTER UPDATE ON `resumen` BEGIN INSERT INTO `resumen_fts`(`docid`, `contenidoMd`) VALUES (NEW.`rowid`, NEW.`contenidoMd`); END",
            "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_resumen_fts_AFTER_INSERT AFTER INSERT ON `resumen` BEGIN INSERT INTO `resumen_fts`(`docid`, `contenidoMd`) VALUES (NEW.`rowid`, NEW.`contenidoMd`); END",
            "INSERT INTO `resumen_fts`(`resumen_fts`) VALUES('rebuild')",
            "CREATE TABLE IF NOT EXISTS `mensaje_chat` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `audioId` INTEGER NOT NULL, `rol` TEXT NOT NULL, `texto` TEXT NOT NULL, `estado` TEXT NOT NULL, `error` TEXT, `motor` TEXT NOT NULL, `modelo` TEXT NOT NULL, `creadoEn` INTEGER NOT NULL, FOREIGN KEY(`audioId`) REFERENCES `audio`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
            "CREATE INDEX IF NOT EXISTS `index_mensaje_chat_audioId` ON `mensaje_chat` (`audioId`)",
    )

    val M8_9 = object : Migration(8, 9) {
        override fun migrate(db: SupportSQLiteDatabase) { SQL_8_9.forEach(db::execSQL) }
    }

    val TODAS: Array<Migration> = arrayOf(M8_9)
}
