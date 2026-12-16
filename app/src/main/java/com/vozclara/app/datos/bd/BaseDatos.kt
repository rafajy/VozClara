package com.vozclara.app.datos.bd

import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import androidx.room.migration.Migration

@Database(
    entities = [Audio::class, AudioFts::class, Marcador::class, Etiqueta::class, AudioEtiqueta::class, EstadoSimulado::class,
        Transcripcion::class, Segmento::class, SegmentoFts::class, Trabajo::class, UsoProveedor::class,
        Hablante::class, VozConocida::class, OperacionTratamiento::class, VersionTratada::class, Resumen::class, ResumenFts::class],
    version = BaseDatos.VERSION,
    exportSchema = true,
    // v2 (fase 02): tabla `marcador`. Añadir tablas es seguro con migración automática (esquemas en app/schemas/).
    // v3 (fase 04): etiquetas y estados simulados (solo tablas nuevas).
    // v4 (fase 05): transcripcion, segmento (+FTS4) y trabajo (solo tablas nuevas).
    // v5 (fase 06): uso_proveedor (contador de uso de la nube; tabla nueva).
    // v6 (fase 08): hablante y voz_conocida (solo tablas nuevas).
    // v7 (fase 10): operacion_tratamiento y version_tratada (solo tablas nuevas).
    // v8 (fase 12): resumen (+FTS4) (solo tablas nuevas).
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

    companion object {
        const val VERSION = 8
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
    val TODAS: Array<Migration> = arrayOf()
}
