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
import com.vozclara.app.motores.mejora.RedMejora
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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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

/** No hay espacio para el render: hacen falta [necesarios] bytes libres y hay [libres]. */
class SinEspacioTratamiento(val necesarios: Long, val libres: Long) : Exception("sin espacio")

/** Audio decodificado a PCM float32 intercalado sin cabecera (.f32), el formato del DSP. */
class PcmCrudo(val archivo: File, val frecuencia: Int, val canales: Int) {
    val muestras: Long get() = archivo.length() / 4 / canales
    val duracionMs: Long get() = muestras * 1000 / frecuencia
}

/**
 * Tratamiento local (docs/02_ARQUITECTURA.md › Editor de onda y tratamiento por tramos): decodifica, aplica las
 * operaciones activas en orden con el DSP en C++ (cada una sobre su tramo, con fundidos de unión; los efectos por
 * muestras seguidos, en una sola pasada por el archivo) y guarda la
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
    suspend fun render(audio: Audio, progreso: (Float, Int) -> Unit, cancelado: () -> Boolean): VersionTratada? =
        // Un render a la vez: al sustituir un trabajo de tratar (REPLACE), el anterior aún termina su paso nativo y
        // escribiría en la misma carpeta y el mismo punto de control que el nuevo.
        turnoRender.withLock { renderSolo(audio, progreso, cancelado) }

    private suspend fun renderSolo(audio: Audio, progreso: (Float, Int) -> Unit, cancelado: () -> Boolean): VersionTratada? {
        val ops = dao.activas(audio.id)
        if (ops.isEmpty()) { borrarVersiones(audio.id); return null }
        val firmas = ops.indices.map { firma(ops.subList(0, it + 1)) }
        val final = firmas.last()
        val actual = dao.version(audio.id)?.takeIf { archivoVersion(it).exists() }
        if (actual?.firmaCadena == final) return actual
        // Nunca desde el WAV de 16 bits de la versión anterior (el resultado dependería del historial por los recortes a ±1
        // y la recuantización): desde el original o desde el punto de control en float32 (bloque 2, D2), que guarda el
        // audio tras el prefijo más largo de la cadena ya calculado. Añadir una operación al final solo calcula esa, y un
        // render parado por el sistema sigue desde la última operación terminada.
        val trabajo = File(cache, "render_${audio.id}")
        val punto = synchronized(enCurso) {
            enCurso += audio.id
            // Solo se guarda el punto de control del último audio tratado (un .f32 de 2 h en estéreo ocupa 2,8 GB).
            cache.listFiles()?.filter { it.name.startsWith(PREFIJO_RENDER) && it != trabajo && idRender(it) !in enCurso }?.forEach { it.deleteRecursively() }
            trabajo.mkdirs()
            PuntoTratamiento.leer(trabajo, firmas)
        }
        if (punto == null) trabajo.listFiles()?.forEach { it.deleteRecursively() }
        // Antes de decodificar: un audio largo necesita varios GB (dos .f32 + el WAV) y fallaría a mitad tras mucho rato.
        val necesarios = espacioNecesario(audio.duracionMs, audio.frecuencia, audio.canales) - (punto?.pcm?.archivo?.length() ?: 0L)
        // Incluye las cachés que Android puede liberar (de otras apps); si falla, el espacio libre sin más.
        val libres = runCatching {
            val sm = contexto.getSystemService(android.os.storage.StorageManager::class.java)
            val uuid = sm.getUuidForPath(cache)
            sm.getAllocatableBytes(uuid).also { asignables ->
                // Android solo vacía esas cachés si se le pide: sin esto el render podría quedarse sin sitio a mitad.
                @Suppress("UsableSpace")
                if (asignables >= necesarios && cache.usableSpace < necesarios) sm.allocateBytes(uuid, necesarios)
            }
        }.getOrDefault(cache.usableSpace)
        if (libres < necesarios) {
            synchronized(enCurso) { enCurso -= audio.id }
            trabajo.deleteRecursively()
            throw SinEspacioTratamiento(necesarios, libres)
        }
        try {
            val desde = punto?.hechas ?: 0
            if (punto != null) android.util.Log.i("VozClaraTratar", "Render desde el punto de control: $desde de ${ops.size} operaciones")
            val pasos = pasosRender(ops, desde)
            val pesoTotal = (if (punto == null) 1f else 0f) + pasos.size + 0.5f
            var hecho = 0f
            val quitadosOp = HashMap<Int, MutableList<LongArray>>()
            // Bloque 4: tiempo de cada etapa en el registro (VozClaraTratar), para ver dónde se va el tiempo en el móvil.
            var marca = System.nanoTime()
            fun tiempo(que: String) {
                val ahora = System.nanoTime()
                android.util.Log.i("VozClaraTratar", "$que: ${(ahora - marca) / 1_000_000} ms")
                marca = ahora
            }
            var pcm = punto?.pcm ?: run {
                val origen = archivos.absoluta(audio.rutaOriginal)
                decodificar(origen, File(trabajo, "a.f32"), null, null, { p -> progreso(p / pesoTotal, -1) }, cancelado).also {
                    hecho += 1f
                    PuntoTratamiento.guardar(trabajo, PuntoTratamiento.ORIGINAL, it)
                    tiempo("Decodificar (${it.duracionMs / 1000} s, ${it.frecuencia} Hz, ${it.canales} canales)")
                }
            }
            var otro = File(trabajo, if (pcm.archivo.name == "a.f32") "b.f32" else "a.f32")
            var k = 0
            while (k < pasos.size) {
                // Bloque 3 (D1): los efectos por muestras seguidos van en una sola lectura y escritura del archivo.
                val grupo = grupoEncadenable(pasos, k, pcm.frecuencia, pcm.canales)
                val base = hecho
                // Un grupo puede escribir sobre el archivo del punto de control: deja de valer.
                PuntoTratamiento.invalidarSiUsa(trabajo, otro)
                val r = if (grupo.size >= 2) {
                    longArrayOf(Dsp.aplicarCadena(
                        pcm.archivo.path, otro.path, pcm.frecuencia, pcm.canales,
                        IntArray(grupo.size) { grupo[it].paso.tipo }, Array(grupo.size) { grupo[it].paso.parametros },
                        LongArray(grupo.size) { grupo[it].inicio(pcm.frecuencia) }, LongArray(grupo.size) { grupo[it].fin(pcm.frecuencia) },
                        IntArray(grupo.size) { grupo[it].fundido(pcm.frecuencia).toInt() },
                    ) { f ->
                        val opEnCurso = grupo[(f * grupo.size).toInt().coerceIn(0, grupo.size - 1)].indice
                        progreso((base + f * grupo.size) / pesoTotal, opEnCurso); !cancelado()
                    })
                } else {
                    val p = pasos[k]
                    aplicarPaso(pcm, otro, p.paso, p.inicio(pcm.frecuencia), p.fin(pcm.frecuencia), p.fundido(pcm.frecuencia)) { f ->
                        progreso((base + f) / pesoTotal, p.indice); !cancelado()
                    }
                }
                val ultimoPaso = pasos[k + grupo.size.coerceAtLeast(1) - 1]
                when {
                    r[0] == Dsp.CANCELADO -> throw CancellationException()
                    r[0] < 0 -> throw ErrorTratamiento("DSP ${ultimoPaso.paso.tipo}: ${r[0]}")
                }
                if (grupo.isEmpty() && pasos[k].h.cambiaDuracion) quitadosOp.getOrPut(pasos[k].indice) { mutableListOf() } += MapaTiempos.deMuestras(r, pcm.frecuencia).quitados
                tiempo(if (grupo.size >= 2) "Cadena de ${grupo.size} efectos (tipos ${grupo.joinToString { it.paso.tipo.toString() }})" else "Paso tipo ${pasos[k].paso.tipo}")
                val sig = PcmCrudo(otro, pcm.frecuencia, pcm.canales)
                otro = pcm.archivo
                pcm = sig
                hecho += grupo.size.coerceAtLeast(1)
                k += grupo.size.coerceAtLeast(1)
                if (ultimoPaso.ultimoDeSuOperacion) {
                    val i = ultimoPaso.indice
                    if (ultimoPaso.h.cambiaDuracion) dao.guardarQuitados(ops[i].id, MapaTiempos(quitadosOp.remove(i).orEmpty()).aJson())
                    PuntoTratamiento.guardar(trabajo, firmas[i], pcm)
                }
            }
            if (cancelado()) throw CancellationException()
            val wav = File(archivos.carpeta(audio.id), "tratado_$final.wav")
            val onda = ondaVersion(audio.id, final)
            escribirWav(pcm, wav, onda, cancelado) { p -> progreso((hecho + 0.5f * p) / pesoTotal, -1) }
            tiempo("Guardar WAV y onda")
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
            // Se conserva el punto de control (el .f32 de la cadena hecha) y se borra el resto.
            PuntoTratamiento.soloPunto(trabajo)
            synchronized(enCurso) { enCurso -= audio.id }
        }
    }

    /** Un paso del DSP de la operación [indice] de la cadena, con su tramo. */
    class PasoRender(val indice: Int, val op: OperacionTratamiento, val h: Herramienta, val paso: PasoDsp, val ultimoDeSuOperacion: Boolean) {
        fun inicio(fs: Int): Long = op.tramoInicioMs?.let { it * fs / 1000 } ?: -1L
        fun fin(fs: Int): Long = op.tramoFinMs?.let { it * fs / 1000 } ?: -1L
        fun fundido(fs: Int): Long = op.fundidoMs.coerceIn(0, 1000).toLong() * fs / 1000
    }

    /** Los pasos del DSP de las operaciones [desde]… en orden (sin las que no se pueden aplicar). */
    private fun pasosRender(ops: List<OperacionTratamiento>, desde: Int): List<PasoRender> = buildList {
        for (i in desde until ops.size) {
            val op = ops[i]
            val h = Herramienta.de(op.tipo) ?: continue
            if (h.necesitaSeleccion && op.tramoInicioMs == null) continue
            val ps = h.pasos(Herramienta.completar(h, valores(op)))
            ps.forEachIndexed { j, p -> add(PasoRender(i, op, h, p, j == ps.lastIndex)) }
        }
    }

    /**
     * Pasos seguidos desde [k] que pueden ir en una sola pasada (D1): efectos por muestras del DSP en C++ que no cambian
     * la duración; solo el primero puede necesitar análisis previo. Vacío si el paso [k] no es encadenable.
     */
    private fun grupoEncadenable(pasos: List<PasoRender>, k: Int, fs: Int, ch: Int): List<PasoRender> {
        if (!encadenable(pasos[k])) return emptyList()
        var fin = k + 1
        while (fin < pasos.size && encadenable(pasos[fin]) && !Dsp.necesitaAnalisis(pasos[fin].paso.tipo, pasos[fin].paso.parametros, fs, ch)) fin++
        return pasos.subList(k, fin)
    }

    /**
     * Aplica un paso de [pcm] a [destino] sobre el tramo [inicio, fin) en muestras (inicio < 0 = todo). Devuelve lo mismo
     * que [Dsp.aplicar]. La mejora por IA ([TipoDsp.IA]) se hace aquí ([MotorMejoraVoz]: DPDFNet en C++ o sherpa-onnx); el resto, en C++.
     */
    fun aplicarPaso(pcm: PcmCrudo, destino: File, paso: PasoDsp, inicio: Long, fin: Long, fundido: Long, oyente: OyenteDsp): LongArray {
        if (paso.tipo != TipoDsp.IA) {
            return Dsp.aplicar(pcm.archivo.path, destino.path, pcm.frecuencia, pcm.canales, paso.tipo, paso.parametros, inicio, fin, fundido.toInt(), oyente)
        }
        // Corrección 8: velocidad real de la IA (pantalla, núcleos, calor) en el registro de rendimiento.
        val medida = com.vozclara.app.comun.RegistroRendimiento.empezar(contexto, "Mejora de voz por IA")
        val info = InfoIa()
        var bien = false
        return try {
            // Bloque 4: los hilos de las redes heredan la afinidad (todos los núcleos permitidos: trozos independientes).
            if (com.vozclara.app.motores.asr.Cpu.enNucleosRapidos(MAX_REDES_IA, "ia", soloGrandes = false) { n ->
                    info.redes = n
                    aplicarIa(pcm, destino, paso.parametros, inicio.takeIf { it >= 0 }, fin.takeIf { inicio >= 0 }, fundido, oyente, n, info)
                }) longArrayOf(Dsp.OK).also { bien = true }
            else longArrayOf(Dsp.CANCELADO)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            android.util.Log.w("VozClaraTratar", "Mejora por IA: ${e.javaClass.simpleName}")
            longArrayOf(-10L)
        } finally {
            val muestras = if (inicio >= 0) (fin - inicio).coerceAtLeast(0) else pcm.muestras
            val modelo = mejora.resolver(ModeloMejora.de(paso.parametros.getOrElse(0) { 0f }))
            medida.terminar(
                if (bien) muestras * 1000L / pcm.frecuencia.coerceAtLeast(1) else 0L, info.redes,
                "$modelo, ${pcm.frecuencia} Hz, ${pcm.canales} canal(es)" + info.nota() + if (bien) "" else ", sin terminar",
            )
        }
    }

    /**
     * Mejora de voz por IA por trozos de 5–20 s con 1 s de contexto delante y 0,5 s detrás y fundido de 0,25 s entre trozos (memoria
     * constante en audios largos; el fundido evita chasquidos en las uniones). Mezcla [v][1] del resultado con el original y
     * lo une al tramo con la misma curva de igual ganancia que el DSP en C++. Fuera del tramo (más 1 s) copia tal cual.
     * Los trozos son independientes: se calculan [paralelo] a la vez (uno por núcleo permitido, como mucho [MAX_REDES_IA];
     * con DPDFNet en C++, como mucho [MotorMejoraVoz.REDES_COMPARTIDAS]), cada uno con su red de 1 hilo, y se escriben en
     * orden. En estéreo, ver [mejorarCanales] (una sola pasada de la red si los canales llevan la misma voz).
     */
    private fun aplicarIa(
        pcm: PcmCrudo, salida: File, v: FloatArray, ini: Long?, fin: Long?, fundido: Long, oyente: OyenteDsp, paralelo: Int, info: InfoIa,
    ): Boolean {
        val fs = pcm.frecuencia; val ch = pcm.canales; val total = pcm.muestras
        val a = ini?.coerceIn(0, total) ?: 0L
        val b = fin?.coerceIn(a, total) ?: total
        val ra = if (ini == null) 0L else (a - fs).coerceAtLeast(0)
        val rb = if (fin == null) total else (b + fs).coerceAtMost(total)
        val mezcla = v.getOrElse(1) { 1f }.coerceIn(0f, 1f)
        // Bloque 7: trozos de hasta 20 s (antes 10) con 1 s de contexto delante y 0,5 s detrás (antes 1 s a cada lado). Los
        // modelos son causales: detrás solo hace falta cubrir el fundido de 0,25 s y su pequeña anticipación. Se calcula un
        // 7,5 % de más en vez de un 20 %. En audios cortos (pre-escucha) los trozos se acortan para que haya uno por red.
        val modelo = ModeloMejora.de(v.getOrElse(0) { 0f })
        // Corrección 9: con DPDFNet habrá como mucho 4 redes (C++ con pesos compartidos): trozos para ellas.
        val porRed = if (mejora.resolver(modelo) == ModeloMejora.LIGERO) paralelo else min(paralelo, MotorMejoraVoz.REDES_COMPARTIDAS)
        val nucleo = ((rb - ra) / porRed.coerceAtLeast(1)).coerceIn(fs * 5L, fs * 20L)
        val contexto = fs.toLong(); val detras = fs / 2L; val cf = fs / 4
        val f = if (ini == null) 0L else fundido.coerceAtMost((b - a) / 2)
        val inicios = generateSequence(ra) { it + nucleo }.takeWhile { it < rb }.toList()
        // Corrección 9: DPDFNet en C++ con pesos compartidos (como mucho 4 redes) o sherpa-onnx como antes.
        info.redes = 0
        val redes = mejora.cargarVarias(modelo, v.getOrElse(2) { 0f }, paralelo.coerceIn(1, inicios.size.coerceAtLeast(1)), HILOS_POR_RED)
        val nRedes = redes.size
        info.redes = nRedes
        info.nativa = redes.firstOrNull()?.nativa == true
        val grupo = java.util.concurrent.Executors.newFixedThreadPool(nRedes)
        try {
            RandomAccessFile(pcm.archivo, "r").use { raf ->
                BufferedOutputStream(FileOutputStream(salida), 1 shl 17).use { out ->
                    copiarTramas(raf, out, 0, ra, ch)
                    var cola: Array<FloatArray>? = null
                    // Bloque 5: cola de trabajo en vez de lotes al paso. Antes, cada lote de nRedes trozos esperaba al más
                    // lento (los que caían en un núcleo pequeño). Ahora cada hilo toma una red libre y el trozo siguiente
                    // en cuanto acaba: los núcleos rápidos hacen más trozos. Lectura y escritura siguen en orden.
                    val libres = java.util.concurrent.ArrayBlockingQueue<RedMejora>(nRedes).apply { addAll(redes) }
                    // Corrección 8: redes calculando a la vez según los núcleos que Android deja usar ahora (con la
                    // pantalla apagada pueden ser menos que al empezar): más redes que núcleos se quitan el sitio y la
                    // memoria caché entre ellas.
                    val compuerta = Compuerta(nRedes)
                    class Pendiente(val s: Long, val ca: Long, val x: FloatArray, val futuro: java.util.concurrent.Future<Array<FloatArray>>)
                    val enCurso = ArrayDeque<Pendiente>()
                    var siguiente = 0
                    fun enviar() {
                        // Una red libre de reserva y otra más (antes el doble de redes): con trozos de 20 s, menos memoria.
                        while (siguiente < inicios.size && enCurso.size < nRedes + 2) {
                            val s = inicios[siguiente++]
                            val ca = max(0L, s - contexto); val cb = min(total, min(s + nucleo, rb) + detras)
                            val x = leerTramas(raf, ca, cb, ch)
                            val futuro = grupo.submit<Array<FloatArray>> {
                                compuerta.entrar()
                                try {
                                    val red = libres.take()
                                    try { mejorarCanales(red, x, ch, fs, info) } finally { libres.put(red) }
                                } finally { compuerta.salir() }
                            }
                            enCurso.addLast(Pendiente(s, ca, x, futuro))
                        }
                    }
                    enviar()
                    while (enCurso.isNotEmpty()) {
                        val pe = enCurso.removeFirst()
                        val ca = pe.ca; val x = pe.x
                        val proc = pe.futuro.get()
                        enviar()
                        val s = pe.s
                        val e = min(s + nucleo, rb)
                        val m = (e - s).toInt()
                        val buf = FloatArray(m * ch)
                        for (i in 0 until m) {
                            val tt = s + i; val kk = (tt - ca).toInt()
                            val w = if (ini == null) 1f else pesoTramo(tt, a, b, f)
                            for (c in 0 until ch) {
                                var y = proc[c][kk]
                                val anterior = cola
                                if (anterior != null && i < cf) { val u = (i + 0.5f) / cf; y = anterior[c][i] * (1 - u) + y * u }
                                val orig = x[kk * ch + c]
                                val tratado = orig + (y - orig) * mezcla
                                buf[i * ch + c] = orig + (tratado - orig) * w
                            }
                        }
                        escribirFloats(out, buf)
                        cola = if (e < rb) Array(ch) { c -> FloatArray(cf) { j -> proc[c].getOrElse((e + j - ca).toInt()) { 0f } } } else null
                        if (!oyente.progreso(((e - ra).toFloat() / (rb - ra).coerceAtLeast(1)).coerceIn(0f, 1f))) {
                            enCurso.forEach { it.futuro.cancel(false) }
                            return false
                        }
                    }
                    copiarTramas(raf, out, rb, total, ch)
                }
            }
        } finally {
            // shutdownNow: también quita los trozos aún en cola si se sale por un error (los que están calculando acaban).
            grupo.shutdownNow()
            // Una red no se libera mientras un hilo la use (tras cancelar, se espera a que acaben los trozos en curso).
            val parado = runCatching { grupo.awaitTermination(60, java.util.concurrent.TimeUnit.SECONDS) }.getOrDefault(false)
            // Si algún hilo sigue dentro, mejor perder esa memoria que liberarla mientras se usa (cierre de la app).
            if (parado) redes.forEach { runCatching { it.close() } }
        }
        return true
    }

    /**
     * Límite de trabajos a la vez que sigue a los núcleos permitidos ahora (uno menos que ellos, como mucho [max]); se
     * revisa como mucho una vez por segundo (corrección 8).
     */
    private class Compuerta(private val max: Int) {
        private val cerrojo = Object()
        private var activos = 0
        private var limite = max
        private var leido = 0L

        fun entrar() = synchronized(cerrojo) {
            while (activos >= limiteActual()) cerrojo.wait(500)
            activos++
        }

        fun salir() = synchronized(cerrojo) { activos--; cerrojo.notifyAll() }

        private fun limiteActual(): Int {
            val ahora = System.nanoTime()
            if (ahora - leido > 1_000_000_000L) {
                leido = ahora
                val p = com.vozclara.app.motores.asr.Cpu.permitidosAhora().size
                val nuevo = if (p == 0) max else (p - 1).coerceIn(1, max)
                if (nuevo != limite) android.util.Log.i("VozClaraTratar", "IA: $p núcleos permitidos → $nuevo redes a la vez")
                limite = nuevo
            }
            return limite
        }
    }

    /**
     * Mejora cada canal de [x] (intercalado). En estéreo, una sola pasada de la red sobre la mezcla: si los canales son
     * casi iguales se usa su salida en todos; si se parecen (mismo hablante en los dos micrófonos, [canalesCoherentes]),
     * cada canal recibe la reducción de ruido que la red aplicó a la mezcla (corrección 9: la mitad de cálculo, ≈1,5 dB
     * menos de limpieza que canal a canal en el PC); si no (un hablante por canal), la red pasa por cada canal.
     */
    private fun mejorarCanales(red: RedMejora, x: FloatArray, ch: Int, fs: Int, info: InfoIa): Array<FloatArray> {
        val n = x.size / ch
        if (ch == 1) return arrayOf(red.procesar(x, fs))
        if (canalesCasiIguales(x, ch)) {
            info.estereo.incrementAndGet(InfoIa.IGUALES)
            val y = red.procesar(FloatArray(n) { i -> var m = 0f; for (c in 0 until ch) m += x[i * ch + c]; m / ch }, fs)
            return Array(ch) { y }
        }
        if (canalesCoherentes(x, ch, fs)) {
            info.estereo.incrementAndGet(InfoIa.MEZCLA)
            val mezcla = FloatArray(n) { i -> var m = 0f; for (c in 0 until ch) m += x[i * ch + c]; m / ch }
            val y = red.procesar(mezcla, fs)
            return Array(ch) { c ->
                com.vozclara.nativo.MejoraIa.mascara(mezcla, y, FloatArray(n) { i -> x[i * ch + c] }, fs) ?: throw IllegalStateException("máscara estéreo")
            }
        }
        info.estereo.incrementAndGet(InfoIa.POR_CANAL)
        return Array(ch) { c -> red.procesar(FloatArray(n) { i -> x[i * ch + c] }, fs) }
    }

    /** Lo que se anota de la IA en el registro de rendimiento (corrección 9). */
    private class InfoIa {
        @Volatile var redes = 0
        @Volatile var nativa = false
        val estereo = java.util.concurrent.atomic.AtomicIntegerArray(3)

        fun nota(): String {
            val partes = ArrayList<String>()
            if (redes > 0) partes += if (nativa) "DPDFNet en C++ con pesos compartidos" else "sherpa-onnx"
            val i = estereo.get(IGUALES); val m = estereo.get(MEZCLA); val p = estereo.get(POR_CANAL)
            if (i + m + p > 0) partes += "trozos estéreo: $m con una pasada, $i iguales, $p canal a canal"
            return partes.joinToString("") { ", $it" }
        }

        companion object { const val IGUALES = 0; const val MEZCLA = 1; const val POR_CANAL = 2 }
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
        borrarRender(cache, audioId)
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
        var tramas = -1L
        var buf = ByteBuffer.allocate(0).order(ByteOrder.LITTLE_ENDIAN)
        var cancel = false
        // Bloque 6: con un ámbito, la decodificación empieza en él (antes, desde el principio del audio y descartando).
        val desdeUs = (desdeMs ?: 0L).coerceAtLeast(0L) * 1000
        BufferedOutputStream(FileOutputStream(destino), 1 shl 17).use { out ->
            DecodificadorAudio.decodificar(pistas, desdeUs, hastaMs?.let { it * 1000 } ?: Long.MAX_VALUE) { m, n, f, c ->
                if (cancelado()) { cancel = true; return@decodificar false }
                if (tramas < 0) tramas = Math.round(desdeUs * f / 1e6)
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
                val totalUs = (hastaMs?.let { it * 1000 } ?: durUs) - desdeUs
                if (totalUs > 0) progreso(((tramas * 1_000_000f / f - desdeUs) / totalUs).coerceIn(0f, 1f))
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
        const val PREFIJO_RENDER = "render_"

        /** Audios con un render en marcha (su carpeta de trabajo no se toca al limpiar). */
        private val enCurso = HashSet<Long>()

        private val turnoRender = Mutex()

        /** Un punto de control sin usar se borra al arrancar pasado este tiempo (puede ocupar varios GB). */
        const val CADUCIDAD_PUNTO_MS = 24L * 3600_000

        /** Al borrar un audio para siempre: su carpeta de render (salvo que se esté renderizando ahora). */
        fun borrarRender(cache: File, audioId: Long) {
            synchronized(enCurso) { if (audioId !in enCurso) File(cache, "$PREFIJO_RENDER$audioId").deleteRecursively() }
        }

        private fun idRender(f: File): Long? = f.name.removePrefix(PREFIJO_RENDER).toLongOrNull()

        /**
         * Al arrancar: borra lo que dejó un proceso anterior en la caché de tratamiento, salvo los puntos de control
         * válidos de audios que siguen existiendo y de menos de [CADUCIDAD_PUNTO_MS]. Solo toca archivos anteriores a
         * [anterioresA] (un render reanudado al arrancar escribe archivos nuevos) y nada de un render en marcha.
         */
        fun limpiarCache(cache: File, anterioresA: Long, audioExiste: (Long) -> Boolean) {
            for (d in cache.listFiles().orEmpty()) synchronized(enCurso) {
                val id = idRender(d)
                when {
                    id != null && id in enCurso -> Unit
                    id != null && d.isDirectory && audioExiste(id) &&
                        PuntoTratamiento.guardadoEn(d) >= anterioresA - CADUCIDAD_PUNTO_MS -> {
                        val conservar = PuntoTratamiento.archivosConservados(d)
                        d.listFiles().orEmpty().filter { it.name !in conservar && it.lastModified() < anterioresA }.forEach { it.deleteRecursively() }
                    }
                    d.lastModified() < anterioresA -> d.deleteRecursively()
                }
            }
        }

        /**
         * Trozos de IA a la vez como mucho (una red de 1 hilo por núcleo permitido). Medido en el PC (bloque 4): GTCRN y
         * DPDFNet no van más rápido con más hilos por red (DPDFNet: 1 hilo 0,22 × tiempo real, 2 hilos 0,21, 4 hilos
         * 0,28), así que rinde más repartir trozos entre redes de 1 hilo que dar hilos a cada red. Bloque 5: con la cola
         * de trabajo, los núcleos pequeños suman en vez de frenar (cada red toma el trozo siguiente al acabar): hasta 8.
         */
        const val MAX_REDES_IA = 8

        /**
         * Bytes libres para renderizar: dos archivos float32 (origen y destino de cada paso) + el WAV de 16 bits + 64 MB.
         * Sin frecuencia o canales conocidos se supone 48 kHz estéreo; la duración lleva un 5 % de margen.
         */
        fun espacioNecesario(duracionMs: Long, frecuencia: Int, canales: Int): Long {
            val fs = if (frecuencia > 0) frecuencia else 48_000
            val ch = if (canales > 0) canales else 2
            val f32 = duracionMs * 105 / 100 * fs / 1000 * ch * 4
            return f32 * 2 + f32 / 2 + (64L shl 20)
        }
        const val HILOS_POR_RED = 1

        /** true si el paso es un efecto por muestras del DSP en C++ (ni IA, ni fundidos, ni cambia la duración). */
        fun encadenable(p: PasoRender): Boolean = !p.h.cambiaDuracion && p.paso.tipo in TipoDsp.GANANCIA..TipoDsp.MONO

        /** true si los canales de [x] (intercalado) difieren menos de −30 dB respecto a su energía (dual mono). */
        fun canalesCasiIguales(x: FloatArray, ch: Int): Boolean {
            val n = x.size / ch
            var energia = 0.0; var dif = 0.0
            for (i in 0 until n) {
                val r = x[i * ch]
                for (c in 0 until ch) { val y = x[i * ch + c]; energia += y.toDouble() * y; val d = y - r; dif += d.toDouble() * d }
            }
            return dif <= energia * 1e-3
        }

        /**
         * true si todos los canales de [x] (intercalado, [ch] ≥ 2) siguen la envolvente del primero: correlación de la
         * energía en dB por tramas de 20 ms ≥ [UMBRAL_COHERENCIA]. En el PC: el mismo hablante en los dos canales con
         * ruido distinto 0,95–0,97 (0,74 con mucho ruido); un hablante por canal, 0,04–0,10 (corrección 9).
         */
        fun canalesCoherentes(x: FloatArray, ch: Int, fs: Int): Boolean {
            val trama = (fs / 50).coerceAtLeast(1)
            val tramas = x.size / ch / trama
            if (ch < 2 || tramas < 10) return false
            val e = Array(ch) { DoubleArray(tramas) }
            for (k in 0 until tramas) for (c in 0 until ch) {
                var s = 0.0
                for (i in k * trama until (k + 1) * trama) { val y = x[i * ch + c].toDouble(); s += y * y }
                e[c][k] = kotlin.math.log10(s / trama + 1e-8)
            }
            fun correlacion(a: DoubleArray, b: DoubleArray): Double {
                val ma = a.average(); val mb = b.average()
                var sab = 0.0; var saa = 0.0; var sbb = 0.0
                for (k in a.indices) { val da = a[k] - ma; val db = b[k] - mb; sab += da * db; saa += da * da; sbb += db * db }
                return if (saa <= 0.0 || sbb <= 0.0) 1.0 else sab / kotlin.math.sqrt(saa * sbb)
            }
            return (1 until ch).all { c -> correlacion(e[0], e[c]) >= UMBRAL_COHERENCIA }
        }

        const val UMBRAL_COHERENCIA = 0.7

        fun valores(op: OperacionTratamiento): FloatArray = Herramienta.valoresDeJson(op.parametrosJson)

        /** Firma de una cadena (cambia si cambia cualquier operación, sus valores o su tramo). */
        fun firma(ops: List<OperacionTratamiento>): String {
            val md = MessageDigest.getInstance("SHA-1")
            for (o in ops) md.update("${o.id}|${o.tipo}|${o.parametrosJson}|${o.tramoInicioMs}|${o.tramoFinMs}|${o.fundidoMs};".toByteArray())
            return md.digest().take(6).joinToString("") { String.format(java.util.Locale.ROOT, "%02x", it) }
        }
    }
}
