package com.vozclara.app.datos.copia

import androidx.sqlite.db.SupportSQLiteOpenHelper
import com.vozclara.escritorio.datos.BaseDatosEscritorio

/*
 * Lo que la copia de seguridad (compartida con Android) pide a la base de datos y que Room para escritorio no tiene:
 * openHelper (consultas SQL directas) y runInTransaction. En el PC son una conexión aparte al mismo archivo; al terminar
 * una transacción se avisa a Room para que las pantallas vean los cambios.
 */
internal val BaseDatosEscritorio.openHelper: SupportSQLiteOpenHelper
    get() = SupportSQLiteOpenHelper.de(BaseDatosEscritorio.ruta ?: error("Base de datos sin abrir"))

internal fun BaseDatosEscritorio.runInTransaction(bloque: Runnable) {
    val d = openHelper.writableDatabase
    d.beginTransaction()
    try {
        bloque.run()
        d.setTransactionSuccessful()
    } finally {
        d.endTransaction()
    }
    invalidationTracker.refreshAsync()
}
