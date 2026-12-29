package com.vozclara.escritorio.sistema

import com.vozclara.escritorio.datos.Carpetas
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * Bloqueo de VozClara en el PC (lo que en Android hacen la huella o el PIN del móvil): un PIN propio de la app. Se
 * guarda solo su huella PBKDF2 (SHA-256, 210 000 iteraciones, sal aleatoria) en `.pin_bloqueo` (permisos 600) de la
 * carpeta de datos. Lo que en Android abre el BiometricPrompt aquí publica una [Peticion] que la ventana muestra como
 * diálogo de PIN (crearlo la primera vez). Tras 5 fallos seguidos hay que esperar 30 s.
 */
object BloqueoEscritorio {
    /** Lo que muestra la ventana: crear un PIN nuevo (no hay) o pedirlo. */
    class Peticion(val titulo: String, val subtitulo: String, val crear: Boolean, internal val resultado: (Boolean) -> Unit)

    private val _peticion = MutableStateFlow<Peticion?>(null)
    val peticion: StateFlow<Peticion?> = _peticion.asStateFlow()

    /** La ventana está tapada por la pantalla de bloqueo (los atajos de teclado no actúan). */
    @Volatile var bloqueada = false

    private var fallos = 0
    private var esperaHasta = 0L

    private val archivo get() = File(Carpetas.datos, ".pin_bloqueo")

    /** Siempre se puede bloquear: si no hay PIN, se crea al activarlo. */
    fun disponible(): Boolean = true

    fun tienePin(): Boolean = archivo.isFile

    /** Pide desbloquear (o crear el PIN) y llama a [resultado] con true si se consiguió. */
    fun pedir(titulo: String, subtitulo: String, resultado: (Boolean) -> Unit) {
        _peticion.value?.resultado?.invoke(false)
        _peticion.value = Peticion(titulo, subtitulo, crear = !tienePin(), resultado)
    }

    fun cancelar() { _peticion.value?.let { _peticion.value = null; it.resultado(false) } }

    /** Segundos que faltan para poder volver a intentarlo (0 = ya se puede). */
    fun esperaS(): Int = ((esperaHasta - System.currentTimeMillis() + 999) / 1000).toInt().coerceAtLeast(0)

    /** Comprueba el PIN de la petición abierta; true si era correcto (y la cierra). */
    @Synchronized fun comprobar(pin: String): Boolean {
        if (esperaS() > 0) return false
        val ok = runCatching { verificar(pin, archivo.readText().trim()) }.getOrDefault(false)
        if (ok) { fallos = 0; terminar(true) }
        else if (++fallos >= 5) { fallos = 0; esperaHasta = System.currentTimeMillis() + 30_000 }
        return ok
    }

    /** Guarda [pin] como PIN nuevo y cierra la petición abierta como desbloqueada. */
    @Synchronized fun crear(pin: String) {
        require(valido(pin))
        val dir = archivo.parentFile.apply { mkdirs() }
        val tmp = File.createTempFile(".pin", ".tmp", dir)
        runCatching { Files.setPosixFilePermissions(tmp.toPath(), PosixFilePermissions.fromString("rw-------")) }
        tmp.writeText(huella(pin))
        Files.move(tmp.toPath(), archivo.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        terminar(true)
    }

    fun valido(pin: String) = pin.length in 4..12 && pin.all { it in '0'..'9' }

    /** Al desactivar el bloqueo en Ajustes no se borra el PIN (se reutiliza al volver a activarlo). */
    private fun terminar(ok: Boolean) { _peticion.value?.let { _peticion.value = null; it.resultado(ok) } }

    private const val ITERACIONES = 210_000

    internal fun huella(pin: String, sal: ByteArray = ByteArray(16).also { SecureRandom().nextBytes(it) }, iter: Int = ITERACIONES): String {
        val h = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(pin.toCharArray(), sal, iter, 256)).encoded
        return "pbkdf2-sha256:$iter:${sal.hex()}:${h.hex()}"
    }

    internal fun verificar(pin: String, guardado: String): Boolean {
        val p = guardado.split(':')
        if (p.size != 4 || p[0] != "pbkdf2-sha256") return false
        val esperado = huella(pin, p[2].bytes(), p[1].toInt())
        return MessageDigest.isEqual(esperado.toByteArray(), guardado.toByteArray())
    }

    private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }
    private fun String.bytes() = chunked(2).map { it.toInt(16).toByte() }.toByteArray()
}
