package com.vozclara.app.motores.asr

import com.vozclara.app.motores.audio.PreparadorAsr
import com.vozclara.app.motores.modelos.GestorModelos
import com.vozclara.nativo.OyenteWhisper
import com.vozclara.nativo.Whisper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.isActive
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.coroutineContext

/**
 * Transcripción local con whisper.cpp. Trocea audios largos en tramos de ~10 min cortando en el punto más
 * silencioso de los últimos 15 s de cada tramo (memoria acotada y progreso continuo).
 * Un solo trabajo a la vez (el modelo ocupa 0,5–2 GB de RAM).
 */
@Singleton
class MotorWhisperLocal @Inject constructor(
    @dagger.hilt.android.qualifiers.ApplicationContext private val contexto: android.content.Context,
    private val modelos: GestorModelos,
    private val parakeet: MotorParakeetLocal,
    private val global: com.vozclara.app.comun.EstadoGlobal,
) : MotorTranscripcion {
    override val id = ID
    override val esLocal = true
    override val soportaHablantes = false
    override val soportaVivo = false
    private val exclusivo = Mutex()

    override suspend fun transcribir(
        audio: AudioPcm, opciones: OpcionesAsr, progreso: (Float, String?) -> Unit, alSegmento: (SegmentoAsr) -> Unit,
    ): ResultadoAsr = transcribir(audio, opciones, progreso, alSegmento) {}

    /**
     * Como [transcribir]; [alTramo] recibe el fin (ms) de cada tramo terminado, tras todos sus segmentos (punto de control).
     * [alRepetirTramo]: el tramo en curso se repite sin VAD, así que los segmentos que ya dio desde el último tramo
     * terminado no valen (quien los guardó debe borrarlos).
     */
    suspend fun transcribir(
        audio: AudioPcm, opciones: OpcionesAsr, progreso: (Float, String?) -> Unit, alSegmento: (SegmentoAsr) -> Unit,
        alRepetirTramo: () -> Unit = {},
        alTramo: (Long) -> Unit,
    ): ResultadoAsr = exclusivo.withLock {
        // Corrección 8: cada transcripción local deja su velocidad real (con la pantalla, los núcleos y el calor) en el
        // registro de rendimiento y, si es larga, en «Rendimiento de voz»: la estimación de tiempo usa la real.
        val medida = com.vozclara.app.comun.RegistroRendimiento.empezar(contexto, opciones.etapa)
        var resultado: ResultadoAsr? = null
        try {
            transcribirMedido(audio, opciones, progreso, alSegmento, alRepetirTramo, alTramo).also { resultado = it }
        } finally {
            val audioMs = audio.hastaMs - audio.desdeMs
            val r = resultado
            val nota = opciones.modelo + (if (opciones.kleidiai == false) ", sin KleidiAI" else "") +
                when { r == null -> ", fallo o parada"; r.cancelado -> ", cancelada"; else -> "" }
            val v = medida.terminar(if (r != null && !r.cancelado) audioMs else 0L, Cpu.hilosRecomendados(opciones.hilos), nota)
            // Las pruebas del laboratorio (con o sin KleidiAI) no son transcripciones reales: no cambian las estimaciones.
            if (r != null && !r.cancelado && audioMs >= com.vozclara.app.datos.ajustes.MedicionVoz.MIN_REAL_MS && v > 0f &&
                opciones.etapa != com.vozclara.app.motores.laboratorio.LaboratorioModelos.ETAPA_GRABACION) {
                val m = com.vozclara.app.datos.ajustes.MedicionVoz(
                    opciones.modelo, System.currentTimeMillis(), v, opciones.hilos, real = true,
                    pantallaApagada = medida.fraccionApagada, audioS = (audioMs / 1000).toInt(),
                )
                withContext(NonCancellable) { runCatching { global.anadirMedicion(m) } }
            }
        }
    }

    private suspend fun transcribirMedido(
        audio: AudioPcm, opciones: OpcionesAsr, progreso: (Float, String?) -> Unit, alSegmento: (SegmentoAsr) -> Unit,
        alRepetirTramo: () -> Unit, alTramo: (Long) -> Unit,
    ): ResultadoAsr {
        // Bloque 4: los modelos Parakeet van por su motor (sherpa-onnx), con el mismo turno y puntos de control.
        if (modelos.modelo(opciones.modelo)?.esSherpa == true) {
            return parakeet.transcribir(audio, opciones, progreso, alSegmento, alTramo)
        }
        val archivo = modelos.archivo(opciones.modelo)
        if (!modelos.instalado(opciones.modelo)) throw ErrorTranscripcion(MODELO_NO_INSTALADO)
        // La carga no se interrumpe: si se cancela mientras tanto, se libera el contexto en cuanto existe.
        val ctx = withContext(NonCancellable + Dispatchers.IO) { com.vozclara.app.motores.asr.cargarWhisper(archivo.path, opciones.kleidiai) }
        if (ctx == 0L) throw ErrorTranscripcion(MODELO_NO_CARGA)
        if (!coroutineContext.isActive) {
            withContext(NonCancellable + Dispatchers.IO) { Whisper.liberar(ctx) }
            coroutineContext.ensureActive()
        }
        return try {
            // VAD de whisper.cpp: los silencios no se transcriben (más rápido y sin texto inventado en ellos).
            var conVad = opciones.vad && withContext(Dispatchers.IO) { modelos.vadWhisper() }?.also { Whisper.fijarVad(ctx, it.path) } != null
            val trozos = Troceado.trozos(audio.desdeMs, audio.hastaMs) { a, b -> masSilencioso(audio.wav16k, a, b) }
            val total = (audio.hastaMs - audio.desdeMs).coerceAtLeast(1)
            val segmentos = ArrayList<SegmentoAsr>()
            val prompt = Prompt.inicial(opciones.vocabulario)
            for ((inicio, fin) in trozos) {
                coroutineContext.ensureActive()
                val pcm = withContext(Dispatchers.IO) { PreparadorAsr.leer(audio.wav16k, inicio, fin) }
                val hechoAntes = inicio - audio.desdeMs
                val oyente = object : OyenteWhisper {
                    override fun progreso(porcentaje: Int) {
                        progreso(((hechoAntes + (fin - inicio) * porcentaje / 100.0) / total).toFloat().coerceIn(0f, 1f), null)
                    }
                    override fun segmento(
                        inicioMs: Long, finMs: Long, texto: ByteArray, bytesFichas: ByteArray, finesFichas: IntArray,
                        iniciosFichaMs: LongArray, finesFichaMs: LongArray, probFichas: FloatArray,
                    ) {
                        val s = construirSegmento(inicio, inicioMs, finMs, texto, bytesFichas, finesFichas, iniciosFichaMs, finesFichaMs, probFichas, opciones)
                            ?: return
                        segmentos += s
                        alSegmento(s)
                        progreso(((s.finMs - audio.desdeMs).toFloat() / total).coerceIn(0f, 1f), s.texto)
                    }
                }
                val llamar = suspend {
                    ejecutarCancelable(ctx, opciones.hilos) {
                        Cpu.enNucleosRapidos(opciones.hilos, "whisper") { hilos ->
                        // Corrección 8: tope de hilos con los núcleos permitidos ahora, que el vigilante de [ejecutarCancelable]
                        // revisa cada 2 s; solo puede bajar de [hilos] (el hilo que llama quedó fijado a esos núcleos).
                        Whisper.fijarHilosMax(ctx, hilos)
                        Whisper.transcribir(ctx, pcm, hilos, opciones.haz, opciones.temperatura, opciones.umbralNoVoz,
                            // El prompt (vocabulario + estilo) va en todos los tramos; dentro de un tramo whisper usa también el texto anterior.
                            prompt.takeIf { it.isNotEmpty() }, opciones.maxLongitudSegmento, 0, false, oyente)
                        }
                    }
                }
                val antes = segmentos.size
                var r = llamar()
                coroutineContext.ensureActive()
                if (r < 0 && conVad) {
                    // El VAD no arrancó (modelo dañado, sin memoria…): se repite el tramo sin él en vez de fallar entera.
                    android.util.Log.w("VozClaraAsr", "whisper falló con VAD; se repite sin VAD")
                    while (segmentos.size > antes) segmentos.removeAt(segmentos.size - 1)
                    alRepetirTramo()
                    Whisper.fijarVad(ctx, null)
                    conVad = false
                    r = llamar()
                    coroutineContext.ensureActive()
                }
                if (r == 1) return ResultadoAsr(ID, opciones.modelo, segmentos, cancelado = true)
                if (r < 0) throw ErrorTranscripcion(FALLO_MOTOR)
                alTramo(fin)
            }
            progreso(1f, null)
            ResultadoAsr(ID, opciones.modelo, segmentos)
        } finally {
            // NonCancellable: si la corrutina ya está cancelada, withContext lanzaría sin liberar el modelo (0,5–2 GB).
            withContext(NonCancellable + Dispatchers.IO) { Whisper.liberar(ctx) }
        }
    }

    /** Ejecuta la llamada nativa bloqueante; si la corrutina se cancela, pide a whisper que pare. */
    private suspend fun ejecutarCancelable(ctx: Long, hilosPedidos: Int, llamada: () -> Int): Int = coroutineScope {
        // Solo avisa a whisper si se cancela de verdad (no al terminar bien), y la bandera nativa no se reinicia:
        // una cancelación que llegue justo antes de la llamada hace que esta pare al momento.
        var terminado = false
        val vigilante = launch { try { awaitCancellation() } finally { if (!terminado) Whisper.cancelar(ctx) } }
        // Corrección 8: tope de hilos según los núcleos que el sistema deja usar ahora (pantalla apagada → menos).
        val nucleos = launch(Dispatchers.Default) {
            delay(2_000)
            while (isActive) { Whisper.fijarHilosMax(ctx, Cpu.hilosRecomendados(hilosPedidos)); delay(2_000) }
        }
        try {
            withContext(Dispatchers.Default) { llamada() }.also { terminado = true }
        } finally {
            vigilante.cancelAndJoin()
            nucleos.cancelAndJoin()
            Whisper.fijarHilosMax(ctx, 0)
        }
    }

    private fun masSilencioso(wav: File, desdeMs: Long, hastaMs: Long): Long {
        val m = PreparadorAsr.leer(wav, desdeMs, hastaMs)
        return desdeMs + Troceado.posicionMasSilenciosa(m, PreparadorAsr.FRECUENCIA)
    }

    companion object {
        const val ID = "whisper_local"
        // Claves de mensaje: el worker las traduce con strings.xml.
        const val MODELO_NO_INSTALADO = "modelo_no_instalado"
        const val MODELO_NO_CARGA = "modelo_no_carga"
        const val FALLO_MOTOR = "fallo_motor"

        /** Segmento a partir de lo que devuelve whisper (fichas → palabras, muletillas, números, alucinaciones). */
        fun construirSegmento(
            desplazamiento: Long, inicioMs: Long, finMs: Long, texto: ByteArray, bytes: ByteArray, fines: IntArray,
            inicios: LongArray, finesMs: LongArray, probs: FloatArray, o: OpcionesAsr,
        ): SegmentoAsr? {
            var palabras = TextoAsr.palabras(bytes, fines, inicios, finesMs, probs, desplazamiento)
            if (o.quitarMuletillas) palabras = TextoAsr.quitarMuletillas(palabras)
            var t = if (palabras.isNotEmpty()) TextoAsr.unir(palabras) else TextoAsr.normalizarEspacios(TextoAsr.utf8(texto))
            if (!o.numerosEnCifras) t = TextoAsr.numerosALetras(t)
            if (t.isBlank() || Prompt.esAlucinacion(t)) return null
            val confianza = if (palabras.isEmpty()) 1f else palabras.map { it.prob }.average().toFloat()
            return SegmentoAsr(inicioMs + desplazamiento, finMs + desplazamiento, t, confianza, palabras)
        }
    }
}

/** Troceado de audios largos (lógica pura, con tests). */
object Troceado {
    const val TROZO_MS = 600_000L
    const val BUSQUEDA_MS = 15_000L

    /** Tramos [inicio, fin) que cubren [desde, hasta); cada corte se hace en el punto que devuelve [silencioEntre]. */
    fun trozos(desde: Long, hasta: Long, silencioEntre: (Long, Long) -> Long): List<Pair<Long, Long>> {
        val res = ArrayList<Pair<Long, Long>>()
        var inicio = desde
        while (hasta - inicio > TROZO_MS + BUSQUEDA_MS) {
            val a = inicio + TROZO_MS - BUSQUEDA_MS
            val b = inicio + TROZO_MS
            val corte = silencioEntre(a, b).coerceIn(a, b)
            res += inicio to corte
            inicio = corte
        }
        res += inicio to hasta
        return res
    }

    /** Milisegundo (relativo a [m]) del centro de la ventana de 100 ms con menos energía. */
    fun posicionMasSilenciosa(m: FloatArray, frecuencia: Int): Long {
        val v = frecuencia / 10
        if (m.size < v) return 0
        var mejor = 0; var minimo = Double.MAX_VALUE
        var i = 0
        while (i + v <= m.size) {
            var e = 0.0
            for (k in i until i + v) e += m[k] * m[k]
            if (e < minimo) { minimo = e; mejor = i }
            i += v / 2
        }
        return (mejor + v / 2).toLong() * 1000 / frecuencia
    }
}

/** Prompt inicial: vocabulario del usuario + una frase en español bien puntuada (mejora puntuación y mayúsculas). */
object Prompt {
    private const val ESTILO = "Hola, ¿qué tal? Bien, gracias. Esta es la transcripción, en español, de una grabación."

    fun inicial(vocabulario: String): String {
        val terminos = vocabulario.split(',', ';', '\n').map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        return if (terminos.isEmpty()) ESTILO else "$ESTILO Términos: ${terminos.joinToString(", ")}."
    }

    /** Frases que whisper inventa en silencios o que repiten el prompt. */
    fun esAlucinacion(t: String): Boolean {
        val n = t.lowercase().trim()
        return n.contains("esta es la transcripción, en español") ||
            n.startsWith("subtítulos realizados por") || n.startsWith("subtítulos por la comunidad") ||
            n == "¡gracias por ver el video!" || n == "gracias por ver el vídeo."
    }
}
