package com.vozclara.app.datos.copia

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.hilt.work.HiltWorker
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkInfo
import kotlinx.coroutines.withTimeoutOrNull
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.vozclara.app.R
import com.vozclara.app.comun.EstadoGlobal
import com.vozclara.app.datos.ajustes.AjustesCopia
import com.vozclara.app.datos.ajustes.FrecuenciaCopia
import com.vozclara.app.reproductor.ControlReproductor
import com.vozclara.app.trabajos.ColaTrabajos
import com.vozclara.app.trabajos.Notificaciones
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/**
 * Exporta o importa una copia de seguridad en primer plano (con progreso), o hace la copia automática periódica en la
 * carpeta elegida, conservando las N últimas.
 */
@HiltWorker
class CopiaWorker @AssistedInject constructor(
    @Assisted contexto: Context,
    @Assisted parametros: WorkerParameters,
    private val copia: CopiaSeguridad,
    private val global: EstadoGlobal,
    private val reproductor: ControlReproductor,
) : CoroutineWorker(contexto, parametros) {

    private val idNotificacion = 7100
    private var ultimo = 0L

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val modo = inputData.getString(CLAVE_MODO) ?: MODO_AUTO
        val titulo = texto(if (modo == MODO_IMPORTAR) R.string.copia_notif_importando else R.string.copia_notif_exportando)
        runCatching { setForeground(primerPlano(titulo, -1f)) }
        try {
            when (modo) {
                MODO_EXPORTAR -> {
                    val uri = Uri.parse(inputData.getString(CLAVE_URI))
                    val salida = applicationContext.contentResolver.openOutputStream(uri, "w") ?: error("sin salida")
                    salida.use { copia.exportar(it, inputData.getBoolean(CLAVE_MODELOS, false)) { p -> informar(titulo, p) } }
                    global.cambiarCopiaYEsperar { it.copy(ultima = System.currentTimeMillis(), ultimoError = null) }
                    avisar(R.string.copia_lista_titulo, texto(R.string.copia_lista_texto))
                }
                MODO_IMPORTAR -> {
                    val uri = Uri.parse(inputData.getString(CLAVE_URI))
                    val reemplazar = inputData.getBoolean(CLAVE_REEMPLAZAR, false)
                    val tam = runCatching {
                        applicationContext.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length }
                    }.getOrNull() ?: 0L
                    val entrada = applicationContext.contentResolver.openInputStream(uri) ?: error("sin entrada")
                    val r = entrada.use {
                        copia.importar(it, reemplazar, antesDeReemplazar = {
                            // Nada debe estar usando los audios que se van a borrar.
                            val wm = WorkManager.getInstance(applicationContext)
                            wm.cancelAllWorkByTag(ColaTrabajos.ETIQUETA).result.get()
                            // Esperar (máx. 30 s) a que los trabajos en marcha paren de verdad antes de borrar filas.
                            withTimeoutOrNull(30_000) {
                                wm.getWorkInfosByTagFlow(ColaTrabajos.ETIQUETA).first { l -> l.none { it.state == WorkInfo.State.RUNNING } }
                            }
                            withContext(Dispatchers.Main) { reproductor.parar() }
                            global.cambiarAudioActivo(null)
                        }, progreso = { p -> informar(titulo, p) }, tamanoTotal = tam)
                    }
                    avisar(R.string.copia_importada_titulo, applicationContext.resources.getQuantityString(R.plurals.copia_importada_texto, r.anadidos, r.anadidos, r.repetidos))
                }
                else -> automatica()
            }
            Result.success()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            val msg = when ((e as? ErrorCopia)?.motivo) {
                ErrorCopia.Motivo.NO_ES_COPIA -> texto(R.string.copia_error_no_es)
                ErrorCopia.Motivo.VERSION_NUEVA -> texto(R.string.copia_error_version)
                ErrorCopia.Motivo.DANADA -> texto(R.string.copia_error_danada)
                ErrorCopia.Motivo.SIN_ESPACIO -> texto(R.string.copia_error_espacio)
                null -> texto(R.string.copia_error_generico)
            }
            com.vozclara.app.comun.RegistroErrores.anotar(applicationContext, "Copia ($modo)", e)
            if (modo != MODO_IMPORTAR) runCatching { global.cambiarCopiaYEsperar { it.copy(ultimoError = msg) } }
            avisar(if (modo == MODO_IMPORTAR) R.string.copia_error_importar else R.string.copia_error_exportar, msg)
            Result.failure(workDataOf(CLAVE_ERROR to msg))
        } finally {
            // El permiso persistente sobre el archivo elegido solo hacía falta mientras durara el trabajo.
            if (modo != MODO_AUTO) inputData.getString(CLAVE_URI)?.let { u ->
                val f = Intent.FLAG_GRANT_READ_URI_PERMISSION or (if (modo == MODO_EXPORTAR) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0)
                runCatching { applicationContext.contentResolver.releasePersistableUriPermission(Uri.parse(u), f) }
            }
        }
    }

    /** Copia automática en la carpeta elegida y borrado de las más antiguas. */
    private suspend fun automatica() {
        val a = global.ajustes.filterNotNull().first().copia
        if (a.frecuencia == FrecuenciaCopia.NUNCA) return
        val arbol = Uri.parse(a.carpeta ?: error("sin carpeta"))
        val r = applicationContext.contentResolver
        val padre = DocumentsContract.buildDocumentUriUsingTree(arbol, DocumentsContract.getTreeDocumentId(arbol))
        val nombre = CopiaSeguridad.nombreArchivo(System.currentTimeMillis())
        val doc = DocumentsContract.createDocument(r, padre, "application/zip", nombre) ?: error("no se pudo crear")
        try {
            r.openOutputStream(doc, "w")?.use { copia.exportar(it, a.incluirModelos) { p -> informar(texto(R.string.copia_notif_exportando), p) } }
                ?: error("sin salida")
        } catch (e: Throwable) {
            runCatching { DocumentsContract.deleteDocument(r, doc) }
            throw e
        }
        global.cambiarCopiaYEsperar { it.copy(ultima = System.currentTimeMillis(), ultimoError = null) }
        // Conservar las N últimas (los nombres llevan la fecha: el orden alfabético es el cronológico).
        val hijos = DocumentsContract.buildChildDocumentsUriUsingTree(arbol, DocumentsContract.getTreeDocumentId(arbol))
        val copias = mutableListOf<Pair<String, String>>()
        r.query(hijos, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val n = c.getString(1).orEmpty()
                if (n.startsWith(CopiaSeguridad.PREFIJO_NOMBRE) && n.endsWith(".zip")) copias += c.getString(0) to n
            }
        }
        copias.sortedByDescending { it.second }.drop(a.conservar.coerceAtLeast(1)).forEach { (id, _) ->
            runCatching { DocumentsContract.deleteDocument(r, DocumentsContract.buildDocumentUriUsingTree(arbol, id)) }
        }
    }

    /** Se llama desde el bucle de copia (no suspendible): avance como mucho cada 0,7 s. */
    private fun informar(titulo: String, p: Float) {
        val ahora = System.currentTimeMillis()
        if (ahora - ultimo < 700) return
        ultimo = ahora
        setProgressAsync(workDataOf(CLAVE_PROGRESO to p))
        runCatching { setForegroundAsync(primerPlano(titulo, p)) }
    }

    override suspend fun getForegroundInfo() = primerPlano(texto(R.string.copia_notif_exportando), -1f)

    private fun primerPlano(titulo: String, p: Float) = Notificaciones.primerPlano(
        applicationContext, id, idNotificacion, titulo, if (p >= 0) "${(p * 100).toInt()} %" else "", p,
        R.drawable.ic_notif_descargar, null, procesoMedia = false,
    )

    private fun avisar(titulo: Int, textoAviso: String) =
        Notificaciones.avisar(applicationContext, idNotificacion + 1, texto(titulo), textoAviso, R.drawable.ic_notif_descargar)

    private fun texto(res: Int): String = applicationContext.getString(res)

    companion object {
        const val CLAVE_MODO = "modo"
        const val CLAVE_URI = "uri"
        const val CLAVE_MODELOS = "modelos"
        const val CLAVE_REEMPLAZAR = "reemplazar"
        const val CLAVE_PROGRESO = "progreso"
        const val CLAVE_ERROR = "error"
        const val MODO_EXPORTAR = "exportar"
        const val MODO_IMPORTAR = "importar"
        const val MODO_AUTO = "auto"
        /** Nombre único del trabajo manual (exportar o importar): solo uno a la vez. */
        const val TRABAJO_MANUAL = "copia_manual"
        const val TRABAJO_AUTO = "copia_auto"

        fun exportar(contexto: Context, uri: Uri, incluirModelos: Boolean) = encolarManual(
            contexto, workDataOf(CLAVE_MODO to MODO_EXPORTAR, CLAVE_URI to uri.toString(), CLAVE_MODELOS to incluirModelos),
        )

        fun importar(contexto: Context, uri: Uri, reemplazar: Boolean) = encolarManual(
            contexto, workDataOf(CLAVE_MODO to MODO_IMPORTAR, CLAVE_URI to uri.toString(), CLAVE_REEMPLAZAR to reemplazar),
        )

        private fun encolarManual(contexto: Context, datos: androidx.work.Data) {
            val p = OneTimeWorkRequestBuilder<CopiaWorker>().setInputData(datos)
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST).build()
            WorkManager.getInstance(contexto).enqueueUniqueWork(TRABAJO_MANUAL, ExistingWorkPolicy.KEEP, p)
        }

        /** Programa (o quita) la copia automática según los ajustes. */
        fun programar(contexto: Context, a: AjustesCopia) {
            val wm = WorkManager.getInstance(contexto)
            if (a.frecuencia == FrecuenciaCopia.NUNCA || a.carpeta == null) { wm.cancelUniqueWork(TRABAJO_AUTO); return }
            val dias = if (a.frecuencia == FrecuenciaCopia.DIARIA) 1L else 7L
            val p = PeriodicWorkRequestBuilder<CopiaWorker>(dias, TimeUnit.DAYS)
                .setInputData(workDataOf(CLAVE_MODO to MODO_AUTO))
                .setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).setRequiresStorageNotLow(true).build())
                .build()
            wm.enqueueUniquePeriodicWork(TRABAJO_AUTO, ExistingPeriodicWorkPolicy.UPDATE, p)
        }
    }
}
