package com.vozclara.app.datos.copia

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.os.Build
import androidx.sqlite.db.SupportSQLiteDatabase
import com.vozclara.app.datos.archivos.ArchivosAudio
import com.vozclara.app.datos.bd.BaseDatos
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.coroutineContext

/** Cabecera de una copia (`manifiesto.json` dentro del ZIP). */
@Serializable
data class Manifiesto(
    val formato: String = FORMATO,
    val version: Int = 1,
    val versionBd: Int,
    val creadaEn: Long,
    val audios: Int,
    val incluyeModelos: Boolean,
    val app: String = "",
) {
    companion object { const val FORMATO = "vozclara-copia" }
}

/** Resultado de importar: audios añadidos y los que ya estaban (fusionar no los duplica). */
data class ResultadoImportar(val anadidos: Int, val repetidos: Int)

class ErrorCopia(val motivo: Motivo) : Exception(motivo.name) {
    enum class Motivo { NO_ES_COPIA, VERSION_NUEVA, DANADA, SIN_ESPACIO }
}

/**
 * Copia de seguridad (docs/01_ESPECIFICACION.md §9.3): un ZIP con la base de datos, los audios (originales, ondas y
 * versiones tratadas; no las cachés de 16 kHz, que se regeneran), los perfiles de tratamiento y, si se pide, los modelos.
 * No incluye ajustes ni claves (las claves están cifradas con una llave del Keystore que no sale del móvil).
 *
 * Importar: **fusionar** añade los audios que no estén ya (mismo nombre, fecha y duración) con ids nuevos;
 * **reemplazar** borra antes todos los audios. En los dos casos se copian fila a fila y se renumeran los ids, así que
 * vale una copia de una versión anterior de la base de datos.
 */
@Singleton
class CopiaSeguridad @Inject constructor(
    @ApplicationContext private val contexto: Context,
    private val bd: BaseDatos,
    private val archivos: ArchivosAudio,
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    // ── Exportar ──

    suspend fun exportar(salida: OutputStream, incluirModelos: Boolean, progreso: (Float) -> Unit): Manifiesto = withContext(Dispatchers.IO) {
        // Carpeta propia de cada exportación (la manual y la automática pueden coincidir).
        val tmp = File(contexto.cacheDir, "copia/" + java.util.UUID.randomUUID()).apply { mkdirs() }
        try {
            val instantanea = File(tmp, NOMBRE_BD)
            instantaneaBd(instantanea)
            val raiz = archivos.raiz
            val ficheros = buildList {
                File(raiz, "audios").walkTopDown()
                    .onEnter { it == File(raiz, "audios") || !it.name.startsWith(".") }
                    .filter { it.isFile && it.name != ArchivosAudio.NOMBRE_PCM16K && !it.name.startsWith(ArchivosAudio.PREFIJO_PCM16K_TRATADO) && !it.name.startsWith("reanudar_") }
                    .forEach { add(it) }
                File(raiz, PERFILES).takeIf { it.isFile }?.let { add(it) }
                if (incluirModelos) File(raiz, "modelos").walkTopDown().filter { it.isFile && !it.name.endsWith(".parcial") }.forEach { add(it) }
            }
            val total = (ficheros.sumOf { it.length() } + instantanea.length()).coerceAtLeast(1)
            var hecho = 0L
            val audios = bd.openHelper.readableDatabase.query("SELECT COUNT(*) FROM audio").use { if (it.moveToFirst()) it.getInt(0) else 0 }
            val m = Manifiesto(
                versionBd = BaseDatos.VERSION, creadaEn = System.currentTimeMillis(), audios = audios, incluyeModelos = incluirModelos,
                app = com.vozclara.app.BuildConfig.VERSION_NAME,
            )
            ZipOutputStream(salida.buffered(1 shl 16)).use { zip ->
                zip.setLevel(Deflater.BEST_SPEED)
                zip.putNextEntry(ZipEntry(MANIFIESTO)); zip.write(json.encodeToString(Manifiesto.serializer(), m).toByteArray()); zip.closeEntry()
                val copiar = copiar@{ f: File, nombre: String ->
                    // Un archivo puede desaparecer entre listarlo y copiarlo (versión tratada rehecha, audio purgado).
                    val entrada = runCatching { f.inputStream() }.getOrNull() ?: return@copiar
                    zip.putNextEntry(ZipEntry(nombre).apply { time = f.lastModified() })
                    entrada.use { e ->
                        val buf = ByteArray(1 shl 16)
                        while (true) {
                            val n = e.read(buf); if (n < 0) break
                            zip.write(buf, 0, n); hecho += n
                            progreso(hecho.toFloat() / total)
                        }
                    }
                    zip.closeEntry()
                }
                copiar(instantanea, NOMBRE_BD)
                for (f in ficheros) {
                    coroutineContext.ensureActive()
                    copiar(f, "files/" + f.relativeTo(raiz).invariantSeparatorsPath)
                }
            }
            m
        } finally {
            tmp.deleteRecursively()
        }
    }

    /** Copia coherente de la base de datos aunque la app la esté usando (WAL). */
    private fun instantaneaBd(destino: File) {
        val db = bd.openHelper.writableDatabase
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            // SQLite ≥ 3.27 (Android 11+): copia compacta y consistente en una sola orden.
            db.execSQL("VACUUM INTO ?", arrayOf(destino.path))
        } else {
            db.query("PRAGMA wal_checkpoint(FULL)").use { it.moveToFirst() }
            contexto.getDatabasePath(BaseDatos.NOMBRE).copyTo(destino, overwrite = true)
        }
    }

    // ── Importar ──

    /** Lee solo el manifiesto (para preguntar fusionar/reemplazar con datos de la copia). */
    suspend fun leerManifiesto(entrada: InputStream): Manifiesto = withContext(Dispatchers.IO) {
        ZipInputStream(entrada.buffered()).use { zip ->
            var e = zip.nextEntry
            while (e != null && e.name != MANIFIESTO) e = zip.nextEntry
            if (e == null) throw ErrorCopia(ErrorCopia.Motivo.NO_ES_COPIA)
            leerManifiestoDe(zip.readBytes())
        }
    }

    private fun leerManifiestoDe(bytes: ByteArray): Manifiesto {
        val m = runCatching { json.decodeFromString(Manifiesto.serializer(), bytes.decodeToString()) }.getOrNull()
            ?: throw ErrorCopia(ErrorCopia.Motivo.NO_ES_COPIA)
        if (m.formato != Manifiesto.FORMATO) throw ErrorCopia(ErrorCopia.Motivo.NO_ES_COPIA)
        if (m.versionBd > BaseDatos.VERSION) throw ErrorCopia(ErrorCopia.Motivo.VERSION_NUEVA)
        return m
    }

    /**
     * Importa una copia. [antesDeReemplazar] se llama justo antes de borrar los datos actuales (para parar la cola y
     * el reproductor). [progreso]: 0–0,8 al descomprimir, 0,8–1 al copiar los datos.
     */
    suspend fun importar(
        entrada: InputStream, reemplazar: Boolean, antesDeReemplazar: suspend () -> Unit, progreso: (Float) -> Unit,
        tamanoTotal: Long = 0,
    ): ResultadoImportar = withContext(Dispatchers.IO) {
        val staging = archivos.carpetaTemporal(ArchivosAudio.PREFIJO_COPIA)
        try {
            var manifiesto: Manifiesto? = null
            var leidos = 0L
            ZipInputStream(entrada.buffered(1 shl 16)).use { zip ->
                while (true) {
                    coroutineContext.ensureActive()
                    val e = zip.nextEntry ?: break
                    if (e.isDirectory) continue
                    if (e.name == MANIFIESTO) { manifiesto = leerManifiestoDe(zip.readBytes()); continue }
                    val destino = File(staging, e.name).canonicalFile
                    // Nada fuera de la carpeta temporal (ZIP con «../»).
                    if (!destino.path.startsWith(staging.canonicalPath + File.separator)) throw ErrorCopia(ErrorCopia.Motivo.DANADA)
                    destino.parentFile?.mkdirs()
                    try {
                        destino.outputStream().use { s ->
                            val buf = ByteArray(1 shl 16)
                            while (true) {
                                val n = zip.read(buf); if (n < 0) break
                                s.write(buf, 0, n); leidos += n
                                if (tamanoTotal > 0) progreso(0.8f * (leidos.toFloat() / tamanoTotal).coerceAtMost(1f))
                            }
                        }
                    } catch (x: java.io.IOException) {
                        if (contexto.filesDir.usableSpace < (1L shl 20)) throw ErrorCopia(ErrorCopia.Motivo.SIN_ESPACIO)
                        throw x
                    }
                }
            }
            if (manifiesto == null) throw ErrorCopia(ErrorCopia.Motivo.NO_ES_COPIA)
            val bdCopia = File(staging, NOMBRE_BD).takeIf { it.isFile } ?: throw ErrorCopia(ErrorCopia.Motivo.DANADA)
            progreso(0.8f)
            if (reemplazar) antesDeReemplazar()
            val origen = runCatching { SQLiteDatabase.openDatabase(bdCopia.path, null, SQLiteDatabase.OPEN_READONLY) }
                .getOrElse { throw ErrorCopia(ErrorCopia.Motivo.DANADA) }
            val mapaAudios: Map<Long, Long>
            var repetidos = 0
            val audiosCopia = File(staging, "files/audios")
            // Carpetas de audio que había antes (para «Reemplazar»): se borran solo cuando la base de datos ya está confirmada.
            val anteriores = File(archivos.raiz, "audios").listFiles()?.filter { it.isDirectory && !it.name.startsWith(".") }.orEmpty()
            origen.use { o ->
                // Los archivos se colocan dentro de la transacción: si algo falla, la BD vuelve atrás y las carpetas
                // movidas regresan a la temporal. Los ids son AUTOINCREMENT, así que nunca pisan una carpeta existente.
                val r = fusionarBd(o, reemplazar) { mapa -> colocarCarpetas(audiosCopia, mapa) }
                mapaAudios = r.first; repetidos = r.second
            }
            progreso(0.9f)
            if (reemplazar) {
                val nuevas = mapaAudios.values.map { it.toString() }.toSet()
                anteriores.filter { it.name !in nuevas }.forEach { it.deleteRecursively() }
            }
            File(staging, "files/$PERFILES").takeIf { it.isFile }?.let { p ->
                val actual = File(archivos.raiz, PERFILES)
                if (reemplazar || !actual.exists()) p.copyTo(actual, overwrite = true)
            }
            File(staging, "files/modelos").takeIf { it.isDirectory }?.walkTopDown()?.filter { it.isFile }?.forEach { f ->
                val destino = File(archivos.raiz, "modelos/" + f.relativeTo(File(staging, "files/modelos")).invariantSeparatorsPath)
                if (!destino.exists() || destino.length() != f.length()) {
                    destino.parentFile?.mkdirs()
                    if (!f.renameTo(destino)) f.copyTo(destino, overwrite = true)
                }
            }
            progreso(1f)
            ResultadoImportar(mapaAudios.size, repetidos)
        } finally {
            staging.deleteRecursively()
        }
    }

    /**
     * Mueve audios/<viejo> de la copia a audios/<nuevo>. Si falla a medias, deshace lo movido y relanza (la transacción
     * de la BD vuelve atrás).
     */
    private fun colocarCarpetas(audiosCopia: File, mapa: Map<Long, Long>) {
        val movidas = mutableListOf<Pair<File, File>>()
        try {
            for ((viejo, nuevo) in mapa) {
                val desde = File(audiosCopia, viejo.toString())
                if (!desde.isDirectory) continue
                val hasta = archivos.carpeta(nuevo)
                if (hasta.exists()) hasta.deleteRecursively() // restos huérfanos de un id que la BD no tiene
                if (!desde.renameTo(hasta)) { desde.copyRecursively(hasta, overwrite = true); desde.deleteRecursively() }
                movidas += desde to hasta
            }
        } catch (e: Throwable) {
            for ((desde, hasta) in movidas.asReversed()) {
                if (!hasta.renameTo(desde)) hasta.deleteRecursively()
            }
            throw e
        }
    }

    /** Copia las filas de la copia a la base de datos actual renumerando ids. Devuelve (mapa de audios, repetidos). */
    private fun fusionarBd(o: SQLiteDatabase, reemplazar: Boolean, antesDeConfirmar: (Map<Long, Long>) -> Unit): Pair<Map<Long, Long>, Int> {
        val mapaAudio = mutableMapOf<Long, Long>()
        var repetidos = 0
        bd.runInTransaction(Runnable {
            val d = bd.openHelper.writableDatabase
            if (reemplazar) {
                // Borrar los audios arrastra (ON DELETE CASCADE) transcripciones, resúmenes, chat, tratamientos…
                d.execSQL("DELETE FROM audio")
                d.execSQL("DELETE FROM etiqueta")
                d.execSQL("DELETE FROM voz_conocida")
            }
            val tablasOrigen = tablas(o)
            fun hay(t: String) = t in tablasOrigen

            // Etiquetas: por nombre (únicas).
            val mapaEtiqueta = mutableMapOf<Long, Long>()
            if (hay("etiqueta")) filas(o, "etiqueta") { cv ->
                val viejo = cv.getAsLong("id") ?: return@filas
                val nombre = cv.getAsString("nombre") ?: return@filas
                val existente = d.query("SELECT id FROM etiqueta WHERE nombre = ?", arrayOf(nombre)).use { if (it.moveToFirst()) it.getLong(0) else null }
                mapaEtiqueta[viejo] = existente ?: run { cv.remove("id"); insertar(d, "etiqueta", cv) }
            }
            // Voces conocidas: se omiten las que ya están (mismo nombre y fecha).
            val mapaVoz = mutableMapOf<Long, Long>()
            if (hay("voz_conocida")) filas(o, "voz_conocida") { cv ->
                val viejo = cv.getAsLong("id") ?: return@filas
                val existente = d.query(
                    "SELECT id FROM voz_conocida WHERE nombre = ? AND creadaEn = ?",
                    arrayOf(cv.getAsString("nombre"), cv.getAsLong("creadaEn") ?: 0L),
                ).use { if (it.moveToFirst()) it.getLong(0) else null }
                mapaVoz[viejo] = existente ?: run { cv.remove("id"); insertar(d, "voz_conocida", cv) }
            }
            // Audios: se omiten los que ya están (mismo nombre, fecha y duración).
            filas(o, "audio") { cv ->
                val viejo = cv.getAsLong("id") ?: return@filas
                val ya = d.query(
                    "SELECT id FROM audio WHERE nombre = ? AND creadoEn = ? AND duracionMs = ?",
                    arrayOf(cv.getAsString("nombre"), cv.getAsLong("creadoEn") ?: 0L, cv.getAsLong("duracionMs") ?: 0L),
                ).use { it.moveToFirst() }
                if (ya) { repetidos++; return@filas }
                cv.remove("id")
                val ruta = cv.getAsString("rutaOriginal").orEmpty()
                val nuevo = insertar(d, "audio", cv)
                d.execSQL("UPDATE audio SET rutaOriginal = ? WHERE id = ?", arrayOf<Any>(rehacerRuta(ruta, viejo, nuevo), nuevo))
                mapaAudio[viejo] = nuevo
            }
            fun deAudio(cv: ContentValues): Boolean {
                val n = cv.getAsLong("audioId")?.let { mapaAudio[it] } ?: return false
                cv.put("audioId", n); return true
            }
            if (hay("audio_etiqueta")) filas(o, "audio_etiqueta") { cv ->
                val e = cv.getAsLong("etiquetaId")?.let { mapaEtiqueta[it] } ?: return@filas
                if (deAudio(cv)) { cv.put("etiquetaId", e); insertar(d, "audio_etiqueta", cv, ignorar = true) }
            }
            if (hay("estado_simulado")) filas(o, "estado_simulado") { cv -> if (deAudio(cv)) insertar(d, "estado_simulado", cv, ignorar = true) }
            for (t in listOf("marcador", "operacion_tratamiento", "mensaje_chat")) {
                if (hay(t)) filas(o, t) { cv -> if (deAudio(cv)) { cv.remove("id"); insertar(d, t, cv) } }
            }
            if (hay("version_tratada")) filas(o, "version_tratada") { cv ->
                val viejo = cv.getAsLong("audioId") ?: return@filas
                if (!deAudio(cv)) return@filas
                cv.put("ruta", rehacerRuta(cv.getAsString("ruta").orEmpty(), viejo, cv.getAsLong("audioId")!!))
                cv.remove("id"); insertar(d, "version_tratada", cv)
            }
            val mapaTrans = mutableMapOf<Long, Long>()
            if (hay("transcripcion")) filas(o, "transcripcion") { cv ->
                val viejo = cv.getAsLong("id") ?: return@filas
                // Una transcripción a medias en la copia está incompleta: no se importa.
                if ((cv.getAsInteger("enCurso") ?: 0) != 0) return@filas
                if (!deAudio(cv)) return@filas
                cv.remove("id")
                mapaTrans[viejo] = insertar(d, "transcripcion", cv)
            }
            val mapaHablante = mutableMapOf<Long, Long>()
            if (hay("hablante")) filas(o, "hablante") { cv ->
                val viejo = cv.getAsLong("id") ?: return@filas
                val t = cv.getAsLong("transcripcionId")?.let { mapaTrans[it] } ?: return@filas
                cv.put("transcripcionId", t)
                cv.getAsLong("vozConocidaId")?.let { v -> mapaVoz[v]?.let { cv.put("vozConocidaId", it) } ?: cv.putNull("vozConocidaId") }
                cv.remove("id"); mapaHablante[viejo] = insertar(d, "hablante", cv)
            }
            if (hay("segmento")) filas(o, "segmento") { cv ->
                val t = cv.getAsLong("transcripcionId")?.let { mapaTrans[it] } ?: return@filas
                cv.put("transcripcionId", t)
                cv.getAsLong("hablanteId")?.let { h -> mapaHablante[h]?.let { cv.put("hablanteId", it) } ?: cv.putNull("hablanteId") }
                cv.remove("id"); insertar(d, "segmento", cv)
            }
            if (hay("resumen")) filas(o, "resumen") { cv ->
                if (!deAudio(cv)) return@filas
                cv.getAsLong("transcripcionId")?.let { t -> mapaTrans[t]?.let { cv.put("transcripcionId", it) } ?: cv.putNull("transcripcionId") }
                cv.putNull("trabajoId")
                // Un resumen que estaba a medias al hacer la copia ya no tiene trabajo que lo termine.
                if (cv.getAsString("estado") == com.vozclara.app.datos.bd.Resumen.EN_CURSO) cv.put("estado", com.vozclara.app.datos.bd.Resumen.CANCELADO)
                cv.remove("id"); insertar(d, "resumen", cv)
            }
            antesDeConfirmar(mapaAudio)
        })
        return mapaAudio to repetidos
    }

    private fun tablas(o: SQLiteDatabase): Set<String> =
        o.rawQuery("SELECT name FROM sqlite_master WHERE type = 'table'", null).use { c -> buildSet { while (c.moveToNext()) add(c.getString(0)) } }

    private val columnasDestino = mutableMapOf<String, Set<String>>()

    private fun columnas(d: SupportSQLiteDatabase, tabla: String): Set<String> = columnasDestino.getOrPut(tabla) {
        d.query("PRAGMA table_info(`$tabla`)").use { c -> buildSet { while (c.moveToNext()) add(c.getString(c.getColumnIndexOrThrow("name"))) } }
    }

    /** Recorre las filas de [tabla] de la copia como ContentValues (solo columnas que existan también aquí). */
    private fun filas(o: SQLiteDatabase, tabla: String, accion: (ContentValues) -> Unit) {
        val d = bd.openHelper.writableDatabase
        val destino = columnas(d, tabla)
        o.rawQuery("SELECT * FROM `$tabla`", null).use { c ->
            while (c.moveToNext()) {
                val cv = ContentValues()
                for (i in 0 until c.columnCount) {
                    val nombre = c.getColumnName(i)
                    if (nombre !in destino) continue
                    when (c.getType(i)) {
                        Cursor.FIELD_TYPE_NULL -> cv.putNull(nombre)
                        Cursor.FIELD_TYPE_INTEGER -> cv.put(nombre, c.getLong(i))
                        Cursor.FIELD_TYPE_FLOAT -> cv.put(nombre, c.getDouble(i))
                        Cursor.FIELD_TYPE_BLOB -> cv.put(nombre, c.getBlob(i))
                        else -> cv.put(nombre, c.getString(i))
                    }
                }
                accion(cv)
            }
        }
    }

    private fun insertar(d: SupportSQLiteDatabase, tabla: String, cv: ContentValues, ignorar: Boolean = false): Long =
        d.insert(tabla, if (ignorar) SQLiteDatabase.CONFLICT_IGNORE else SQLiteDatabase.CONFLICT_ABORT, cv)

    companion object {
        const val MANIFIESTO = "manifiesto.json"
        const val NOMBRE_BD = "vozclara.db"
        const val PERFILES = "perfiles.json"

        /** `audios/<viejo>/x.m4a` → `audios/<nuevo>/x.m4a` (otras rutas se dejan igual). */
        fun rehacerRuta(ruta: String, viejo: Long, nuevo: Long): String {
            val prefijo = "audios/$viejo/"
            return if (ruta.startsWith(prefijo)) "audios/$nuevo/" + ruta.removePrefix(prefijo) else ruta
        }

        /** Nombre del archivo de una copia: `VozClara_copia_2026-12-16_1305.zip`. */
        fun nombreArchivo(instante: Long): String =
            "VozClara_copia_" + java.text.SimpleDateFormat("yyyy-MM-dd_HHmm", java.util.Locale.ROOT).format(java.util.Date(instante)) + ".zip"

        const val PREFIJO_NOMBRE = "VozClara_copia_"
    }
}
