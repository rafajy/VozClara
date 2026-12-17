package com.vozclara.app.motores.llm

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
) {
    private val turno = Mutex()
    private var motor: Engine? = null
    private var modeloCargado: String? = null
    /** Backend con el que se cargó («GPU» o «CPU»), para el resumen técnico. */
    @Volatile var backend: String = ""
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
                // Con la API de callback se sabe cuándo para de verdad el hilo nativo (onDone/onError): la conversación
                // no se cierra mientras sigue generando (con el Flow, cancelar cerraba el canal sin esperar).
                val fin = CompletableDeferred<Throwable?>()
                try {
                    conv.sendMessageAsync(pet.usuario, object : MessageCallback {
                        override fun onMessage(message: Message) {
                            if (fin.isCompleted) return
                            val t = synchronized(texto) { texto.append(textoDe(message)).toString() }
                            runCatching { alTexto(t) }
                        }
                        override fun onDone() { fin.complete(null) }
                        override fun onError(throwable: Throwable) { fin.complete(throwable) }
                    })
                    fin.await()?.let { throw it }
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

    /** Libera el modelo (al borrarlo o si falta memoria). */
    suspend fun liberar() = turno.withLock { cerrar() }

    private fun cerrar() {
        runCatching { motor?.close() }
        motor = null; modeloCargado = null; backend = ""
    }

    private fun cargar(modeloId: String, alCargar: () -> Unit): Engine {
        motor?.takeIf { modeloCargado == modeloId }?.let { return it }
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
        for ((nombre, b) in intentos) for (tam in tamanos) {
            val e = Engine(EngineConfig(modelPath = archivo.path, backend = b, maxNumTokens = tam, cacheDir = cache))
            try {
                e.initialize()
                motor = e; modeloCargado = modeloId; backend = nombre
                tokensContexto = tam
                Log.i(TAG, "Gemma cargado con $nombre ($tam tokens)")
                return e
            } catch (t: Throwable) {
                Log.w(TAG, "No se pudo cargar Gemma con $nombre", t)
                runCatching { e.close() }
                ultimo = t
            }
        }
        throw IllegalStateException(NO_CARGA, ultimo)
    }

    companion object {
        private const val TAG = "VozClaraLlm"
        /** Contexto de la conversación: Gemma 4 E2B admite 32k, pero 8k basta con el troceado y gasta menos memoria. */
        const val MAX_TOKENS = 8_192
        const val CONTEXTO_GRANDE = 16_384
        /** «12 GB» de RAM se ven como ≈11,2 GB. */
        private const val RAM_CONTEXTO_GRANDE = 10_500L shl 20
        private const val REPOSO_MS = 90_000L
        const val FALTA_MODELO = "falta_modelo"
        const val NO_CARGA = "no_carga"

        fun textoDe(m: Message): String = m.contents.contents.filterIsInstance<Content.Text>().joinToString("") { it.text }
    }
}
