package com.vozclara.app.motores.modelos

import android.content.Context
import com.vozclara.app.R
import com.vozclara.app.comun.Formato
import com.vozclara.escritorio.ui.textoRAsync
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

/** Estado de un modelo local en este equipo (mismo tipo que en Android). */
sealed interface EstadoModelo {
    data object NoDescargado : EstadoModelo
    data class EnCola(val parcialBytes: Long) : EstadoModelo
    data class Descargando(val leidos: Long, val total: Long) : EstadoModelo {
        val fraccion: Float get() = if (total > 0) (leidos.toFloat() / total).coerceIn(0f, 1f) else 0f
    }
    data object Verificando : EstadoModelo
    data object Descargado : EstadoModelo
    data class Error(val mensaje: String) : EstadoModelo
}

/**
 * Versión de escritorio del gestor de modelos de Android (misma API y mismas carpetas relativas: `modelos/whisper` dentro de
 * la carpeta de datos). En vez de WorkManager, las descargas son corrutinas de la app (una a la vez por modelo; hasta 2
 * a la vez), con reanudación (Range), comprobación del SHA-256 y paquetes .zip/.tar.bz2 (Paquetes, compartido).
 * [huellaElegida] y [segmentacionElegida]: lo elegido en Ajustes › Hablantes (E5).
 */
class GestorModelos(
    private val contexto: Context,
    private val huellaElegida: () -> String? = { null },
    private val segmentacionElegida: () -> String? = { null },
) {
    val catalogo: Catalogo by lazy { CatalogoModelos.leer(contexto) }
    private val alcance = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val enMarcha = HashMap<String, Job>()
    private val turnos = kotlinx.coroutines.sync.Semaphore(2)
    private val vivos = MutableStateFlow<Map<String, EstadoModelo>>(emptyMap())
    private val _estados = MutableStateFlow<Map<String, EstadoModelo>>(emptyMap())
    val estados: StateFlow<Map<String, EstadoModelo>> get() { if (_estados.value.isEmpty()) refrescar(); return _estados }

    /** Modelo Silero (ggml) para el VAD de whisper.cpp, copiado de los assets una vez (whisper lo abre por ruta). */
    fun vadWhisper(): File? = synchronized(this) {
        runCatching {
            val destino = File(contexto.noBackupFilesDir, VAD_WHISPER)
            if (!destino.exists()) {
                destino.parentFile?.mkdirs()
                val tmp = File(destino.path + ".tmp")
                contexto.assets.open(VAD_WHISPER).use { i -> tmp.outputStream().use { o -> i.copyTo(o) } }
                if (!tmp.renameTo(destino)) { tmp.delete(); return@runCatching null }
            }
            destino
        }.getOrNull()
    }

    fun carpeta(): File = File(contexto.filesDir, "modelos/whisper").apply { mkdirs() }
    private fun extension(id: String) = if (catalogo.llm.any { it.id == id }) "litertlm" else "bin"
    fun archivo(id: String): File = if (modelo(id)?.multiarchivo == true) File(carpeta(), id) else File(carpeta(), "$id.${extension(id)}")
    fun parcial(id: String): File = File(carpeta(), "$id.${extension(id)}.parcial")
    fun descomprimiendo(id: String): File = File(carpeta(), "$id.tmp")
    fun archivoDe(id: String, nombre: String): File = File(archivo(id), nombre)
    fun parcialDe(id: String, nombre: String): File = File(archivo(id), "$nombre.parcial")

    fun bytesDescargados(id: String): Long {
        val m = modelo(id) ?: return 0L
        if (m.paquete != null) return if (instalado(id)) m.bytes else parcial(id).length()
        if (!m.multiarchivo) return parcial(id).length()
        return m.archivos.sumOf { a -> archivoDe(id, a.nombre).takeIf { it.isFile && it.length() == a.bytes }?.length() ?: parcialDe(id, a.nombre).length() }
    }
    fun modelo(id: String): ModeloWhisper? = catalogo.todos.firstOrNull { it.id == id }

    val huella: ModeloWhisper? get() =
        huellaElegida()?.let { modelo(it) }?.takeIf { it in catalogo.hablantes && !it.esSegmentacion && instalado(it.id) }
            ?: CatalogoModelos.huellaPredeterminada(catalogo)

    val segmentacion: ModeloWhisper? get() =
        segmentacionElegida()?.let { modelo(it) }?.takeIf { it.esSegmentacion && instalado(it.id) }

    fun archivoPrincipal(m: ModeloWhisper): File = if (m.archivoPrincipal.isBlank()) archivo(m.id) else File(archivo(m.id), m.archivoPrincipal)

    fun instalado(id: String): Boolean {
        val m = modelo(id) ?: return false
        if (m.paquete != null) return File(archivo(id), MARCA_PAQUETE).isFile
        if (m.multiarchivo) return m.archivos.all { a -> archivoDe(id, a.nombre).let { it.isFile && it.length() == a.bytes } }
        val f = archivo(id)
        return f.isFile && f.length() == m.bytes
    }

    fun instalados(): List<ModeloWhisper> = catalogo.whisper.filter { instalado(it.id) }
    fun instaladosWhisper(): List<ModeloWhisper> = instalados().filter { it.esWhisper }
    fun instaladosVivo(): List<ModeloWhisper> = catalogo.vivo.filter { instalado(it.id) } + instaladosWhisper()
    fun bytesOcupados(): Long = carpeta().walkTopDown().filter { it.isFile }.sumOf { it.length() }

    /** Recalcula el estado de todos los modelos (archivos en disco + descargas en marcha). */
    fun refrescar() {
        val v = vivos.value
        _estados.value = catalogo.todos.associate { m ->
            m.id to (v[m.id]?.takeIf { it !is EstadoModelo.Error || !instalado(m.id) } ?: if (instalado(m.id)) EstadoModelo.Descargado else EstadoModelo.NoDescargado)
        }
    }

    private fun poner(id: String, e: EstadoModelo?) {
        vivos.update { if (e == null) it - id else it + (id to e) }
        refrescar()
    }

    fun descargar(id: String) {
        val m = modelo(id) ?: return
        synchronized(enMarcha) {
            if (enMarcha[id]?.isActive == true || instalado(id)) return
            poner(id, EstadoModelo.EnCola(bytesDescargados(id)))
            enMarcha[id] = alcance.launch {
                try {
                    turnos.acquire()
                    try { trabajar(m) } finally { turnos.release() }
                } catch (e: CancellationException) {
                    poner(id, null)
                    throw e
                } finally {
                    synchronized(enMarcha) { if (enMarcha[id] === coroutineContext[Job]) enMarcha.remove(id) }
                }
            }
        }
    }

    /** Cancela la descarga; lo ya descargado se conserva para reanudar. */
    fun cancelar(id: String) { synchronized(enMarcha) { enMarcha.remove(id) }?.cancel(); poner(id, null) }

    suspend fun borrar(id: String) = withContext(Dispatchers.IO) {
        cancelar(id)
        archivo(id).deleteRecursively(); parcial(id).delete(); descomprimiendo(id).deleteRecursively()
        refrescar()
    }

    /** Espera a que termine la descarga de [id] (pruebas). */
    suspend fun esperar(id: String) { synchronized(enMarcha) { enMarcha[id] }?.join() }

    private suspend fun fallo(id: String, recurso: Int, vararg args: Any) { poner(id, EstadoModelo.Error(textoRAsync(recurso, *args))) }

    private suspend fun trabajar(m: ModeloWhisper) {
        val id = m.id
        val necesario = (m.bytes - bytesDescargados(id)).coerceAtLeast(0L) + MARGEN_ESPACIO
        val libre = carpeta().usableSpace
        if (libre in 1 until necesario) return fallo(id, R.string.modelo_error_espacio_descarga, Formato.tamano(necesario))
        var intentos = 0
        while (true) {
            try {
                when {
                    m.paquete != null -> descargarPaquete(m, m.paquete)
                    m.multiarchivo -> descargarVarios(m)
                    else -> descargarUno(m)
                }
                return
            } catch (e: IOException) {
                // Como WorkManager en Android: hasta 5 intentos con espera creciente.
                if (++intentos >= 5) return fallo(id, R.string.modelo_error_red)
                delay(2_000L shl intentos)
            } catch (e: ErrorModelo) {
                return fallo(id, e.recurso, *e.args)
            }
        }
    }

    private class ErrorModelo(val recurso: Int, vararg val args: Any) : Exception()

    private suspend fun descargarUno(m: ModeloWhisper) {
        val parcial = parcial(m.id)
        descargar(m, parcial)
        poner(m.id, EstadoModelo.Verificando)
        val hash = sha256(parcial)
        coroutineContext.ensureActive()
        if (!hash.equals(m.sha256, ignoreCase = true)) { parcial.delete(); throw ErrorModelo(R.string.modelo_error_verificacion) }
        val destino = archivo(m.id)
        destino.delete()
        if (!parcial.renameTo(destino)) throw ErrorModelo(R.string.modelo_error_guardar)
        poner(m.id, null)
    }

    private suspend fun descargarVarios(m: ModeloWhisper) {
        val dir = archivo(m.id).apply { mkdirs() }
        var previos = 0L
        for (a in m.archivos) {
            val destino = File(dir, a.nombre)
            if (destino.isFile && destino.length() == a.bytes) { previos += a.bytes; continue }
            destino.parentFile?.mkdirs()
            val parcial = parcialDe(m.id, a.nombre)
            descargar(m, parcial, a.url, a.bytes, previos)
            poner(m.id, EstadoModelo.Verificando)
            val hash = sha256(parcial)
            coroutineContext.ensureActive()
            if (!hash.equals(a.sha256, ignoreCase = true)) { parcial.delete(); throw ErrorModelo(R.string.modelo_error_verificacion) }
            destino.delete()
            if (!parcial.renameTo(destino)) throw ErrorModelo(R.string.modelo_error_guardar)
            previos += a.bytes
        }
        if (!instalado(m.id)) throw ErrorModelo(R.string.modelo_error_guardar)
        poner(m.id, null)
    }

    private suspend fun descargarPaquete(m: ModeloWhisper, p: PaqueteModelo) {
        val parcial = parcial(m.id)
        descargar(m, parcial, p.url, m.bytes)
        poner(m.id, EstadoModelo.Verificando)
        if (!sha256(parcial).equals(p.sha256, ignoreCase = true)) { parcial.delete(); throw ErrorModelo(R.string.modelo_error_verificacion) }
        coroutineContext.ensureActive()
        val tmp = descomprimiendo(m.id)
        tmp.deleteRecursively(); tmp.mkdirs()
        val necesario = parcial.length() * 5 / 2
        if (tmp.usableSpace in 1 until necesario) { tmp.deleteRecursively(); throw ErrorModelo(R.string.modelo_error_espacio, Formato.tamano(necesario)) }
        val trabajo = coroutineContext[Job]
        try {
            Paquetes.descomprimir(parcial, p.formato, p.carpeta, tmp) { trabajo?.ensureActive() }
        } catch (e: IOException) {
            tmp.deleteRecursively(); parcial.delete(); throw ErrorModelo(R.string.modelo_error_guardar)
        }
        File(tmp, MARCA_PAQUETE).writeText(p.sha256)
        val destino = archivo(m.id)
        destino.deleteRecursively()
        if (!tmp.renameTo(destino)) { tmp.deleteRecursively(); throw ErrorModelo(R.string.modelo_error_guardar) }
        parcial.delete()
        poner(m.id, null)
    }

    private suspend fun descargar(m: ModeloWhisper, parcial: File, url: String = m.url, bytes: Long = m.bytes, previos: Long = 0L) {
        var desde = if (parcial.exists()) parcial.length() else 0L
        if (desde > bytes) { parcial.delete(); desde = 0L }
        if (desde == bytes) return
        parcial.parentFile?.mkdirs()
        val peticion = Request.Builder().url(url).apply { if (desde > 0) header("Range", "bytes=$desde-") }.build()
        val llamada = cliente.newCall(peticion)
        // Cancelar la corrutina corta la conexión (si no, read() bloquearía hasta el tiempo de espera).
        val vigia = coroutineContext[Job]?.invokeOnCompletion { if (it != null) llamada.cancel() }
        try {
            llamada.execute().use { r ->
                if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
                val anadir = r.code == 206 && desde > 0
                if (!anadir) desde = 0L
                FileOutputStream(parcial, anadir).use { salida ->
                    val entrada = r.body.byteStream()
                    val buf = ByteArray(256 * 1024)
                    var leidos = desde
                    var ultimo = 0L
                    while (true) {
                        coroutineContext.ensureActive()
                        val n = entrada.read(buf)
                        if (n < 0) break
                        salida.write(buf, 0, n)
                        leidos += n
                        val ahora = System.currentTimeMillis()
                        if (ahora - ultimo > 300) { ultimo = ahora; poner(m.id, EstadoModelo.Descargando(previos + leidos, m.bytes)) }
                    }
                    if (leidos < bytes) throw IOException("Descarga incompleta")
                }
            }
        } catch (e: IOException) {
            coroutineContext.ensureActive()
            throw e
        } finally { vigia?.dispose() }
    }

    companion object {
        const val VAD_WHISPER = "vad/ggml-silero-v6.2.0.bin"
        const val MARCA_PAQUETE = ".instalado"
        private const val MARGEN_ESPACIO = 100L shl 20
        private val cliente by lazy {
            OkHttpClient.Builder().connectTimeout(30, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).followRedirects(true).build()
        }
        fun sha256(f: File): String {
            val md = MessageDigest.getInstance("SHA-256")
            f.inputStream().use { e -> val b = ByteArray(1 shl 20); while (true) { val n = e.read(b); if (n < 0) break; md.update(b, 0, n) } }
            return md.digest().joinToString("") { String.format(java.util.Locale.ROOT, "%02x", it) }
        }
    }
}
