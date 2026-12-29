package com.vozclara.escritorio.datos

import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.vozclara.app.datos.bd.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.runBlocking
import java.io.File

/**
 * La misma base de datos que la app Android (mismas entidades, DAO y versión), con SQLite incluido en la app
 * (BundledSQLiteDriver). En el PC se empezó en la versión 9, así que aún no hay migraciones. Si Android cambia el
 * esquema, la prueba `EsquemaTest` falla hasta que aquí se suba [VERSION] con su migración. Una base de datos que no
 * se puede abrir (otra versión) no hace cerrarse la app: se aparta y se empieza una nueva ([abrir]).
 */
@Database(
    entities = [Audio::class, AudioFts::class, Marcador::class, Etiqueta::class, AudioEtiqueta::class, EstadoSimulado::class,
        Transcripcion::class, Segmento::class, SegmentoFts::class, Trabajo::class, UsoProveedor::class,
        Hablante::class, VozConocida::class, OperacionTratamiento::class, VersionTratada::class, Resumen::class, ResumenFts::class, MensajeChat::class],
    version = BaseDatosEscritorio.VERSION,
    exportSchema = true,
)
@TypeConverters(ConversoresEscritorio::class)
abstract class BaseDatosEscritorio : RoomDatabase() {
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
        const val NOMBRE = "vozclara.db"
        const val VERSION = 9

        /** Archivo apartado en el último [abrir] (base de datos de otra versión), para avisar al usuario. */
        @Volatile var apartada: File? = null
            private set

        /** Archivo de la base de datos abierta (lo usa la copia de seguridad para su conexión directa). */
        @Volatile var ruta: String? = null
            private set

        fun abrir(archivo: File): BaseDatosEscritorio {
            archivo.parentFile?.mkdirs()
            ruta = archivo.absolutePath
            val bd = construir(archivo)
            val error = runCatching { runBlocking { bd.audioDao().contarGrabadosDesde(0, OrigenAudio.IMPORTADO) } }.exceptionOrNull()
                ?: return bd
            runCatching { bd.close() }
            if (error !is IllegalStateException) throw error
            // Otra versión del esquema (p. ej. de una versión futura): se aparta con sus -wal/-shm y se empieza de cero.
            val sufijo = ".apartada-" + java.text.SimpleDateFormat("yyyyMMdd-HHmmss").format(java.util.Date())
            listOf("", "-wal", "-shm").forEach { ext ->
                File(archivo.path + ext).takeIf { it.exists() }?.renameTo(File(archivo.path + sufijo + ext))
            }
            apartada = File(archivo.path + sufijo)
            System.err.println("VozClara: base de datos incompatible (${error.message}); apartada como ${apartada?.name}")
            return construir(archivo)
        }

        private fun construir(archivo: File) = Room.databaseBuilder<BaseDatosEscritorio>(name = archivo.absolutePath)
            .setDriver(BundledSQLiteDriver())
            .setQueryCoroutineContext(Dispatchers.IO)
            .build()
    }
}

/** Igual que `Conversores` de la app Android (que vive junto a la base de datos de Android). */
class ConversoresEscritorio {
    @androidx.room.TypeConverter fun origenATexto(o: OrigenAudio): String = o.name
    @androidx.room.TypeConverter fun textoAOrigen(t: String): OrigenAudio = OrigenAudio.entries.firstOrNull { it.name == t } ?: OrigenAudio.IMPORTADO
}
