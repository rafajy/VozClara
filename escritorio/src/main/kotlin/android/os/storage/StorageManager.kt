package android.os.storage

import java.io.File
import java.util.UUID

/**
 * Solo para que compile el código compartido que lo consulta dentro de runCatching: en el PC no existe (Context.getSystemService
 * lanza) y ese código usa entonces el espacio libre del disco (File.usableSpace).
 */
class StorageManager private constructor() {
    fun getUuidForPath(f: File): UUID = throw UnsupportedOperationException()
    fun getAllocatableBytes(u: UUID): Long = throw UnsupportedOperationException()
    fun allocateBytes(u: UUID, n: Long): Unit = throw UnsupportedOperationException()
}
