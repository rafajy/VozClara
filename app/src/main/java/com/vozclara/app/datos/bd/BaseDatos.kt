package com.vozclara.app.datos.bd

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import androidx.room.migration.Migration

@Database(
    entities = [Audio::class, AudioFts::class],
    version = BaseDatos.VERSION,
    exportSchema = true,
)
@TypeConverters(Conversores::class)
abstract class BaseDatos : RoomDatabase() {
    abstract fun audioDao(): AudioDao

    companion object {
        const val VERSION = 1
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
