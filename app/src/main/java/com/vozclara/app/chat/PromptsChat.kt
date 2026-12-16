package com.vozclara.app.chat

import android.content.Context
import com.vozclara.app.busqueda.LogicaBusqueda
import com.vozclara.app.motores.llm.PeticionLlm
import com.vozclara.app.resumen.LineaTranscripcion
import com.vozclara.app.resumen.Prompts
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Contenido de `assets/chat.json`: textos que se envían al modelo (no son interfaz). */
@Serializable
data class TextosChat(
    val version: Int = 1,
    val sistema: String,
    val parcial: String,
    val historial: String,
    val pregunta: String,
)

/** Un turno anterior del chat (pregunta o respuesta). */
data class TurnoChat(val usuario: Boolean, val texto: String)

/**
 * Construcción de la petición del chat (lógica pura, con tests). Si la transcripción no cabe entera, se eligen los
 * trozos más relacionados con la pregunta (palabras en común), más el principio o el final si la pregunta los nombra,
 * y se envían en orden de tiempo con «[…]» entre trozos no seguidos.
 */
object PromptsChat {
    private val json = Json { ignoreUnknownKeys = true }

    fun leer(contexto: Context): TextosChat = contexto.assets.open("chat.json").use { desdeTexto(it.readBytes().decodeToString()) }
    fun desdeTexto(t: String): TextosChat = json.decodeFromString(TextosChat.serializer(), t)

    const val TOKENS_TROZO = 500
    const val MAX_SALIDA = 1024
    /** Turnos anteriores que se envían (los últimos), con tope de caracteres cada uno. */
    const val MAX_TURNOS = 6
    const val MAX_CARACTERES_TURNO = 600

    private val PRINCIPIO = setOf("principio", "inicio", "empieza", "empiezan", "comienzo", "comienza", "primero", "primera", "arranca", "empezar")
    private val FINAL = setOf("final", "fin", "termina", "terminan", "acaba", "acaban", "conclusion", "conclusiones", "ultimo", "ultima", "cierre")
    /** Palabras vacías: no sirven para relacionar la pregunta con un trozo. */
    private val VACIAS = setOf(
        "que", "como", "cual", "cuales", "quien", "quienes", "donde", "cuando", "cuanto", "cuantos", "para", "por", "con", "sin",
        "sobre", "entre", "desde", "hasta", "este", "esta", "estos", "estas", "ese", "esa", "eso", "esos", "esas", "aqui", "alli",
        "del", "los", "las", "una", "uno", "unos", "unas", "hay", "habla", "hablan", "hablo", "dice", "dicen", "dijo", "audio",
        "grabacion", "transcripcion", "algo", "todo", "todos", "mas", "muy", "son", "fue", "fueron", "ser", "era", "tiene", "tienen",
    )

    /** Palabras significativas de la pregunta, recortadas a 5 letras (raíz aproximada: «presupuestos» ≈ «presu»). */
    fun claves(pregunta: String): List<String> =
        LogicaBusqueda.terminos(pregunta).filter { it.length >= 3 && it !in VACIAS && it !in PRINCIPIO && it !in FINAL }.map { it.take(5) }.distinct()

    /** Líneas de la transcripción que se envían para responder a [pregunta] sin pasar de [maxTokens]. */
    fun contexto(lineas: List<LineaTranscripcion>, pregunta: String, maxTokens: Int): List<LineaTranscripcion> {
        val total = lineas.sumOf { Prompts.tokens(it.texto) + 1 }
        if (total <= maxTokens) return lineas
        val trozos = Prompts.trocear(lineas, TOKENS_TROZO.coerceAtMost(maxTokens))
        val palabras = LogicaBusqueda.terminos(pregunta).toSet()
        val claves = claves(pregunta)
        val puntos = trozos.map { t ->
            val n = LogicaBusqueda.normalizar(t.joinToString(" ") { it.texto })
            claves.sumOf { c -> LogicaBusqueda.rangos(n, listOf(c)).size.coerceAtMost(5) }
        }
        val orden = ArrayList<Int>()
        if (palabras.any { it in PRINCIPIO }) orden += 0
        if (palabras.any { it in FINAL }) orden += trozos.lastIndex
        orden += trozos.indices.filter { puntos[it] > 0 }.sortedByDescending { puntos[it] }
        // Sin pistas: el principio y trozos repartidos por todo el audio.
        if (orden.isEmpty()) orden += repartidos(trozos.size)
        val elegidos = sortedSetOf<Int>()
        var usados = 0
        for (i in orden.distinct()) {
            val t = trozos[i].sumOf { Prompts.tokens(it.texto) + 1 }
            if (usados + t > maxTokens) continue
            elegidos += i; usados += t
        }
        if (elegidos.isEmpty()) elegidos += 0
        val res = ArrayList<LineaTranscripcion>()
        var anterior = -1
        for (i in elegidos) {
            if (anterior >= 0 && i != anterior + 1) res += LineaTranscripcion(trozos[i].first().inicioMs, SALTO)
            res += trozos[i]; anterior = i
        }
        return res
    }

    /** Índices repartidos de forma uniforme (primero, último y los del medio alternando). */
    private fun repartidos(n: Int): List<Int> {
        if (n <= 0) return emptyList()
        val res = ArrayList<Int>()
        var paso = n
        while (paso >= 1 && res.size < n) {
            for (i in 0 until n step paso) if (i !in res) res += i
            if (paso == 1) break
            paso /= 2
        }
        return res
    }

    const val SALTO = "[…]"

    /** Petición: instrucciones, transcripción (o fragmentos), historial reciente y la pregunta. */
    fun peticion(t: TextosChat, contexto: List<LineaTranscripcion>, completa: Boolean, historial: List<TurnoChat>, pregunta: String, temperatura: Float? = null) = PeticionLlm(
        sistema = t.sistema,
        usuario = buildString {
            if (!completa) appendLine(t.parcial)
            appendLine("Transcripción:")
            appendLine("<<<")
            contexto.forEach { appendLine(it.texto) }
            appendLine(">>>")
            val previos = historial.takeLast(MAX_TURNOS).filter { it.texto.isNotBlank() }
            if (previos.isNotEmpty()) {
                appendLine()
                appendLine(t.historial)
                previos.forEach { p -> appendLine((if (p.usuario) "Usuario: " else "Asistente: ") + p.texto.trim().take(MAX_CARACTERES_TURNO)) }
            }
            appendLine()
            append(t.pregunta).append(' ').append(pregunta.trim())
        },
        maxTokensSalida = MAX_SALIDA,
        temperatura = temperatura ?: 0.2f,
    )

    /** Tokens del historial y la pregunta (para restarlos del contexto). */
    fun tokensExtra(historial: List<TurnoChat>, pregunta: String): Int =
        historial.takeLast(MAX_TURNOS).sumOf { Prompts.tokens(it.texto.take(MAX_CARACTERES_TURNO)) + 4 } + Prompts.tokens(pregunta) + 200
}
