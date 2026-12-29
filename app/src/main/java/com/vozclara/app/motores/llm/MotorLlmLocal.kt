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
     * Contexto máximo (entrada + instrucciones + salida): 16k en móviles con ≥ 11 GB de RAM (la mitad de partes en audios
     * largos y resúmenes más coherentes; Gemma 4 admite 32k) y 8k en el resto. Si el modelo no carga con 16k, se queda
     * en 8k para el resto de la sesión. Decide el tamaño de los trozos del resumen; el contexto con que se carga de
     * verdad es el de cada petición ([contextoCargado], bloque 7).
     */
    @Volatile private var tokensContexto: Int = if (ramTotal() >= RAM_CONTEXTO_GRANDE) CONTEXTO_GRANDE else MAX_TOKENS

    /**
     * Bloque 7: contexto (caché KV) con que está cargado el modelo. LiteRT-LM reserva la caché entera y cada ficha
     * recorre todo ese tamaño aunque no se llene: en el PC (CPU, Gemma 4 E2B + MTP, mismo prompt de 2.100 fichas) la
     * escritura iba a 19,9 fichas/s con 16k, 26,6 con 8k y 30,4 con 4k, y la lectura tardaba 17,0 / 11,0 / 9,8 s.
     */
    @Volatile private var contextoCargado: Int = 0

    /**
     * Corrección 14: contexto máximo de [modeloId] (algunos modelos se exportaron con 4k: Ministral, LFM, Phi-4 mini).
     * Por debajo de 8k se reservan 2.200 fichas en vez de 3.000 (la salida «Medio» y las instrucciones).
     */
    private fun maximoDe(modeloId: String?): Int =
        modeloId?.let { modelos.modelo(it)?.contextoMax }?.takeIf { it > 0 }?.let { minOf(it, tokensContexto) } ?: tokensContexto

    private fun reserva(maximo: Int) = if (maximo < MAX_TOKENS) 2_200 else 3_000

    /** Tokens de transcripción por petición de resumen con [modeloId]. */
    fun maxTokensEntrada(modeloId: String?): Int = maximoDe(modeloId).let { it - reserva(it) }

    /** Tokens de transcripción por pregunta del chat: 8k como mucho (con más, la primera palabra tarda demasiado). */
    fun maxTokensChat(modeloId: String?): Int = minOf(maximoDe(modeloId), MAX_TOKENS).let { it - reserva(it) }

    private fun ramTotal(): Long = runCatching {
        val am = contexto.getSystemService(android.content.Context.ACTIVITY_SERVICE) as android.app.ActivityManager
        android.app.ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }.totalMem
    }.getOrDefault(0L)

    /** true si el turno está ocupado (otro resumen o el chat usan el modelo): la petición esperará «En cola». */
    val ocupado: Boolean get() = turno.isLocked

    /** [alEmpezar]: ya tiene el turno (deja de esperar en cola). */
    suspend fun generar(
        modeloId: String, pet: PeticionLlm, alTexto: (String) -> Unit = {}, alCargar: () -> Unit = {}, alEmpezar: () -> Unit = {},
        /** Bloque 7: true en los resúmenes (salida larga): recarga con menos contexto si el cargado sobra mucho. El chat no. */
        ajustarContexto: Boolean = false,
        /** Corrección 10: nombre de la etapa para el registro de rendimiento («Resumen · parte 2»); vacío = sin línea (chat). */
        etapa: String = "",
    ): RespuestaLlm =
        turno.withLock {
            runCatching { alEmpezar() }
            liberacion?.cancel()
            withContext(Dispatchers.IO) {
                val medida = etapa.takeIf { it.isNotBlank() }?.let { com.vozclara.app.comun.RegistroRendimiento.empezar(contexto, it) }
                val necesarias = fichasNecesarias(pet)
                val maximoAntes = maximoDe(modeloId)
                val tCarga = System.nanoTime()
                val yaCargado = modeloCargado == modeloId
                val m = try {
                    cargar(modeloId, necesarias, if (ajustarContexto) pet.maxTokensSalida else 0, alCargar)
                } catch (e: Throwable) {
                    medida?.terminar(0, 0, "$modeloId · no cargó: ${e.javaClass.simpleName}"); throw e
                }
                val carga = if (yaCargado && modeloCargado == modeloId && System.nanoTime() - tCarga < 50_000_000L) null else (System.nanoTime() - tCarga) / 1e9
                // Cargó con menos contexto del pedido (falta de memoria con 16k): la petición, pensada para el contexto
                // grande, no cabe. El resumen se repite con trozos más pequeños (ResumenWorker), como antes del bloque 7.
                if (necesarias > contextoCargado && contextoCargado < contextoPara(necesarias, maximoAntes)) {
                    programarLiberacion()
                    medida?.terminar(0, 0, "$modeloId · $backend · contexto $contextoCargado: no cabe, se repite con trozos más pequeños")
                    throw IllegalStateException(NO_CABE)
                }
                // Medida.terminar solo escribe la primera vez: este finally cierra los caminos no previstos (createConversation…).
                try {
                val ficha = modelos.modelo(modeloId)
                val extra = ficha?.sistemaExtra.orEmpty()
                val config = ConversationConfig(
                    systemInstruction = Contents.of(if (extra.isBlank()) pet.sistema else pet.sistema.trimEnd() + "\n" + extra),
                    samplerConfig = SamplerConfig(topK = 40, topP = 0.95, temperature = (pet.temperatura ?: 0.3f).toDouble(), seed = 0),
                    maxOutputToken = pet.maxTokensSalida,
                    // Corrección 15: variables de la plantilla de chat del catálogo (Granite: sin razonamiento previo).
                    extraContext = ficha?.plantilla.orEmpty(),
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
                            runCatching { alTexto(ApisLlm.quitarRazonamiento(t).trimStart()) }
                        }
                        override fun onDone() { fin.complete(null) }
                        override fun onError(throwable: Throwable) { fin.complete(throwable) }
                    })
                    fin.await()?.let { throw it }
                    val nota = registrarVelocidad(pet, synchronized(texto) { texto.toString() }, t0, tPrimero, System.nanoTime())
                    medida?.terminar(0, 0, "$modeloId · " + (carga?.let { "carga %.1f s · ".format(java.util.Locale.ROOT, it) } ?: "ya cargado · ") + nota)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    medida?.terminar(0, 0, "$modeloId · cancelado")
                    withContext(NonCancellable) {
                        runCatching { conv.cancelProcess() }
                        if (withTimeoutOrNull(10_000) { fin.await() } == null && !fin.isCompleted) Log.w(TAG, "$modeloId no confirmó la cancelación")
                    }
                    throw e
                } catch (e: Throwable) {
                    medida?.terminar(0, 0, "$modeloId · error: ${e.javaClass.simpleName}")
                    throw e
                } finally {
                    withContext(NonCancellable) { if (fin.isCompleted) runCatching { conv.close() } }
                    programarLiberacion()
                }
                RespuestaLlm(ApisLlm.quitarRazonamiento(synchronized(texto) { texto.toString() }).trim())
                } finally {
                    medida?.terminar(0, 0, "$modeloId · interrumpido")
                }
            }
        }

    /** Escribe la velocidad en logcat y la devuelve como texto para el registro de rendimiento. */
    private fun registrarVelocidad(pet: PeticionLlm, salida: String, t0: Long, t1: Long, t2: Long): String = runCatching {
        if (t1 == 0L) return@runCatching "$backend · sin texto generado"
        val entrada = (pet.sistema.length + pet.usuario.length) / CARACTERES_POR_TOKEN
        val generados = (salida.length / CARACTERES_POR_TOKEN).coerceAtLeast(1)
        val lectura = (t1 - t0) / 1e9; val generacion = (t2 - t1) / 1e9
        val texto = String.format(
            java.util.Locale.ROOT, "%s%s · lectura ≈%d fichas en %.1f s (≈%.0f/s) · escritura ≈%d fichas en %.1f s (≈%.1f/s)",
            backend, (if (especulativa) " + MTP" else "") + " · contexto $contextoCargado", entrada, lectura, entrada / lectura.coerceAtLeast(1e-3),
            generados, generacion, generados / generacion.coerceAtLeast(1e-3),
        )
        Log.i(TAG, "Velocidad: $texto")
        texto
    }.getOrDefault("")

    /** Sin peticiones durante [REPOSO_MS], el modelo se descarga (no retiene ≈2,5 GB mientras se transcribe). */
    private val ambito = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var liberacion: Job? = null

    private fun programarLiberacion() {
        liberacion?.cancel()
        liberacion = ambito.launch {
            delay(REPOSO_MS)
            if (turno.tryLock()) try { cerrar(); Log.i(TAG, "Modelo de lenguaje descargado por reposo") } finally { turno.unlock() }
        }
    }

    /**
     * Bloque 5: carga [modeloId] en segundo plano si no lo está y hay memoria libre de sobra (lo pide la transcripción
     * cuando le quedan unos segundos y sigue un resumen local). Si el turno está ocupado, no hace nada. Se descarga
     * igual que tras un uso (reposo).
     */
    fun precargar(modeloId: String, fichasPrevistas: Int = MAX_TOKENS) {
        ambito.launch {
            if (modeloCargado == modeloId || !modelos.instalado(modeloId)) return@launch
            parakeet.liberar()
            val libre = runCatching {
                val am = contexto.getSystemService(android.content.Context.ACTIVITY_SERVICE) as android.app.ActivityManager
                android.app.ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }.let { if (it.lowMemory) 0L else it.availMem }
            }.getOrDefault(0L)
            if (libre < RAM_LIBRE_PRECARGA) { Log.i(TAG, "Sin precarga de $modeloId: ${libre shr 20} MB libres"); return@launch }
            if (!turno.tryLock()) return@launch
            try {
                val t = System.nanoTime()
                runCatching { cargar(modeloId, fichasPrevistas, 0) {} }
                    .onSuccess { Log.i(TAG, "$modeloId precargado en ${(System.nanoTime() - t) / 1_000_000} ms") }
                    .onFailure { Log.w(TAG, "Precarga de $modeloId fallida", it) }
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
        motor = null; modeloCargado = null; backend = ""; especulativa = false; contextoCargado = 0
    }

    /** MTP falló al cargar en esta sesión: no se reintenta. */
    @Volatile private var sinMtp = false

    /**
     * Carga [modeloId] (o reutiliza el cargado) con un contexto para [necesarias] fichas. [salida]: fichas de salida de
     * la petición; si es larga y el modelo está cargado con el doble de contexto o más, se recarga más pequeño (≈7 s en
     * la GPU frente a escribir hasta un 50 % más deprisa).
     */
    private fun cargar(modeloId: String, necesarias: Int, salida: Int, alCargar: () -> Unit): Engine {
        // Si el usuario cambió «Generación acelerada», se recarga para que el cambio valga ya (no solo tras el reposo).
        // Corrección 14: MTP solo con los modelos que traen borrador (Gemma 4); en los demás fallaría siempre y,
        // tras el fallo, se desactivaba para Gemma el resto de la sesión.
        val admiteMtp = modelos.modelo(modeloId)?.mtp == true
        val quiereMtp = com.vozclara.app.trabajos.Condiciones.rendimiento.mtp && !sinMtp && admiteMtp
        val maximo = maximoDe(modeloId)
        val objetivo = contextoPara(necesarias, maximo)
        motor?.takeIf { modeloCargado == modeloId && mtpPedido == quiereMtp && !recargar(contextoCargado, objetivo, necesarias, salida) }?.let { return it }
        // Parakeet guardado y libre: se suelta antes (≈0,7 GB) para dejar sitio a Gemma.
        parakeet.liberar()
        cerrar()
        val archivo = modelos.archivo(modeloId)
        if (!modelos.instalado(modeloId)) throw IllegalStateException(FALTA_MODELO)
        alCargar()
        val cache = File(contexto.cacheDir, "litertlm").apply { mkdirs() }.path
        // Ajustes › Configuración de rendimiento › Aceleración (AUTO: GPU y, si falla, CPU).
        val soloCpu = modelos.modelo(modeloId)?.soloCpu == true
        val intentos = if (soloCpu) listOf("CPU" to Backend.CPU()) else when (com.vozclara.app.trabajos.Condiciones.rendimiento.aceleracion) {
            com.vozclara.app.datos.ajustes.Aceleracion.CPU -> listOf("CPU" to Backend.CPU())
            com.vozclara.app.datos.ajustes.Aceleracion.GPU -> listOf("GPU" to Backend.GPU())
            // En el PC, Automático = CPU: con la GPU por software (máquinas virtuales, PC sin controlador; Mesa llvmpipe)
            // LiteRT-LM carga pero el proceso muere al generar, y la CPU del PC es igual de rápida o más (medido).
            com.vozclara.app.datos.ajustes.Aceleracion.AUTO ->
                if (com.vozclara.app.comun.Plataforma.PC) listOf("CPU" to Backend.CPU()) else listOf("GPU" to Backend.GPU(), "CPU" to Backend.CPU())
        }
        var ultimo: Throwable? = null
        // Con más de 8k, primero se prueba cada aceleración con ese tamaño y después con 8k (antes de pasar a la CPU).
        // Revisión c23: también con 4k/6k, si la GPU no lo admite, se prueba 8k antes de pasar a la CPU.
        val tamanos = listOf(objetivo, minOf(MAX_TOKENS, maximo)).distinct()
        // Bloque 4: decodificación especulativa con el drafter MTP del modelo; si no carga con ella, sin ella.
        val conMtp = if (quiereMtp) listOf(true, false) else listOf(false)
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
                contextoCargado = tam
                // Si no cargó con el tamaño pedido (memoria), el máximo baja a ese tamaño para el resto de la sesión.
                if (tam < objetivo && objetivo > MAX_TOKENS) tokensContexto = minOf(tokensContexto, tam)
                Log.i(TAG, "$modeloId cargado con $nombre ($tam tokens${if (mtp) ", MTP" else ""})")
                return e
            } catch (t: Throwable) {
                Log.w(TAG, "No se pudo cargar $modeloId con $nombre${if (mtp) " y MTP" else ""}", t)
                runCatching { e.close() }
                ultimo = t
            }
          }
          // Falló con MTP en todos los tamaños de esta aceleración: no se reintenta con MTP en la sesión (cada intento tarda).
          if (quiereMtp && !mtpCargo) sinMtp = true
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
        const val NO_CABE = "no_cabe"

        /** Tamaños de contexto con que se carga (pocos, para no recargar en cada petición). */
        val TAMANOS_CONTEXTO = listOf(4_096, 6_144, 8_192, 12_288, CONTEXTO_GRANDE)

        /** Fichas de plantilla del chat (turnos, sistema) además del texto. */
        private const val MARGEN_PLANTILLA = 256

        /**
         * Fichas para leer [pet] y escribir su salida: ≈3,5 caracteres por ficha (Gemma da ≈4 en español) más un 10 % de
         * margen (turnos cortos con muchas marcas [mm:ss] y cifras gastan más fichas por carácter).
         */
        fun fichasNecesarias(pet: PeticionLlm): Int =
            ((pet.sistema.length + pet.usuario.length) * 2L + 6).div(7).times(11).div(10).toInt() + pet.maxTokensSalida + MARGEN_PLANTILLA

        /** Menor tamaño de [TAMANOS_CONTEXTO] que da cabida a [necesarias] sin pasar de [maximo] (o [maximo]). */
        fun contextoPara(necesarias: Int, maximo: Int): Int = TAMANOS_CONTEXTO.firstOrNull { it in necesarias..maximo } ?: maximo

        /**
         * Fichas que se prevé que necesite el resumen de [duracionMs] de audio, para precargar con ese contexto: ≈5 por
         * segundo de habla (≈150 palabras/min con marcas y nombres, estimadas a 3,5 caracteres por ficha) más la salida
         * del resumen del flujo ([salida]; «Medio» = 1.650) y las instrucciones. Con silencios largos sobra, y no pasa nada: solo se recarga si
         * el contexto cargado dobla el necesario.
         */
        fun fichasPrevistasResumen(duracionMs: Long, salida: Int = 1_650): Int =
            (duracionMs.coerceAtLeast(0) / 1000 * 5).coerceAtMost(Int.MAX_VALUE / 2L).toInt() + salida + 700

        /** Fichas de salida a partir de las que compensa recargar con menos contexto. */
        const val SALIDA_LARGA = 512

        /**
         * true si hay que recargar: no cabe en el contexto cargado, o la salida es larga y el cargado es el doble del
         * necesario o más (con poca diferencia, los ≈7 s de recarga no compensan).
         */
        fun recargar(cargado: Int, objetivo: Int, necesarias: Int, salida: Int): Boolean =
            cargado < minOf(necesarias, objetivo) || (salida >= SALIDA_LARGA && cargado >= 2 * objetivo)
        const val NO_CARGA = "no_carga"

        fun textoDe(m: Message): String = m.contents.contents.filterIsInstance<Content.Text>().joinToString("") { it.text }
    }
}
