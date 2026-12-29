package androidx.sqlite.db

import android.database.sqlite.SQLiteDatabase

/** Sustituto de escritorio: en el PC es una conexión directa (SQLiteDatabase de escritorio) al archivo de la base de datos. */
typealias SupportSQLiteDatabase = SQLiteDatabase

/** Sustituto de escritorio de SupportSQLiteOpenHelper (las dos bases de datos son la misma conexión). */
class SupportSQLiteOpenHelper internal constructor(private val abrir: () -> SQLiteDatabase) {
    private var conexion: SQLiteDatabase? = null
    val writableDatabase: SupportSQLiteDatabase @Synchronized get() = conexion ?: abrir().also { conexion = it }
    val readableDatabase: SupportSQLiteDatabase get() = writableDatabase

    companion object {
        /** Una por archivo de base de datos. */
        private val abiertas = HashMap<String, SupportSQLiteOpenHelper>()
        @Synchronized fun de(ruta: String): SupportSQLiteOpenHelper =
            abiertas.getOrPut(ruta) { SupportSQLiteOpenHelper { SQLiteDatabase.openDatabase(ruta, null, SQLiteDatabase.OPEN_READWRITE) } }
    }
}
