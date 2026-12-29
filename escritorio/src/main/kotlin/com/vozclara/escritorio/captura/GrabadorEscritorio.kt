package com.vozclara.escritorio.captura

import com.vozclara.app.captura.grabacion.NombresAuto
import com.vozclara.app.captura.grabacion.inicioDelDia
import com.vozclara.app.datos.bd.Audio
import com.vozclara.app.datos.bd.AudioDao
import com.vozclara.app.datos.bd.Marcador
import com.vozclara.app.datos.bd.MarcadorDao
import com.vozclara.app.datos.bd.OrigenAudio
import com.vozclara.app.motores.audio.GeneradorOnda
import com.vozclara.escritorio.audio.EscritorWav
import com.vozclara.escritorio.audio.Ffmpeg
import com.vozclara.escritorio.datos.ArchivosEscritorio
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import java.io.File
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.DataLine
import javax.sound.sampled.Mixer
import javax.sound.sampled.TargetDataLine
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sqrt

enum class FaseGrabacion { LISTO, GRABANDO, PAUSA, GUARDANDO }

/** Motivo de un aviso tras grabar (la interfaz lo traduce a texto). */
enum class AvisoGrabacion { MICRO_NO_DISPONIBLE, MICRO_INTERRUMPIDO, PARADA_SILENCIO, DEMASIADO_CORTA, ERROR_GUARDAR, FFMPEG_FALTA }

data class EstadoGrabacion(
    val fase: FaseGrabacion = FaseGrabacion.LISTO,
    val ms: Long = 0,
    val nivelDb: Float = -90f,
    val saturacion: Boolean = false,
    /** Picos recientes (0–1) para la onda en vivo, el último al final. */
    val picos: List<Float> = emptyList(),
    val marcadores: Int = 0,
    val aviso: AvisoGrabacion? = null,
    /** Audio guardado al terminar (para el diálogo de nombre y acciones rápidas). */
    val guardado: Long? = null,
)

/** De dónde salen las muestras: el micrófono (Java Sound) o, en pruebas, un archivo («simular grabación»). */
interface FuenteCaptura {
    val formato: AudioFormat
    fun empezar()
    /** Bytes PCM leídos (≤ 0 = la fuente terminó). */
    fun leer(destino: ByteArray): Int
    fun cerrar()
}

private class FuenteJavaSound(private val linea: TargetDataLine, override val formato: AudioFormat) : FuenteCaptura {
    override fun empezar() = linea.start()
    override fun leer(destino: ByteArray) = linea.read(destino, 0, destino.size)
    override fun cerrar() { runCatching { linea.stop(); linea.close() } }
}

/** Dispositivo de captura de Java Sound (en Linux: el predeterminado va por PipeWire/PulseAudio). */
data class DispositivoCaptura(val nombre: String, val descripcion: String)

/**
 * Grabación desde el micrófono con Java Sound (en Android, ServicioGrabacion con AudioRecord): WAV temporal mientras se
 * graba (con pausa, marcadores, nivel, onda en vivo y parada por silencio) y, al parar, el formato elegido con ffmpeg.
 */
class GrabadorEscritorio(
    private val audioDao: AudioDao,
    private val marcadorDao: MarcadorDao,
    private val archivos: ArchivosEscritorio,
    /** Texto en vivo (fase E4); null en las pruebas sin vivo. */
    private val vivo: VivoEscritorio? = null,
    /** Acción automática con la grabación guardada (Ajustes › Generales). */
    private val trasGuardar: (id: Long) -> Unit = {},
    private val abrirFuente: (ConfigGrabacion) -> FuenteCaptura = { c -> abrirLinea(c).let { (l, f) -> FuenteJavaSound(l, f) } },
) {
    private val _estado = MutableStateFlow(EstadoGrabacion())
    val estado: StateFlow<EstadoGrabacion> = _estado

    @Volatile private var parar = false
    @Volatile private var pausado = false
    @Volatile private var motivoParada: AvisoGrabacion? = null
    private var hilo: Thread? = null
    private val marcadores = mutableListOf<Marcador>()
    @Volatile private var msGrabados = 0L

    companion object {
        const val MIN_MS = 1_000L
        private const val PICOS_VISIBLES = 120

        /** Dispositivos con captura; el primero es el predeterminado del sistema. */
        fun dispositivos(): List<DispositivoCaptura> = AudioSystem.getMixerInfo().mapNotNull { i ->
            val m = AudioSystem.getMixer(i)
            val ok = runCatching { m.isLineSupported(DataLine.Info(TargetDataLine::class.java, AudioFormat(48_000f, 16, 1, true, false))) }.getOrDefault(false)
            if (ok) DispositivoCaptura(i.name, i.description) else null
        }.sortedByDescending { "[default]" in it.nombre }

        fun abrirLinea(c: ConfigGrabacion): Pair<TargetDataLine, AudioFormat> {
            val bitsCaptura = if (c.bits == 24) listOf(24, 16) else listOf(16)
            val mezclador: Mixer? = c.dispositivo?.let { n -> AudioSystem.getMixerInfo().firstOrNull { it.name == n }?.let(AudioSystem::getMixer) }
            var ultimo: Exception? = null
            for (bits in bitsCaptura) {
                val formato = AudioFormat(c.frecuencia.toFloat(), bits, c.canales, true, false)
                val info = DataLine.Info(TargetDataLine::class.java, formato)
                try {
                    val linea = (mezclador?.getLine(info) ?: AudioSystem.getLine(info)) as TargetDataLine
                    linea.open(formato, formato.frameSize * c.frecuencia / 10)
                    return linea to formato
                } catch (e: Exception) { ultimo = e }
            }
            throw ultimo ?: IllegalStateException("Sin línea de captura")
        }
    }

    fun grabando(): Boolean = _estado.value.fase == FaseGrabacion.GRABANDO || _estado.value.fase == FaseGrabacion.PAUSA

    /** Grabando, en pausa o guardando: cerrar la app ahora perdería la grabación. */
    fun ocupado(): Boolean = grabando() || _estado.value.fase == FaseGrabacion.GUARDANDO || hilo?.isAlive == true

    /** Empieza a grabar. [plantilla] = Ajustes generales › plantilla de nombres. */
    @Synchronized
    fun iniciar(c: ConfigGrabacion, plantilla: String) {
        if (ocupado()) return
        if (c.formato != FormatoGrabacion.WAV && !Ffmpeg.disponible()) { _estado.value = EstadoGrabacion(aviso = AvisoGrabacion.FFMPEG_FALTA); return }
        val fuente = try { abrirFuente(c) } catch (e: Exception) {
            System.err.println("VozClara: micrófono no disponible: ${e.message}")
            _estado.value = EstadoGrabacion(aviso = AvisoGrabacion.MICRO_NO_DISPONIBLE); return
        }
        parar = false; pausado = false; motivoParada = null; marcadores.clear(); msGrabados = 0
        val inicio = System.currentTimeMillis()
        val tmp = archivos.carpetaTemporal(ArchivosEscritorio.PREFIJO_GRABACION)
        _estado.value = EstadoGrabacion(fase = FaseGrabacion.GRABANDO)
        val sesion = c.vivo?.let { v -> vivo?.empezar(v, c.frecuencia) }
        sesion?.arrancar()
        hilo = Thread({ bucle(fuente, c, tmp, inicio, plantilla, sesion) }, "VozClara-grabacion").apply { isDaemon = false; start() }
    }

    fun pausar() { if (_estado.value.fase == FaseGrabacion.GRABANDO) { pausado = true; _estado.update { it.copy(fase = FaseGrabacion.PAUSA) } } }
    fun reanudar() { if (_estado.value.fase == FaseGrabacion.PAUSA) { pausado = false; _estado.update { it.copy(fase = FaseGrabacion.GRABANDO) } } }
    fun detener() { parar = true }

    fun marcar(nota: String = "") {
        if (!grabando()) return
        synchronized(marcadores) { marcadores += Marcador(audioId = 0, tiempoMs = msGrabados, nota = nota.trim()) }
        _estado.update { it.copy(marcadores = it.marcadores + 1) }
    }

    fun olvidarResultado() { if (!grabando() && _estado.value.fase != FaseGrabacion.GUARDANDO) _estado.value = EstadoGrabacion() }

    /** Espera a que termine de guardarse la grabación (pruebas y cierre de la app). */
    fun esperar(msMax: Long = 0) { hilo?.join(msMax) }

    private fun bucle(fuente: FuenteCaptura, c: ConfigGrabacion, tmp: File, inicio: Long, plantilla: String, sesion: com.vozclara.app.captura.grabacion.SesionVivo?) {
        val formato = fuente.formato
        val fr = c.frecuencia; val ch = c.canales
        val bytesPorMuestra = formato.sampleSizeInBits / 8
        val tramasBloque = fr / 50 // 20 ms
        val bytes = ByteArray(tramasBloque * ch * bytesPorMuestra)
        val muestras = FloatArray(tramasBloque * ch)
        val wav = File(tmp, "grabando.wav")
        val escritor = EscritorWav(wav, fr, ch, c.bits)
        val onda = GeneradorOnda(fr)
        val ganancia = Math.pow(10.0, c.gananciaDb / 20.0).toFloat()
        val picos = ArrayDeque<Float>()
        var tramas = 0L
        var msSilencio = 0L
        val limiteSilencioMs = c.minutosSilencio * 60_000L
        var ultimoAviso = 0L
        try {
            fuente.empezar()
            while (!parar) {
                val n = fuente.leer(bytes)
                if (n <= 0) { motivoParada = AvisoGrabacion.MICRO_INTERRUMPIDO; break }
                if (pausado) continue
                val cuantas = n / bytesPorMuestra
                var pico = 0f; var suma = 0.0
                for (i in 0 until cuantas) {
                    val o = i * bytesPorMuestra
                    val v = if (bytesPorMuestra == 2) ((bytes[o + 1].toInt() shl 8) or (bytes[o].toInt() and 0xFF)) / 32768f
                    else ((bytes[o + 2].toInt() shl 16) or ((bytes[o + 1].toInt() and 0xFF) shl 8) or (bytes[o].toInt() and 0xFF)) / 8_388_608f
                    val x = (v * ganancia).coerceIn(-1f, 1f)
                    muestras[i] = x
                    val a = kotlin.math.abs(x); if (a > pico) pico = a
                    suma += x * x
                }
                escritor.escribir(muestras, cuantas)
                onda.anadir(muestras, cuantas, ch)
                sesion?.alimentar(muestras, cuantas, ch)
                tramas += cuantas / ch
                msGrabados = tramas * 1000 / fr
                val rmsDb = (10 * log10(max(suma / max(cuantas, 1), 1e-12))).toFloat()
                if (c.pararPorSilencio) {
                    msSilencio = if (rmsDb < c.umbralSilencioDb) msSilencio + cuantas / ch * 1000L / fr else 0
                    if (msSilencio >= limiteSilencioMs) { motivoParada = AvisoGrabacion.PARADA_SILENCIO; break }
                }
                picos.addLast(pico); if (picos.size > PICOS_VISIBLES) picos.removeFirst()
                val ahora = System.nanoTime()
                if (ahora - ultimoAviso > 50_000_000L) {
                    ultimoAviso = ahora
                    val picoDb = if (pico > 0f) 20 * log10(pico) else -90f
                    _estado.update { it.copy(ms = msGrabados, nivelDb = picoDb, saturacion = pico >= 0.99f || (it.saturacion && picoDb > -3f), picos = picos.toList()) }
                }
            }
        } catch (e: Exception) {
            System.err.println("VozClara: la captura se interrumpió: ${e.message}")
            motivoParada = AvisoGrabacion.MICRO_INTERRUMPIDO
        } finally {
            fuente.cerrar()
            runCatching { escritor.cerrar() }
        }
        _estado.update { it.copy(fase = FaseGrabacion.GUARDANDO, ms = msGrabados) }
        // Primero la grabación (como en Android: nunca depende del texto en vivo) y después el texto pendiente del vivo.
        val id = runCatching { guardar(c, tmp, wav, onda, inicio, plantilla) }.onFailure {
            System.err.println("VozClara: no se pudo guardar la grabación: ${it.javaClass.name}")
        }.getOrNull()
        val v = vivo
        if (sesion != null && v != null) {
            if (id == null || c.vivo == null) runCatching { sesion.cancelar() }
            else {
                val texto = v.terminar(sesion)
                runCatching { runBlocking { v.guardar(id, c.vivo, texto, msGrabados, sesion.audioEnviadoMs) } }
                    .onFailure { System.err.println("VozClara: no se pudo guardar el texto en vivo: ${it.javaClass.name}"); v.avisarError() }
            }
        }
        vivo?.limpiar()
        if (tmp.exists()) tmp.deleteRecursively()
        val aviso = when {
            id == null && msGrabados < MIN_MS -> AvisoGrabacion.DEMASIADO_CORTA
            id == null -> AvisoGrabacion.ERROR_GUARDAR
            else -> motivoParada
        }
        _estado.value = EstadoGrabacion(aviso = aviso, guardado = id)
        if (id != null) runCatching { trasGuardar(id) }
    }

    private fun guardar(c: ConfigGrabacion, tmp: File, wav: File, onda: GeneradorOnda, inicio: Long, plantilla: String): Long? {
        if (msGrabados < MIN_MS) return null
        var formato = c.formato
        var original = File(tmp, "original.${c.formato.extension}")
        if (c.formato == FormatoGrabacion.WAV) wav.renameTo(original)
        else {
            // -ignore_length: un WAV de más de 4 GB lleva la cabecera topada y ffmpeg lo recortaría.
            val codificado = runCatching { Ffmpeg.convertir(wav, original, argsEntrada = listOf("-ignore_length", "1"), argsSalida = argsCodificacion(c)) }
            if (codificado.isSuccess) wav.delete()
            else {
                // Si ffmpeg falla, la grabación no se pierde: se guarda el WAV tal cual.
                System.err.println("VozClara: no se pudo codificar (${codificado.exceptionOrNull()?.message}); se guarda en WAV")
                formato = FormatoGrabacion.WAV
                original = File(tmp, "original.wav").also { wav.renameTo(it) }
            }
        }
        onda.escribir(File(tmp, ArchivosEscritorio.NOMBRE_ONDA))
        return runBlocking {
            val n = audioDao.contarGrabadosDesde(inicioDelDia(inicio), OrigenAudio.GRABADO) + 1
            val id = audioDao.insertar(Audio(
                nombre = NombresAuto.aplicar(plantilla, inicio, n), rutaOriginal = "", duracionMs = msGrabados,
                formato = formato.etiqueta, frecuencia = c.frecuencia, canales = c.canales, tamanoBytes = original.length(),
                creadoEn = inicio, origen = OrigenAudio.GRABADO,
            ))
            try {
                audioDao.cambiarRuta(id, archivos.consolidar(tmp, id, original.name))
                val ms = synchronized(marcadores) { marcadores.map { it.copy(audioId = id) } }
                if (ms.isNotEmpty()) marcadorDao.insertar(ms)
            } catch (e: Exception) { audioDao.borrarDefinitivo(id); throw e }
            id
        }
    }
}
