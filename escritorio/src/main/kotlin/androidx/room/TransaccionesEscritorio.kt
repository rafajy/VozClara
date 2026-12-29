package androidx.room

/**
 * Sustituto de escritorio de `RoomDatabase.withTransaction` (room‑ktx, solo Android): una transacción de escritura de
 * Room KMP. Las llamadas a los DAO dentro de [bloque] usan la conexión de la transacción.
 */
suspend fun <R> RoomDatabase.withTransaction(bloque: suspend () -> R): R =
    useWriterConnection { t -> t.immediateTransaction { bloque() } }
