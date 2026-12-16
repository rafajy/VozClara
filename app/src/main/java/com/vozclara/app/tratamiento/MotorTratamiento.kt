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
import com.vozclara.app.motores.mejora.ModeloMejora
import com.vozclara.app.motores.mejora.MotorMejoraVoz
import java.io.RandomAccessFile
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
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
    private val mejora: MotorMejoraVoz,
) {
    val cache: File get() = File(contexto.cacheDir, "tratamiento").apply { mkdirs() }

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
                    val r = aplicarPaso(
                        pcm, otro, paso,
                        op.tramoInicioMs?.let { it * pcm.frecuencia / 1000 } ?: -1L,
                        op.tramoFinMs?.let { it * pcm.frecuencia / 1000 } ?: -1L,
                        (op.fundidoMs.coerceIn(0, 1000).toLong() * pcm.frecuencia / 1000),
                    ) { f -> progreso((base + f) / pesoTotal, i); !cancelado() }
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

    /**
     * Aplica un paso de [pcm] a [destino] sobre el tramo [inicio, fin) en muestras (inicio < 0 = todo). Devuelve lo mismo
     * que [Dsp.aplicar]. La mejora por IA ([TipoDsp.IA]) se hace aquí con sherpa-onnx; el resto, en C++.
     */
    fun aplicarPaso(pcm: PcmCrudo, destino: File, paso: PasoDsp, inicio: Long, fin: Long, fundido: Long, oyente: OyenteDsp): LongArray {
        if (paso.tipo != TipoDsp.IA) {
            return Dsp.aplicar(pcm.archivo.path, destino.path, pcm.frecuencia, pcm.canales, paso.tipo, paso.parametros, inicio, fin, fundido.toInt(), oyente)
        }
        return try {
            if (aplicarIa(pcm, destino, paso.parametros, inicio.takeIf { it >= 0 }, fin.takeIf { inicio >= 0 }, fundido, oyente)) longArrayOf(Dsp.OK)
            else longArrayOf(Dsp.CANCELADO)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            android.util.Log.w("VozClaraTratar", "Mejora por IA: ${e.javaClass.simpleName}")
            longArrayOf(-10L)
        }
    }

    /**
     * Mejora de voz por IA por trozos de 10 s con 1 s de contexto a cada lado y fundido de 0,25 s entre trozos (memoria
     * constante en audios largos; el fundido evita chasquidos en las uniones). Mezcla [v][1] del resultado con el original y
     * lo une al tramo con la misma curva de igual ganancia que el DSP en C++. Fuera del tramo (más 1 s) copia tal cual.
     */
    private fun aplicarIa(pcm: PcmCrudo, salida: File, v: FloatArray, ini: Long?, fin: Long?, fundido: Long, oyente: OyenteDsp): Boolean {
        val fs = pcm.frecuencia; val ch = pcm.canales; val total = pcm.muestras
        val a = ini?.coerceIn(0, total) ?: 0L
        val b = fin?.coerceIn(a, total) ?: total
        val ra = if (ini == null) 0L else (a - fs).coerceAtLeast(0)
        val rb = if (fin == null) total else (b + fs).coerceAtMost(total)
        val mezcla = v.getOrElse(1) { 1f }.coerceIn(0f, 1f)
        val nucleo = fs * 10L; val contexto = fs.toLong(); val cf = fs / 4
        val f = if (ini == null) 0L else fundido.coerceAtMost((b - a) / 2)
        mejora.cargar(ModeloMejora.de(v.getOrElse(0) { 0f }), v.getOrElse(2) { 0f }).use { red ->
            RandomAccessFile(pcm.archivo, "r").use { raf ->
                BufferedOutputStream(FileOutputStream(salida), 1 shl 17).use { out ->
                    copiarTramas(raf, out, 0, ra, ch)
                    var cola: Array<FloatArray>? = null
                    var s = ra
                    while (s < rb) {
                        val e = min(s + nucleo, rb)
                        val ca = max(0L, s - contexto); val cb = min(total, e + contexto)
                        val x = leerTramas(raf, ca, cb, ch)
                        val n = (cb - ca).toInt()
                        val proc = Array(ch) { c -> red.procesar(FloatArray(n) { i -> x[i * ch + c] }, fs) }
                        val m = (e - s).toInt()
                        val buf = FloatArray(m * ch)
                        for (i in 0 until m) {
                            val t = s + i; val k = (t - ca).toInt()
                            val w = if (ini == null) 1f else pesoTramo(t, a, b, f)
                            for (c in 0 until ch) {
                                var y = proc[c][k]
                                val anterior = cola
                                if (anterior != null && i < cf) { val u = (i + 0.5f) / cf; y = anterior[c][i] * (1 - u) + y * u }
                                val orig = x[k * ch + c]
                                val tratado = orig + (y - orig) * mezcla
                                buf[i * ch + c] = orig + (tratado - orig) * w
                            }
                        }
                        escribirFloats(out, buf)
                        cola = if (e < rb) Array(ch) { c -> FloatArray(cf) { j -> proc[c].getOrElse((e + j - ca).toInt()) { 0f } } } else null
                        s = e
                        if (!oyente.progreso(((s - ra).toFloat() / (rb - ra).coerceAtLeast(1)).coerceIn(0f, 1f))) return false
                    }
                    copiarTramas(raf, out, rb, total, ch)
                }
            }
        }
        return true
    }

    /** Peso del tratado en [t]: 0 fuera de [a, b), rampa seno² de [f] muestras en cada borde (como tramos.cpp). */
    private fun pesoTramo(t: Long, a: Long, b: Long, f: Long): Float {
        if (t < a || t >= b) return 0f
        if (f <= 0) return 1f
        var u = 1.0
        if (t < a + f) u = (t - a + 0.5) / f
        if (t >= b - f) u = min(u, (b - t - 0.5) / f)
        val x = sin(u.coerceIn(0.0, 1.0) * PI / 2)
        return (x * x).toFloat()
    }

    private fun leerTramas(raf: RandomAccessFile, desde: Long, hasta: Long, ch: Int): FloatArray {
        val n = ((hasta - desde) * ch).toInt()
        val bytes = ByteArray(n * 4)
        raf.seek(desde * ch * 4)
        raf.readFully(bytes)
        val r = FloatArray(n)
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(r)
        return r
    }

    private fun copiarTramas(raf: RandomAccessFile, out: java.io.OutputStream, desde: Long, hasta: Long, ch: Int) {
        if (hasta <= desde) return
        raf.seek(desde * ch * 4)
        var quedan = (hasta - desde) * ch * 4
        val buf = ByteArray(1 shl 16)
        while (quedan > 0) {
            val r = raf.read(buf, 0, min(buf.size.toLong(), quedan).toInt())
            if (r <= 0) break
            out.write(buf, 0, r); quedan -= r
        }
    }

    private fun escribirFloats(out: java.io.OutputStream, v: FloatArray) {
        val bb = ByteBuffer.allocate(v.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        bb.asFloatBuffer().put(v)
        out.write(bb.array())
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
    fun decodificar(origen: File, destino: File, desdeMs: Long?, hastaMs: Long?, progreso: (Float) -> Unit, cancelado: () -> Boolean): PcmCrudo {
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
