package com.vozclara.app.motores.nube

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Versión de escritorio de AlmacenClaves (misma API). Las claves API se guardan cifradas con AES‑256‑GCM en
 * `claves_nube.json` (permisos 600). La clave maestra de 256 bits va en un archivo aparte con permisos 600 (fuera de las
 * copias de seguridad). Nunca se escriben en logs.
 */
@Singleton
class AlmacenClaves @Inject constructor(contexto: Context) {
    private val archivo = File(contexto.filesDir, "$ARCHIVO.json")
    private val archivoMaestra = File(contexto.noBackupFilesDir, ".clave_nube")
    private val json = Json { ignoreUnknownKeys = true }
    private var valores: MutableMap<String, String> = cargar()
    private val _guardadas = MutableStateFlow(valores.keys.toSet())

    /** Nombres con valor guardado (ids de proveedor y `id#cuenta`). */
    val guardadas: StateFlow<Set<String>> = _guardadas.asStateFlow()

    @Synchronized
    fun guardar(nombre: String, valor: String) {
        val limpio = valor.trim()
        if (limpio.isEmpty()) { borrar(nombre); return }
        valores[nombre] = cifrar(limpio)
        escribir()
    }

    /** null si no hay o no se puede descifrar (p. ej. si se perdió la clave maestra). */
    fun leer(nombre: String): String? = synchronized(this) { valores[nombre] }?.let { runCatching { descifrar(it) }.getOrNull() }

    @Synchronized
    fun borrar(nombre: String) { if (valores.remove(nombre) != null) escribir() }

    @Synchronized
    fun borrarTodas() { valores.clear(); escribir(); maestra = null; archivoMaestra.delete() }

    private fun cargar(): MutableMap<String, String> = runCatching {
        json.decodeFromString<Map<String, String>>(archivo.readText()).toMutableMap()
    }.getOrElse { mutableMapOf() }

    private fun escribir() {
        archivo.parentFile?.mkdirs()
        val tmp = File(archivo.path + ".tmp")
        privado(tmp)
        tmp.writeText(json.encodeToString(valores.toMap()))
        privado(tmp)
        Files.move(tmp.toPath(), archivo.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE)
        _guardadas.value = valores.keys.toSet()
    }

    // ── Clave maestra ──

    @Volatile private var maestra: ByteArray? = null

    /**
     * La clave maestra (archivo 600 aparte). Si el archivo existe pero no se puede leer, error (leer da null) en vez de
     * crear otra y dejar las claves guardadas sin poder descifrarse. Si no existe, se crea una (y se descartan las claves
     * cifradas con la anterior, que ya no se pueden recuperar).
     */
    @Synchronized
    private fun clave(): SecretKeySpec {
        maestra?.let { return SecretKeySpec(it, "AES") }
        val b = leerMaestra() ?: run {
            // El archivo existe pero no se puede leer: no se sustituye (las claves guardadas se perderían).
            check(!archivoMaestra.exists()) { "No se puede leer la clave maestra" }
            // No existe: las claves cifradas con ella ya no se pueden recuperar; se descartan y se empieza de nuevo.
            if (valores.isNotEmpty()) { valores.clear(); escribir() }
            ByteArray(32).also { SecureRandom().nextBytes(it); guardarMaestra(it) }
        }
        maestra = b
        return SecretKeySpec(b, "AES")
    }

    private fun leerMaestra(): ByteArray? =
        runCatching { Base64.getDecoder().decode(archivoMaestra.readText().trim()) }.getOrNull()?.takeIf { it.size == 32 }

    private fun guardarMaestra(b: ByteArray) {
        archivoMaestra.parentFile?.mkdirs()
        val tmp = File(archivoMaestra.path + ".tmp")
        privado(tmp)
        tmp.writeText(Base64.getEncoder().encodeToString(b))
        privado(tmp)
        Files.move(tmp.toPath(), archivoMaestra.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE)
    }

    private fun privado(f: File) {
        runCatching {
            if (!f.exists()) f.createNewFile()
            Files.setPosixFilePermissions(f.toPath(), PosixFilePermissions.fromString("rw-------"))
        }
    }

    private fun cifrar(texto: String): String {
        val iv = ByteArray(IV).also { SecureRandom().nextBytes(it) }
        val c = Cipher.getInstance(TRANSFORMACION).apply { init(Cipher.ENCRYPT_MODE, clave(), GCMParameterSpec(128, iv)) }
        return Base64.getEncoder().encodeToString(iv + c.doFinal(texto.toByteArray(Charsets.UTF_8)))
    }

    private fun descifrar(guardado: String): String {
        val datos = Base64.getDecoder().decode(guardado)
        val c = Cipher.getInstance(TRANSFORMACION)
        c.init(Cipher.DECRYPT_MODE, clave(), GCMParameterSpec(128, datos, 0, IV))
        return c.doFinal(datos, IV, datos.size - IV).toString(Charsets.UTF_8)
    }

    companion object {
        private const val ARCHIVO = "claves_nube"
        private const val ENTRADA = "clave_maestra_nube"
        private const val TRANSFORMACION = "AES/GCM/NoPadding"
        private const val IV = 12
        fun nombreCuenta(proveedor: String) = "$proveedor#cuenta"
    }
}
