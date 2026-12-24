package com.vozclara.app.motores.modelos

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.vozclara.app.R
import com.vozclara.app.comun.Formato
import com.vozclara.app.trabajos.Notificaciones
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

/**
 * Descarga un modelo del catálogo con reanudación (cabecera Range sobre `<id>.bin.parcial`),
 * verifica su SHA-256 y lo deja como `<id>.bin`. Si falla la red, WorkManager reintenta.
 */
@HiltWorker
class DescargaModeloWorker @AssistedInject constructor(
    @Assisted contexto: Context,
    @Assisted parametros: WorkerParameters,
    private val gestor: GestorModelos,
) : CoroutineWorker(contexto, parametros) {

    private val idNotificacion = 2000 + Math.floorMod(inputData.getString(CLAVE_ID)?.hashCode() ?: 0, 1000)
    /** Los avisos finales usan otro id: WorkManager borra la notificación de primer plano al terminar. */
    private val idAviso = idNotificacion + 10_000

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val id = inputData.getString(CLAVE_ID) ?: return@withContext Result.failure()
        val modelo = gestor.modelo(id) ?: return@withContext Result.failure()
        if (gestor.instalado(id)) return@withContext Result.success()
        runCatching { setForeground(info(modelo, 0L)) }
        // Auditoría c31: sin espacio, la escritura fallaba y tras 5 reintentos se decía «error de red». Se comprueba antes
        // (lo que falta por bajar más 100 MB de margen); lo ya descargado se conserva.
        val yaBajado = runCatching { gestor.bytesDescargados(id) }.getOrDefault(0L)
        val necesario = (modelo.bytes - yaBajado).coerceAtLeast(0L) + MARGEN_ESPACIO
        // Con la caché que Android puede liberar (getAllocatableBytes); si falla, el espacio libre sin más.
        val libre = gestor.archivo(id).parentFile?.apply { mkdirs() }?.let { dir ->
            runCatching {
                val sm = applicationContext.getSystemService(android.os.storage.StorageManager::class.java)
                sm.getAllocatableBytes(sm.getUuidForPath(dir))
            }.getOrElse { dir.usableSpace }
        } ?: 0L
        if (libre in 1 until necesario) return@withContext fallo(modelo, applicationContext.getString(R.string.modelo_error_espacio_descarga,
            android.text.format.Formatter.formatShortFileSize(applicationContext, necesario)))
        if (modelo.paquete != null) return@withContext try { descargarPaquete(modelo, modelo.paquete) } catch (e: IOException) {
            if (runAttemptCount < 5) Result.retry() else fallo(modelo, applicationContext.getString(R.string.modelo_error_red))
        }
        if (modelo.multiarchivo) return@withContext try { descargarVarios(modelo) } catch (e: IOException) {
            if (runAttemptCount < 5) Result.retry() else fallo(modelo, applicationContext.getString(R.string.modelo_error_red))
        }
        val parcial = gestor.parcial(id)
        try {
            descargar(modelo, parcial)
            setProgress(workDataOf(CLAVE_VERIFICANDO to true, CLAVE_LEIDOS to modelo.bytes))
            runCatching { setForeground(info(modelo, -1L)) }
            val hash = sha256(parcial)
            // Si se canceló (o se borró el modelo) mientras se comprobaba, no se guarda.
            coroutineContext.ensureActive()
            if (!hash.equals(modelo.sha256, ignoreCase = true)) {
                parcial.delete()
                return@withContext fallo(modelo, applicationContext.getString(R.string.modelo_error_verificacion))
            }
            val destino = gestor.archivo(id)
            destino.delete()
            if (!parcial.renameTo(destino)) return@withContext fallo(modelo, applicationContext.getString(R.string.modelo_error_guardar))
            gestor.refrescar()
            Notificaciones.avisar(applicationContext, idAviso, applicationContext.getString(R.string.modelo_descargado_titulo),
                modelo.nombre, R.drawable.ic_notif_descargar)
            Result.success()
        } catch (e: IOException) {
            if (runAttemptCount < 5) Result.retry() else fallo(modelo, applicationContext.getString(R.string.modelo_error_red))
        }
    }

    override suspend fun getForegroundInfo() =
        info(gestor.modelo(inputData.getString(CLAVE_ID).orEmpty()) ?: gestor.catalogo.whisper.first(), 0L)

    private fun fallo(m: ModeloWhisper, mensaje: String): Result {
        Notificaciones.avisar(applicationContext, idAviso, applicationContext.getString(R.string.modelo_error_titulo, m.nombre),
            mensaje, R.drawable.ic_notif_descargar)
        return Result.failure(workDataOf(CLAVE_ERROR to mensaje))
    }

    /**
     * Modelo de varios archivos (Parakeet, bloque 4): cada archivo se descarga con reanudación a `<id>/<nombre>.parcial`,
     * se verifica su SHA-256 y se renombra. Los ya completos se saltan. El progreso es el del total.
     */
    private suspend fun descargarVarios(m: ModeloWhisper): Result {
        val dir = gestor.archivo(m.id).apply { mkdirs() }
        var previos = 0L
        for (a in m.archivos) {
            val destino = File(dir, a.nombre)
            if (destino.isFile && destino.length() == a.bytes) { previos += a.bytes; continue }
            destino.parentFile?.mkdirs()
            val parcial = gestor.parcialDe(m.id, a.nombre)
            descargar(m, parcial, a.url, a.bytes, previos)
            setProgress(workDataOf(CLAVE_VERIFICANDO to true, CLAVE_LEIDOS to previos + a.bytes))
            runCatching { setForeground(info(m, -1L)) }
            val hash = sha256(parcial)
            coroutineContext.ensureActive()
            if (!hash.equals(a.sha256, ignoreCase = true)) {
                parcial.delete()
                return fallo(m, applicationContext.getString(R.string.modelo_error_verificacion))
            }
            destino.delete()
            if (!parcial.renameTo(destino)) return fallo(m, applicationContext.getString(R.string.modelo_error_guardar))
            previos += a.bytes
        }
        gestor.refrescar()
        if (!gestor.instalado(m.id)) return fallo(m, applicationContext.getString(R.string.modelo_error_guardar))
        Notificaciones.avisar(applicationContext, idAviso, applicationContext.getString(R.string.modelo_descargado_titulo),
            m.nombre, R.drawable.ic_notif_descargar)
        return Result.success()
    }

    /**
     * Corrección 11: modelo publicado solo comprimido (Vosk en `.zip`, el FastConformer transductor en `.tar.bz2`). Se
     * descarga con reanudación, se verifica el SHA-256 del paquete, se descomprime en `<id>.tmp/` quitando la carpeta raíz
     * (sin salir de ella: se rechazan rutas con «..») y se renombra a `<id>/` con la marca de instalado.
     */
    private suspend fun descargarPaquete(m: ModeloWhisper, p: PaqueteModelo): Result {
        val parcial = gestor.parcial(m.id)
        descargar(m, parcial, p.url, m.bytes)
        setProgress(workDataOf(CLAVE_VERIFICANDO to true, CLAVE_LEIDOS to m.bytes))
        runCatching { setForeground(info(m, -1L)) }
        if (!sha256(parcial).equals(p.sha256, ignoreCase = true)) {
            parcial.delete()
            return fallo(m, applicationContext.getString(R.string.modelo_error_verificacion))
        }
        coroutineContext.ensureActive()
        val tmp = gestor.descomprimiendo(m.id)
        tmp.deleteRecursively(); tmp.mkdirs()
        // Descomprimido ocupa hasta ≈2,5 veces el paquete (Vosk); sin espacio se conserva el paquete para reintentar.
        val necesario = parcial.length() * 5 / 2
        if (tmp.usableSpace in 1 until necesario) {
            tmp.deleteRecursively()
            return fallo(m, applicationContext.getString(R.string.modelo_error_espacio,
                android.text.format.Formatter.formatShortFileSize(applicationContext, necesario)))
        }
        try {
            Paquetes.descomprimir(parcial, p.formato, p.carpeta, tmp) { coroutineContext.ensureActive() }
        } catch (e: IOException) {
            tmp.deleteRecursively(); parcial.delete()
            return fallo(m, applicationContext.getString(R.string.modelo_error_guardar))
        }
        File(tmp, GestorModelos.MARCA_PAQUETE).writeText(p.sha256)
        val destino = gestor.archivo(m.id)
        destino.deleteRecursively()
        if (!tmp.renameTo(destino)) { tmp.deleteRecursively(); return fallo(m, applicationContext.getString(R.string.modelo_error_guardar)) }
        parcial.delete()
        gestor.refrescar()
        Notificaciones.avisar(applicationContext, idAviso, applicationContext.getString(R.string.modelo_descargado_titulo),
            m.nombre, R.drawable.ic_notif_descargar)
        return Result.success()
    }

    /** Descarga [url] ([bytes]) a [parcial] con reanudación; [previos]: bytes de archivos anteriores (para el progreso). */
    private suspend fun descargar(m: ModeloWhisper, parcial: File, url: String = m.url, bytes: Long = m.bytes, previos: Long = 0L) {
        var desde = if (parcial.exists()) parcial.length() else 0L
        if (desde > bytes) { parcial.delete(); desde = 0L }
        if (desde == bytes) return
        val peticion = Request.Builder().url(url).apply { if (desde > 0) header("Range", "bytes=$desde-") }.build()
        cliente.newCall(peticion).execute().use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            val anadir = r.code == 206 && desde > 0
            if (!anadir) desde = 0L
            val cuerpo = r.body
            FileOutputStream(parcial, anadir).use { salida ->
                val entrada = cuerpo.byteStream()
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
                    if (ahora - ultimo > 500) {
                        ultimo = ahora
                        setProgress(workDataOf(CLAVE_LEIDOS to previos + leidos))
                        runCatching { setForeground(info(m, previos + leidos)) }
                    }
                }
                if (leidos < bytes) throw IOException("Descarga incompleta")
            }
        }
    }

    private fun info(m: ModeloWhisper, leidos: Long) = Notificaciones.primerPlano(
        applicationContext, id, idNotificacion,
        applicationContext.getString(R.string.modelo_descargando_titulo, m.nombre),
        if (leidos < 0) applicationContext.getString(R.string.modelo_verificando)
        else applicationContext.getString(R.string.modelo_descargando_texto, Formato.tamano(applicationContext, leidos), Formato.tamano(applicationContext, m.bytes)),
        if (leidos < 0) -1f else leidos.toFloat() / m.bytes, R.drawable.ic_notif_descargar, procesoMedia = false,
    )

    companion object {
        const val CLAVE_ID = "id"
        const val CLAVE_LEIDOS = "leidos"
        const val CLAVE_VERIFICANDO = "verificando"
        const val CLAVE_ERROR = "error"
        private const val MARGEN_ESPACIO = 100L shl 20

        private val cliente by lazy {
            OkHttpClient.Builder().connectTimeout(30, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).followRedirects(true).build()
        }

        fun sha256(f: File): String {
            val md = MessageDigest.getInstance("SHA-256")
            f.inputStream().use { e -> val b = ByteArray(1 shl 20); while (true) { val n = e.read(b); if (n < 0) break; md.update(b, 0, n) } }
            return md.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
