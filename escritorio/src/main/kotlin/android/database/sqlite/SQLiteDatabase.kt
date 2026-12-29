package android.database.sqlite

import kotlin.concurrent.withLock
import android.content.ContentValues
import android.database.Cursor
import android.database.CursorLista
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.driver.bundled.SQLITE_OPEN_CREATE
import androidx.sqlite.driver.bundled.SQLITE_OPEN_READONLY
import androidx.sqlite.driver.bundled.SQLITE_OPEN_READWRITE
import androidx.sqlite.execSQL
import java.io.Closeable

/**
 * Sustituto de escritorio de SQLiteDatabase sobre el SQLite incluido en la app (BundledSQLiteDriver): lo que usa la
 * copia de seguridad (abrir la base de datos de una copia, consultas y escrituras con argumentos, transacciones).
 */
open class SQLiteDatabase internal constructor(private val conexion: SQLiteConnection) : Closeable {
    /**
     * Un cerrojo reentrante que una transacción mantiene de begin a end: otro hilo no puede meter sus sentencias en
     * medio de la transacción de este (la conexión es una sola).
     */
    private val cerrojo = java.util.concurrent.locks.ReentrantLock()

    fun rawQuery(sql: String, args: Array<String>?): Cursor = query(sql, args)

    fun query(sql: String): Cursor = query(sql, null)

    fun query(sql: String, args: Array<out Any?>?): Cursor = cerrojo.withLock {
        conexion.prepare(sql).use { st ->
            enlazar(st, args)
            val columnas = Array(st.getColumnCount()) { st.getColumnName(it) }
            val filas = ArrayList<Array<Any?>>()
            while (st.step()) {
                filas += Array(columnas.size) { i ->
                    when (st.getColumnType(i)) {
                        TIPO_NULL -> null
                        TIPO_ENTERO -> st.getLong(i)
                        TIPO_REAL -> st.getDouble(i)
                        TIPO_BLOB -> st.getBlob(i)
                        else -> st.getText(i)
                    }
                }
            }
            @Suppress("UNCHECKED_CAST")
            CursorLista(columnas, filas as List<Array<Any>>)
        }
    }

    fun execSQL(sql: String) = cerrojo.withLock { conexion.execSQL(sql) }

    fun execSQL(sql: String, args: Array<out Any?>) = cerrojo.withLock {
        conexion.prepare(sql).use { st -> enlazar(st, args); while (st.step()) Unit }
    }

    /** INSERT con la política de conflicto de Android; devuelve el rowid (−1 si se ignoró). */
    fun insert(tabla: String, conflicto: Int, valores: ContentValues): Long = cerrojo.withLock {
        val claves = valores.keySet().toList()
        val o = when (conflicto) { CONFLICT_IGNORE -> " OR IGNORE"; CONFLICT_REPLACE -> " OR REPLACE"; else -> "" }
        val sql = if (claves.isEmpty()) "INSERT$o INTO `$tabla` DEFAULT VALUES"
            else "INSERT$o INTO `$tabla` (${claves.joinToString { "`$it`" }}) VALUES (${claves.joinToString { "?" }})"
        val cambios: Long
        conexion.prepare(sql).use { st -> enlazar(st, claves.map { valores.get(it) }.toTypedArray()); st.step() }
        conexion.prepare("SELECT changes(), last_insert_rowid()").use { st -> st.step(); cambios = st.getLong(0); if (cambios > 0) return st.getLong(1) }
        -1L
    }

    fun beginTransaction() {
        cerrojo.lock()
        try { conexion.execSQL("BEGIN IMMEDIATE") } catch (e: Throwable) { cerrojo.unlock(); throw e }
    }
    fun setTransactionSuccessful() { exito = true }
    fun endTransaction() {
        try { conexion.execSQL(if (exito) "COMMIT" else "ROLLBACK") } finally { exito = false; cerrojo.unlock() }
    }
    /** Solo lo toca el hilo que tiene el cerrojo de la transacción. */
    private var exito = false

    override fun close() = cerrojo.withLock { conexion.close() }

    private fun enlazar(st: SQLiteStatement, args: Array<out Any?>?) {
        args?.forEachIndexed { k, v ->
            val i = k + 1
            when (v) {
                null -> st.bindNull(i)
                is Long -> st.bindLong(i, v)
                is Int -> st.bindLong(i, v.toLong())
                is Short -> st.bindLong(i, v.toLong())
                is Boolean -> st.bindLong(i, if (v) 1 else 0)
                is Double -> st.bindDouble(i, v)
                is Float -> st.bindDouble(i, v.toDouble())
                is ByteArray -> st.bindBlob(i, v)
                else -> st.bindText(i, v.toString())
            }
        }
    }

    companion object {
        const val OPEN_READONLY = 1
        const val OPEN_READWRITE = 0
        const val CREATE_IF_NECESSARY = 0x10000000
        const val CONFLICT_NONE = 0
        const val CONFLICT_ROLLBACK = 1
        const val CONFLICT_ABORT = 2
        const val CONFLICT_FAIL = 3
        const val CONFLICT_IGNORE = 4
        const val CONFLICT_REPLACE = 5
        // Tipos de columna de SQLite (sqlite3.h).
        private const val TIPO_ENTERO = 1
        private const val TIPO_REAL = 2
        private const val TIPO_BLOB = 4
        private const val TIPO_NULL = 5

        @JvmStatic
        fun openDatabase(ruta: String, factoria: Any?, flags: Int): SQLiteDatabase {
            val f = if (flags and OPEN_READONLY != 0) SQLITE_OPEN_READONLY else SQLITE_OPEN_READWRITE or SQLITE_OPEN_CREATE
            val c = BundledSQLiteDriver().open(ruta, f)
            c.execSQL("PRAGMA busy_timeout = 15000")
            return SQLiteDatabase(c)
        }
    }
}
