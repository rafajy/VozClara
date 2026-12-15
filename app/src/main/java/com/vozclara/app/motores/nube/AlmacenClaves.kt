package com.vozclara.app.motores.nube

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Claves API de los proveedores, cifradas con AES‑256‑GCM y una clave del Android Keystore que nunca sale del
 * dispositivo. Se guardan en unas preferencias privadas (sin copia de seguridad de Android). Nunca se escriben en logs.
 * Cloudflare guarda además su ID de cuenta con el nombre `cloudflare#cuenta`.
 */
@Singleton
class AlmacenClaves @Inject constructor(@ApplicationContext contexto: Context) {
    private val prefs = contexto.getSharedPreferences(ARCHIVO, Context.MODE_PRIVATE)
    private val _guardadas = MutableStateFlow(prefs.all.keys.toSet())

    /** Nombres con valor guardado (ids de proveedor y `id#cuenta`). */
    val guardadas: StateFlow<Set<String>> = _guardadas.asStateFlow()

    @Synchronized
    fun guardar(nombre: String, valor: String) {
        val limpio = valor.trim()
        if (limpio.isEmpty()) { borrar(nombre); return }
        prefs.edit(commit = true) { putString(nombre, cifrar(limpio)) }
        _guardadas.value = prefs.all.keys.toSet()
    }

    /** null si no hay o no se puede descifrar (p. ej. clave del Keystore borrada al quitar el bloqueo de pantalla). */
    fun leer(nombre: String): String? = prefs.getString(nombre, null)?.let { runCatching { descifrar(it) }.getOrNull() }

    @Synchronized
    fun borrar(nombre: String) {
        prefs.edit(commit = true) { remove(nombre) }
        _guardadas.value = prefs.all.keys.toSet()
    }

    @Synchronized
    fun borrarTodas() {
        prefs.edit(commit = true) { clear() }
        _guardadas.value = emptySet()
    }

    private fun clave(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }

    private fun cifrar(texto: String): String {
        val c = Cipher.getInstance(TRANSFORMACION).apply { init(Cipher.ENCRYPT_MODE, clave()) }
        val cifrado = c.doFinal(texto.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(c.iv + cifrado, Base64.NO_WRAP)
    }

    private fun descifrar(guardado: String): String {
        val datos = Base64.decode(guardado, Base64.NO_WRAP)
        val c = Cipher.getInstance(TRANSFORMACION)
        c.init(Cipher.DECRYPT_MODE, clave(), GCMParameterSpec(128, datos, 0, IV))
        return c.doFinal(datos, IV, datos.size - IV).toString(Charsets.UTF_8)
    }

    companion object {
        private const val ARCHIVO = "claves_nube"
        private const val ALIAS = "vozclara_claves_nube"
        private const val TRANSFORMACION = "AES/GCM/NoPadding"
        private const val IV = 12
        fun nombreCuenta(proveedor: String) = "$proveedor#cuenta"
    }
}
