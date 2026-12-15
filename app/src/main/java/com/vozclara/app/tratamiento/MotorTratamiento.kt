package com.vozclara.app.tratamiento

import android.content.Context
import com.vozclara.app.datos.archivos.ArchivosAudio
import com.vozclara.app.datos.bd.Audio
import com.vozclara.app.datos.bd.OperacionTratamiento
import com.vozclara.app.datos.bd.TratamientoDao
import com.vozclara.app.datos.bd.VersionTratada
import com.vozclara.app.motores.audio.DecodificadorAudio
import com.vozclara.app.motores.audio.EscritorWav
import com.vozclara.app.motores.audio.FuenteMedia
import com.vozclara.app.motores.audio.GeneradorOnda
import com.vozclara.nativo.Dsp
import com.vozclara.nativo.OyenteDsp
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.vozclara.app.reproductor.ControlReproductor
import com.vozclara.app.reproductor.VersionAudio
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

/** El render no se pudo hacer (archivo ilegible, sin espacio…). */
class ErrorTratamiento(mensaje: String) : Exception(mensaje)

/** Audio decodificado a PCM float32 intercalado sin cabecera (.f32), el formato del DSP. */
class PcmCrudo(val archivo: File, val frecuencia: Int, val canales: Int) {
    val muestras: Long get() = archivo.length() / 4 / canales
    val duracionMs: Long get() = muestras * 1000 / frecuencia
}

/**
 * Tratamiento local (docs/02_ARQUITECTURA.md › Editor de onda y tratamiento por tramos): decodifica, aplica las
 * operaciones activas en orden con el DSP en C++ (cada una sobre su tramo, con fundidos de unión) y guarda la
 * versión tratada (`tratado_<firma>.wav` + `onda_<firma>.bin`). Si la versión vigente es un prefijo de la cadena,
 * parte de ella y solo aplica las operaciones nuevas.
 */
@Singleton
class MotorTratamiento @Inject constructor(
    @ApplicationContext private val contexto: Context,
    private val archivos: ArchivosAudio,
    private val dao: TratamientoDao,
    private val control: ControlReproductor,
) {
    private val cache: File get() = File(contexto.cacheDir, "tratamiento").apply { mkdirs() }

    fun archivoVersion(v: VersionTratada): File = archivos.absoluta(v.ruta)
    fun ondaVersion(audioId: Long, firma: String): File = File(archivos.carpeta(audioId), "onda_$firma.bin")

    /**
     * Renderiza la cadena activa de [audio]. Devuelve la versión vigente (null si no hay operaciones: se borra la tratada).
     * [progreso] recibe (0–1, índice de la operación en curso o −1 al decodificar/guardar).
     */
    suspend fun render(audio: Audio, progreso: (Float, Int) -> Unit, cancelado: () -> Boolean): VersionTratada? {
        val ops = dao.activas(audio.id)
        if (ops.isEmpty()) { borrarVersiones(audio.id); return null }
        val firmas = ops.indices.map { firma(ops.subList(0, it + 1)) }
        val final = firmas.last()
        val actual = dao.version(audio.id)?.takeIf { archivoVersion(it).exists() }
        if (actual?.firmaCadena == final) return actual
        // Siempre desde el original: partir del WAV de 16 bits de la versión anterior haría que el resultado dependiera
        // del historial (recortes a ±1 y recuantización acumulados).
        val desde = 0
        val trabajo = File(cache, "render_${audio.id}").apply { deleteRecursively(); mkdirs() }
        try {
            val pasosTotales = ops.drop(desde).sumOf { op -> Herramienta.de(op.tipo)?.let { h -> h.pasos(Herramienta.completar(h, valores(op))).size } ?: 0 }
            val pesoTotal = 1f + pasosTotales + 0.5f
            var hecho = 0f
            val origen = archivos.absoluta(audio.rutaOriginal)
            var pcm = decodificar(origen, File(trabajo, "a.f32"), null, null, { p -> progreso(p / pesoTotal, -1) }, cancelado)
            hecho += 1f
            var otro = File(trabajo, "b.f32")
            for (i in desde until ops.size) {
                val op = ops[i]
                val h = Herramienta.de(op.tipo) ?: continue
                if (h.necesitaSeleccion && op.tramoInicioMs == null) continue
                val quitados = mutableListOf<LongArray>()
                for (paso in h.pasos(Herramienta.completar(h, valores(op)))) {
                    val base = hecho
                    val r = Dsp.aplicar(
                        pcm.archivo.path, otro.path, pcm.frecuencia, pcm.canales, paso.tipo, paso.parametros,
                        op.tramoInicioMs?.let { it * pcm.frecuencia / 1000 } ?: -1L,
                        op.tramoFinMs?.let { it * pcm.frecuencia / 1000 } ?: -1L,
                        (op.fundidoMs.coerceIn(0, 1000) * pcm.frecuencia / 1000),
                        OyenteDsp { f -> progreso((base + f) / pesoTotal, i); !cancelado() },
                    )
                    when {
                        r[0] == Dsp.CANCELADO -> throw CancellationException()
                        r[0] < 0 -> throw ErrorTratamiento("DSP ${paso.tipo}: ${r[0]}")
                    }
                    if (h.cambiaDuracion) quitados += MapaTiempos.deMuestras(r, pcm.frecuencia).quitados
                    val sig = PcmCrudo(otro, pcm.frecuencia, pcm.canales)
                    otro = pcm.archivo
                    pcm = sig
                    hecho += 1f
                }
                if (h.cambiaDuracion) dao.guardarQuitados(op.id, MapaTiempos(quitados).aJson())
            }
            if (cancelado()) throw CancellationException()
            val wav = File(archivos.carpeta(audio.id), "tratado_$final.wav")
            val onda = ondaVersion(audio.id, final)
            escribirWav(pcm, wav, onda, cancelado) { p -> progreso((hecho + 0.5f * p) / pesoTotal, -1) }
            val v = VersionTratada(
                audioId = audio.id, ruta = archivos.relativa(wav), firmaCadena = final,
                duracionMs = pcm.duracionMs, frecuencia = pcm.frecuencia, canales = pcm.canales,
            )
            // Si mientras tanto se deshizo o restauró, esta versión ya no corresponde a la cadena: no se guarda.
            if (!dao.sustituirSiVigente(v) { firma(dao.activas(audio.id)) }) {
                wav.delete(); onda.delete()
                throw CancellationException()
            }
            antesDeBorrar(audio.id, final)
            limpiarArchivos(audio.id, final)
            return dao.version(audio.id)
        } finally {
            trabajo.deleteRecursively()
        }
    }

    /** Analiza el ámbito [desdeMs, hastaMs) del original o de la versión tratada. */
    fun analizar(fuente: File, desdeMs: Long?, hastaMs: Long?, cancelado: () -> Boolean, progreso: (Float) -> Unit = {}): AnalisisAudio? {
        val dir = File(cache, "analisis_${System.nanoTime()}").apply { mkdirs() }
        try {
            val pcm = decodificar(fuente, File(dir, "a.f32"), desdeMs, hastaMs, { progreso(it * 0.5f) }, cancelado)
            return AnalisisAudio.de(Dsp.analizar(pcm.archivo.path, pcm.frecuencia, pcm.canales, -1, -1) { f -> progreso(0.5f + f * 0.5f); !cancelado() })
        } finally {
            dir.deleteRecursively()
        }
    }

    /**
     * Antes de borrar los archivos de una versión tratada: si el reproductor tiene cargada otra versión tratada de este
     * audio, se para (ExoPlayer vuelve a abrir el archivo al buscar y fallaría con el archivo borrado).
     */
    private suspend fun antesDeBorrar(audioId: Long, firmaNueva: String?) = withContext(Dispatchers.Main) {
        val e = control.estado.value ?: return@withContext
        if (e.audioId == audioId && e.version == VersionAudio.TRATADO && (firmaNueva == null || !e.ruta.contains(firmaNueva))) control.parar()
    }

    suspend fun borrarVersiones(audioId: Long) {
        antesDeBorrar(audioId, null)
        dao.borrarVersiones(audioId)
        limpiarArchivos(audioId, null)
    }

    private fun limpiarArchivos(audioId: Long, conservar: String?) {
        archivos.carpeta(audioId).listFiles()?.forEach { f ->
            val n = f.name
            val esTratado = (n.startsWith("tratado_") && n.endsWith(".wav")) || (n.startsWith("onda_") && n != ArchivosAudio.NOMBRE_ONDA)
            if (esTratado && (conservar == null || !n.contains(conservar))) f.delete()
        }
    }

    /** Decodifica [origen] (o solo [desdeMs, hastaMs)) a .f32 con su frecuencia y canales. */
    private fun decodificar(origen: File, destino: File, desdeMs: Long?, hastaMs: Long?, progreso: (Float) -> Unit, cancelado: () -> Boolean): PcmCrudo {
        val pistas = DecodificadorAudio.abrir(contexto, FuenteMedia.Archivo(origen))
        val durUs = pistas.duracionUs ?: 0L
        var fr = 0; var ch = 0
        var tramas = 0L
        var buf = ByteBuffer.allocate(0).order(ByteOrder.LITTLE_ENDIAN)
        var cancel = false
        BufferedOutputStream(FileOutputStream(destino), 1 shl 17).use { out ->
            DecodificadorAudio.decodificar(pistas) { m, n, f, c ->
                if (cancelado()) { cancel = true; return@decodificar false }
                fr = f; ch = c
                val tramasBloque = n / c
                val ini = desdeMs?.let { it * f / 1000 } ?: 0L
                val fin = hastaMs?.let { it * f / 1000 } ?: Long.MAX_VALUE
                val a = (ini - tramas).coerceIn(0, tramasBloque.toLong()).toInt()
                val b = (fin - tramas).coerceIn(0, tramasBloque.toLong()).toInt()
                if (b > a) {
                    val bytes = (b - a) * c * 4
                    if (buf.capacity() < bytes) buf = ByteBuffer.allocate(bytes).order(ByteOrder.LITTLE_ENDIAN)
                    buf.clear()
                    buf.asFloatBuffer().put(m, a * c, (b - a) * c)
                    out.write(buf.array(), 0, bytes)
                }
                tramas += tramasBloque
                if (durUs > 0) progreso((tramas * 1_000_000f / f / durUs).coerceIn(0f, 1f))
                tramas < fin
            }
        }
        if (cancel) throw CancellationException()
        if (fr <= 0 || ch <= 0) throw ErrorTratamiento("Sin audio")
        return PcmCrudo(destino, fr, ch)
    }

    private fun escribirWav(pcm: PcmCrudo, wav: File, onda: File, cancelado: () -> Boolean, progreso: (Float) -> Unit) {
        val tmp = File(wav.parentFile, wav.name + ".tmp")
        val escritor = EscritorWav(tmp, pcm.frecuencia, pcm.canales, 16)
        val gen = GeneradorOnda(pcm.frecuencia)
        val total = pcm.archivo.length().coerceAtLeast(1)
        var leidos = 0L
        try {
            BufferedInputStream(FileInputStream(pcm.archivo), 1 shl 17).use { inp ->
                val bytes = ByteArray(4 * pcm.canales * 8192)
                val fl = FloatArray(pcm.canales * 8192)
                while (true) {
                    var n = 0
                    while (n < bytes.size) { val r = inp.read(bytes, n, bytes.size - n); if (r < 0) break; n += r }
                    if (n <= 0) break
                    n -= n % (4 * pcm.canales)
                    ByteBuffer.wrap(bytes, 0, n).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(fl, 0, n / 4)
                    escritor.escribir(fl, n / 4)
                    gen.anadir(fl, n / 4, pcm.canales)
                    leidos += n
                    progreso(leidos.toFloat() / total)
                    if (cancelado()) throw CancellationException()
                }
            }
        } catch (e: Throwable) {
            runCatching { escritor.cerrar() }; tmp.delete()
            throw e
        }
        escritor.cerrar()
        gen.escribir(onda)
        if (!tmp.renameTo(wav)) { tmp.copyTo(wav, overwrite = true); tmp.delete() }
    }

    companion object {
        fun valores(op: OperacionTratamiento): FloatArray = Herramienta.valoresDeJson(op.parametrosJson)

        /** Firma de una cadena (cambia si cambia cualquier operación, sus valores o su tramo). */
        fun firma(ops: List<OperacionTratamiento>): String {
            val md = MessageDigest.getInstance("SHA-1")
            for (o in ops) md.update("${o.id}|${o.tipo}|${o.parametrosJson}|${o.tramoInicioMs}|${o.tramoFinMs}|${o.fundidoMs};".toByteArray())
            return md.digest().take(6).joinToString("") { String.format(java.util.Locale.ROOT, "%02x", it) }
        }
    }
}
