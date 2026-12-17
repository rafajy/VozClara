package com.vozclara.app.resumen

import com.vozclara.app.motores.llm.PeticionLlm
import java.io.File
import java.security.MessageDigest

/**
 * Resúmenes parciales guardados (bloque 2, R2): en audios largos el resumen se hace por partes y cada parte cuesta
 * minutos con Gemma (o cupo en la nube). Si el sistema para el trabajo, al reanudarlo las partes ya hechas se leen
 * de aquí en vez de volver a generarse. Uno por resumen en `parciales_resumen/<id>/`; la clave es el modelo más la
 * petición exacta, así que un cambio de modelo, de trozos o de instrucciones no reutiliza nada.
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

    fun guardar(modelo: String, pet: PeticionLlm, texto: String) {
        if (texto.isBlank()) return
        runCatching {
            dir.mkdirs()
            val f = archivo(modelo, pet)
            val tmp = File(dir, f.name + ".tmp")
            tmp.writeText(texto)
            if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
        }
    }

    fun borrar() { dir.deleteRecursively() }

    companion object {
        const val CARPETA = "parciales_resumen"
        private const val CADUCIDAD_MS = 7L * 24 * 3600_000

        fun de(raiz: File, resumenId: Long) = ParcialesGuardados(File(File(raiz, CARPETA), resumenId.toString()))

        /** Borra los de resúmenes que llevan más de una semana sin tocarse (abandonados). */
        fun limpiarViejos(raiz: File, ahora: Long = System.currentTimeMillis()) {
            File(raiz, CARPETA).listFiles().orEmpty().filter { ahora - it.lastModified() > CADUCIDAD_MS }.forEach { it.deleteRecursively() }
        }
    }
}
