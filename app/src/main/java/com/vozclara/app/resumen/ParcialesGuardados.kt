package com.vozclara.app.resumen

import com.vozclara.app.motores.llm.PeticionLlm
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.security.MessageDigest

/**
 * Notas parciales guardadas (bloque 2, R2; bloque 3, R1): en audios largos el resumen se hace por partes y cada parte
 * cuesta minutos con Gemma (o cupo en la nube). Si el sistema para el trabajo, al reanudarlo las partes ya hechas se
 * leen de aquí en vez de volver a generarse. Son de la transcripción (`parciales_resumen/t<id>/`), no de un resumen:
 * como las notas no dependen del tipo, pedir Acta + Esquema + Ideas o regenerar un resumen solo hace el paso final.
 * La clave es el modelo más la petición exacta, así que un cambio de modelo, de trozos, de texto o de instrucciones
 * no reutiliza nada. Se borran tras una semana sin usarse.
 */
class ParcialesGuardados(private val dir: File) {
    private fun archivo(modelo: String, pet: PeticionLlm): File {
        val md = MessageDigest.getInstance("SHA-256")
        md.update("$modelo\u0000${pet.sistema}\u0000${pet.usuario}\u0000${pet.maxTokensSalida}\u0000${pet.temperatura}".toByteArray())
        val h = md.digest().take(16).joinToString("") { String.format(java.util.Locale.ROOT, "%02x", it) }
        return File(dir, "$h.txt")
    }

    fun leer(modelo: String, pet: PeticionLlm): String? =
        runCatching { archivo(modelo, pet).takeIf { it.isFile }?.readText() }.getOrNull()?.takeIf { it.isNotBlank() }
            ?.also { usado() }

    /** Marca la carpeta como usada ahora (la caducidad cuenta desde el último uso). */
    fun usado() { runCatching { if (dir.isDirectory) dir.setLastModified(System.currentTimeMillis()) } }

    fun guardar(modelo: String, pet: PeticionLlm, texto: String) {
        if (texto.isBlank()) return
        runCatching {
            dir.mkdirs()
            val f = archivo(modelo, pet)
            // Temporal único: dos resúmenes en la nube en paralelo no escriben a la vez el mismo archivo.
            val tmp = File.createTempFile(f.nameWithoutExtension, ".tmp", dir)
            tmp.writeText(texto)
            if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
            usado()
        }
    }

    /**
     * La parte guardada o, si no está, la genera y la guarda, con un cerrojo por transcripción: si se piden varios tipos
     * a la vez (Acta + Esquema + Ideas), el segundo espera al primero y lee sus notas en vez de generarlas otra vez.
     * Quien tiene el cerrojo solo espera el turno de Gemma, y quien tiene el turno no pide el cerrojo: no hay bloqueo mutuo.
     */
    suspend fun obtener(modelo: String, pet: PeticionLlm, generar: suspend () -> String): String =
        cerrojos.computeIfAbsent(dir.path) { Mutex() }.withLock {
            leer(modelo, pet) ?: generar().also { guardar(modelo, pet, it) }
        }

    fun borrar() { dir.deleteRecursively() }

    companion object {
        const val CARPETA = "parciales_resumen"
        private val cerrojos = java.util.concurrent.ConcurrentHashMap<String, Mutex>()
        private const val CADUCIDAD_MS = 7L * 24 * 3600_000

        /** Las notas de una transcripción (compartidas por todos sus resúmenes). */
        fun deTranscripcion(raiz: File, transcripcionId: Long) = ParcialesGuardados(File(File(raiz, CARPETA), "t$transcripcionId"))

        /** Borra los de resúmenes que llevan más de una semana sin tocarse (abandonados). */
        fun limpiarViejos(raiz: File, ahora: Long = System.currentTimeMillis()) {
            File(raiz, CARPETA).listFiles().orEmpty().filter { ahora - it.lastModified() > CADUCIDAD_MS }.forEach { it.deleteRecursively() }
        }
    }
}
