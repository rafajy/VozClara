package com.vozclara.app.motores.llm

import com.vozclara.app.trabajos.Condiciones
import android.content.Context
import android.util.Log
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.SamplerConfig
import com.google.ai.edge.litertlm.SpeculativeDecodingConfig
import com.google.ai.edge.litertlm.SpeculativeDecodingMode
import com.vozclara.app.motores.modelos.GestorModelos
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import com.google.ai.edge.litertlm.MessageCallback
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Gemma en el móvil con LiteRT-LM. El motor (≈2,5 GB mapeados) se carga una vez y se reutiliza; cada petición es una
 * conversación nueva. Primero intenta la GPU y, si falla, la CPU. Las peticiones van **de una en una** (un solo
 * modelo en memoria): varios resúmenes a la vez con el modelo local se hacen en cola.
 */
@Singleton
class MotorLlmLocal @Inject constructor(
    @ApplicationContext private val contexto: Context,
    private val modelos: GestorModelos,
    private val parakeet: com.vozclara.app.motores.asr.MotorParakeetLocal,
) {
    private val turno = Mutex()
    private var motor: Engine? = null
    private var modeloCargado: String? = null
    /** Backend con el que se cargó («GPU» o «CPU»), para el resumen técnico. */
    @Volatile var backend: String = ""
        private set
    /** true si se cargó con decodificación especulativa (MTP). */
    @Volatile var especulativa: Boolean = false
    /** Ajuste de MTP con el que se pidió la carga actual (si MTP falló y cargó sin él, no se recarga en cada uso). */
    @Volatile private var mtpPedido: Boolean = false
        private set

    /**
     * Contexto (entrada + instrucciones + salida): 16k en móviles con ≥ 11 GB de RAM (la mitad de partes en audios
     * largos y resúmenes más coherentes; Gemma 4 admite 32k) y 8k en el resto. Si el modelo no carga con 16k, se queda
     * en 8k para el resto de la sesión.
     */
    @Volatile private var tokensContexto: Int = if (ramTotal() >= RAM_CONTEXTO_GRANDE) CONTEXTO_GRANDE else MAX_TOKENS

    /** Tokens de transcripción por petición de resumen. */
    val maxTokensEntrada: Int get() = tokensContexto - 3_000

    /** Tokens de transcripción por pregunta del chat: 8k como mucho (con más, la primera palabra tarda demasiado). */
    val maxTokensChat: Int get() = minOf(tokensContexto, MAX_TOKENS) - 3_000

    private fun ramTotal(): Long = runCatching {
        val am = contexto.getSystemService(android.content.Context.ACTIVITY_SERVICE) as android.app.ActivityManager
        android.app.ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }.totalMem
    }.getOrDefault(0L)

    /** true si el turno está ocupado (otro resumen o el chat usan el modelo): la petición esperará «En cola». */
    val ocupado: Boolean get() = turno.isLocked

    /** [alEmpezar]: ya tiene el turno (deja de esperar en cola). */
    suspend fun generar(
        modeloId: String, pet: PeticionLlm, alTexto: (String) -> Unit = {}, alCargar: () -> Unit = {}, alEmpezar: () -> Unit = {},
    ): RespuestaLlm =
        turno.withLock {
            runCatching { alEmpezar() }
            liberacion?.cancel()
            withContext(Dispatchers.IO) {
                val m = cargar(modeloId, alCargar)
                val config = ConversationConfig(
                    systemInstruction = Contents.of(pet.sistema),
                    samplerConfig = SamplerConfig(topK = 40, topP = 0.95, temperature = (pet.temperatura ?: 0.3f).toDouble(), seed = 0),
                    maxOutputToken = pet.maxTokensSalida,
                )
                val conv = m.createConversation(config)
                val texto = StringBuilder()
                // Velocidad (bloque 4): tiempo hasta la primera palabra (lectura del texto) y generación, al registro.
                val t0 = System.nanoTime()
                var tPrimero = 0L
                // Con la API de callback se sabe cuándo para de verdad el hilo nativo (onDone/onError): la conversación
                // no se cierra mientras sigue generando (con el Flow, cancelar cerraba el canal sin esperar).
                val fin = CompletableDeferred<Throwable?>()
                try {
                    conv.sendMessageAsync(pet.usuario, object : MessageCallback {
                        override fun onMessage(message: Message) {
                            if (fin.isCompleted) return
                            if (tPrimero == 0L) tPrimero = System.nanoTime()
                            val t = synchronized(texto) { texto.append(textoDe(message)).toString() }
                            runCatching { alTexto(t) }
                        }
                        override fun onDone() { fin.complete(null) }
                        override fun onError(throwable: Throwable) { fin.complete(throwable) }
                    })
                    fin.await()?.let { throw it }
                    registrarVelocidad(pet, synchronized(texto) { texto.toString() }, t0, tPrimero, System.nanoTime())
                } catch (e: kotlinx.coroutines.CancellationException) {
                    withContext(NonCancellable) {
                        runCatching { conv.cancelProcess() }
                        if (withTimeoutOrNull(10_000) { fin.await() } == null && !fin.isCompleted) Log.w(TAG, "Gemma no confirmó la cancelación")
                    }
                    throw e
                } finally {
                    withContext(NonCancellable) { if (fin.isCompleted) runCatching { conv.close() } }
                    programarLiberacion()
                }
                RespuestaLlm(ApisLlm.quitarRazonamiento(synchronized(texto) { texto.toString() }).trim())
            }
        }

    private fun registrarVelocidad(pet: PeticionLlm, salida: String, t0: Long, t1: Long, t2: Long) = runCatching {
        if (t1 == 0L) return@runCatching
        val entrada = (pet.sistema.length + pet.usuario.length) / CARACTERES_POR_TOKEN
        val generados = (salida.length / CARACTERES_POR_TOKEN).coerceAtLeast(1)
        val lectura = (t1 - t0) / 1e9; val generacion = (t2 - t1) / 1e9
        Log.i(
            TAG,
            String.format(
                java.util.Locale.ROOT, "Velocidad (%s%s): lectura ≈%d fichas en %.1f s (≈%.0f/s) · generación ≈%d fichas en %.1f s (≈%.1f/s)",
                backend, if (especulativa) " + MTP" else "", entrada, lectura, entrada / lectura.coerceAtLeast(1e-3),
                generados, generacion, generados / generacion.coerceAtLeast(1e-3),
            ),
        )
    }

    /** Sin peticiones durante [REPOSO_MS], el modelo se descarga (no retiene ≈2,5 GB mientras se transcribe). */
    private val ambito = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var liberacion: Job? = null

    private fun programarLiberacion() {
        liberacion?.cancel()
        liberacion = ambito.launch {
            delay(REPOSO_MS)
            if (turno.tryLock()) try { cerrar(); Log.i(TAG, "Gemma descargado por reposo") } finally { turno.unlock() }
        }
    }

    /**
     * Bloque 5: carga [modeloId] en segundo plano si no lo está y hay memoria libre de sobra (lo pide la transcripción
     * cuando le quedan unos segundos y sigue un resumen local). Si el turno está ocupado, no hace nada. Se descarga
     * igual que tras un uso (reposo).
     */
    fun precargar(modeloId: String) {
        ambito.launch {
            if (modeloCargado == modeloId || !modelos.instalado(modeloId)) return@launch
            parakeet.liberar()
            val libre = runCatching {
                val am = contexto.getSystemService(android.content.Context.ACTIVITY_SERVICE) as android.app.ActivityManager
                android.app.ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }.let { if (it.lowMemory) 0L else it.availMem }
            }.getOrDefault(0L)
            if (libre < RAM_LIBRE_PRECARGA) { Log.i(TAG, "Sin precarga de Gemma: ${libre shr 20} MB libres"); return@launch }
            if (!turno.tryLock()) return@launch
            try {
                val t = System.nanoTime()
                runCatching { cargar(modeloId) {} }
                    .onSuccess { Log.i(TAG, "Gemma precargado en ${(System.nanoTime() - t) / 1_000_000} ms") }
                    .onFailure { Log.w(TAG, "Precarga de Gemma fallida", it) }
                programarLiberacion()
            } finally {
                turno.unlock()
            }
        }
    }

    /** Libera el modelo (al borrarlo o si falta memoria). */
    suspend fun liberar() = turno.withLock { cerrar() }

    private fun cerrar() {
        runCatching { motor?.close() }
        motor = null; modeloCargado = null; backend = ""; especulativa = false
    }

    /** MTP falló al cargar en esta sesión: no se reintenta. */
    @Volatile private var sinMtp = false

    private fun cargar(modeloId: String, alCargar: () -> Unit): Engine {
        // Si el usuario cambió «Generación acelerada», se recarga para que el cambio valga ya (no solo tras el reposo).
        val quiereMtp = com.vozclara.app.trabajos.Condiciones.rendimiento.mtp && !sinMtp
        motor?.takeIf { modeloCargado == modeloId && mtpPedido == quiereMtp }?.let { return it }
        // Parakeet guardado y libre: se suelta antes (≈0,7 GB) para dejar sitio a Gemma.
        parakeet.liberar()
        cerrar()
        val archivo = modelos.archivo(modeloId)
        if (!modelos.instalado(modeloId)) throw IllegalStateException(FALTA_MODELO)
        alCargar()
        val cache = File(contexto.cacheDir, "litertlm").apply { mkdirs() }.path
        // Ajustes › Configuración de rendimiento › Aceleración (AUTO: GPU y, si falla, CPU).
        val intentos = when (com.vozclara.app.trabajos.Condiciones.rendimiento.aceleracion) {
            com.vozclara.app.datos.ajustes.Aceleracion.CPU -> listOf("CPU" to Backend.CPU())
            com.vozclara.app.datos.ajustes.Aceleracion.GPU -> listOf("GPU" to Backend.GPU())
            com.vozclara.app.datos.ajustes.Aceleracion.AUTO -> listOf("GPU" to Backend.GPU(), "CPU" to Backend.CPU())
        }
        var ultimo: Throwable? = null
        // Con 16k, primero se prueba cada aceleración con 16k y después con 8k (antes de pasar a la CPU, mucho más lenta).
        val tamanos = listOf(tokensContexto, MAX_TOKENS).distinct()
        // Bloque 4: decodificación especulativa con el drafter MTP del modelo; si no carga con ella, sin ella.
        val conMtp = if (com.vozclara.app.trabajos.Condiciones.rendimiento.mtp && !sinMtp) listOf(true, false) else listOf(false)
        for ((nombre, b) in intentos) {
          // MTP solo se descarta si falla con todos los tamaños de una aceleración (no por un fallo de memoria con 16k).
          var mtpCargo = false
          for (tam in tamanos) for (mtp in conMtp) {
            if (mtp && sinMtp) continue
            val e = Engine(
                EngineConfig(
                    modelPath = archivo.path, backend = b, maxNumTokens = tam, cacheDir = cache,
                    // Sin MTP, la configuración de siempre (null): exactamente lo que se usaba antes del bloque 4.
                    speculativeDecodingConfig = if (mtp) SpeculativeDecodingConfig(SpeculativeDecodingMode.ON) else null,
                ),
            )
            try {
                // Hilos que cree el motor (CPU) en los núcleos rápidos permitidos.
                com.vozclara.app.motores.asr.Cpu.enNucleosRapidos(4, "gemma") { e.initialize() }
                motor = e; modeloCargado = modeloId; backend = nombre; especulativa = mtp; mtpPedido = quiereMtp
                if (mtp) mtpCargo = true
                tokensContexto = tam
                Log.i(TAG, "Gemma cargado con $nombre ($tam tokens${if (mtp) ", MTP" else ""})")
                return e
            } catch (t: Throwable) {
                Log.w(TAG, "No se pudo cargar Gemma con $nombre${if (mtp) " y MTP" else ""}", t)
                runCatching { e.close() }
                ultimo = t
            }
          }
          // Falló con MTP en todos los tamaños de esta aceleración: no se reintenta con MTP en la sesión (cada intento tarda).
          if (Condiciones.rendimiento.mtp && !mtpCargo) sinMtp = true
        }
        throw IllegalStateException(NO_CARGA, ultimo)
    }

    companion object {
        private const val TAG = "VozClaraLlm"
        /** Solo para el registro de velocidad (Gemma da ≈4 caracteres por ficha en español). */
        private const val CARACTERES_POR_TOKEN = 4
        /** Contexto de la conversación: Gemma 4 E2B admite 32k, pero 8k basta con el troceado y gasta menos memoria. */
        const val MAX_TOKENS = 8_192
        const val CONTEXTO_GRANDE = 16_384
        /** «12 GB» de RAM se ven como ≈11,2 GB. */
        private const val RAM_CONTEXTO_GRANDE = 10_500L shl 20
        private const val REPOSO_MS = 90_000L
        /** Memoria libre mínima para precargar Gemma mientras se transcribe (el modelo ocupa ≈2,5 GB). */
        private const val RAM_LIBRE_PRECARGA = 4L shl 30
        const val FALTA_MODELO = "falta_modelo"
        const val NO_CARGA = "no_carga"

        fun textoDe(m: Message): String = m.contents.contents.filterIsInstance<Content.Text>().joinToString("") { it.text }
    }
}
