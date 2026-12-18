package com.vozclara.app.resumen

import android.content.Context
import com.vozclara.app.motores.llm.PeticionLlm
import com.vozclara.app.texto.Documento
import com.vozclara.app.texto.Parrafos
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Contenido de `assets/plantillas_resumen.json`: los textos que se envían al modelo (no son interfaz). */
@Serializable
data class TextosPrompt(
    val version: Int = 1,
    val sistema: String,
    val plantillas: List<PlantillaPrompt>,
    val tipos: Map<String, String>,
    val elementos: Map<String, String>,
    val parcial: String,
    val final: String,
    val marcas: String,
) {
    fun contexto(plantilla: String): String = plantillas.firstOrNull { it.id == plantilla }?.contexto
        ?: plantillas.first { it.id == AjustesResumen.PLANTILLA_AUTO }.contexto
}

@Serializable
data class PlantillaPrompt(val id: String, val contexto: String)

/** Línea de la transcripción tal como se envía: `[mm:ss] Hablante: texto`. */
data class LineaTranscripcion(val inicioMs: Long, val texto: String)

/**
 * Construcción de prompts y troceado (lógica pura, con tests). Las transcripciones que no caben en una petición se
 * resumen por partes y después se resume el conjunto de los resúmenes parciales (resumen jerárquico).
 */
object Prompts {
    private val json = Json { ignoreUnknownKeys = true }

    fun leer(contexto: Context): TextosPrompt =
        contexto.assets.open("plantillas_resumen.json").use { desdeTexto(it.readBytes().decodeToString()) }

    fun desdeTexto(t: String): TextosPrompt = json.decodeFromString(TextosPrompt.serializer(), t)

    /** Marca [mm:ss] (o [h:mm:ss] desde una hora). */
    fun marca(ms: Long): String {
        val s = ms / 1000
        val h = s / 3600; val m = (s % 3600) / 60; val ss = s % 60
        return if (h > 0) "[%d:%02d:%02d]".format(h, m, ss) else "[%02d:%02d]".format(m, ss)
    }

    /** Milisegundos de una marca `mm:ss` o `h:mm:ss` (sin corchetes); null si no lo es. */
    fun leerMarca(t: String): Long? {
        val p = t.trim().split(':').map { it.toLongOrNull() ?: return null }
        return when (p.size) {
            2 -> if (p[1] < 60) (p[0] * 60 + p[1]) * 1000 else null
            3 -> if (p[1] < 60 && p[2] < 60) (p[0] * 3600 + p[1] * 60 + p[2]) * 1000 else null
            else -> null
        }
    }

    /** Líneas por turno de hablante (o por párrafo si no hay hablantes). */
    fun lineas(d: Documento): List<LineaTranscripcion> {
        val bloques = if (d.conHablantes) Parrafos.turnos(d.segmentos, d.hablantes) else Parrafos.agrupar(d.segmentos)
        return bloques.filter { it.texto.isNotBlank() }.map { b ->
            val quien = b.hablante?.nombre?.let { "$it: " }.orEmpty()
            LineaTranscripcion(b.inicioMs, "${marca(b.inicioMs)} $quien${b.texto}")
        }
    }

    /**
     * Estimación prudente de tokens para español: ≈3,5 caracteres por token (Gemma y los modelos de nube suelen dar
     * ≈4; las marcas [mm:ss] y los nombres gastan algo más). Antes 3: trozos un 14 % más pequeños de lo necesario.
     */
    fun tokens(texto: String): Int = (texto.length * 2 + 6) / 7

    /** Caracteres que caben en [tokens] según [tokens]. */
    fun caracteres(tokens: Int): Int = tokens * 7 / 2

    /**
     * Parte las líneas en trozos de como mucho [maxTokens] (sin cortar líneas salvo que una sola no quepa, que se
     * parte por frases o por longitud).
     */
    fun trocear(lineas: List<LineaTranscripcion>, maxTokens: Int): List<List<LineaTranscripcion>> {
        val limite = maxTokens.coerceAtLeast(200)
        val res = ArrayList<List<LineaTranscripcion>>()
        var actual = ArrayList<LineaTranscripcion>()
        var usados = 0
        for (l in lineas.flatMap { partirLinea(it, limite) }) {
            val t = tokens(l.texto) + 1
            if (usados + t > limite && actual.isNotEmpty()) { res += actual; actual = ArrayList(); usados = 0 }
            actual += l; usados += t
        }
        if (actual.isNotEmpty()) res += actual
        return res
    }

    private fun partirLinea(l: LineaTranscripcion, limite: Int): List<LineaTranscripcion> {
        if (tokens(l.texto) <= limite) return listOf(l)
        val maxCar = caracteres(limite) - 3
        val partes = ArrayList<String>()
        var resto = l.texto
        while (resto.length > maxCar) {
            val corte = resto.lastIndexOf(". ", maxCar).takeIf { it > maxCar / 2 }?.plus(1) ?: resto.lastIndexOf(' ', maxCar).takeIf { it > 0 } ?: maxCar
            partes += resto.substring(0, corte).trim(); resto = resto.substring(corte).trim()
        }
        if (resto.isNotEmpty()) partes += resto
        return partes.map { LineaTranscripcion(l.inicioMs, it) }
    }

    fun sistema(t: TextosPrompt, p: PeticionResumen): String = p.promptSistema.ifBlank { t.sistema }

    /** Instrucciones comunes (contexto, estructura, extensión, elementos, marcas, instrucciones del usuario). */
    fun instrucciones(t: TextosPrompt, p: PeticionResumen, propia: PlantillaPropia? = null): String = buildString {
        appendLine("Contexto: ${t.contexto(if (propia != null) AjustesResumen.PLANTILLA_AUTO else p.plantilla)}")
        appendLine("Estructura: ${t.tipos[p.tipo] ?: t.tipos.getValue(TipoResumen.IDEAS.name)}")
        // Los capítulos son solo una lista: ni extensión ni secciones añadidas.
        if (p.tipo != TipoResumen.CAPITULOS.name) {
            // Bloque 7: límite firme. En el móvil (c22) un «Medio» de 350 palabras salió con ≈800, y cada palabra de más
            // es tiempo de escritura (la parte lenta del resumen local).
            appendLine("Extensión: como máximo unas ${ExtensionResumen.de(p.extension).palabras} palabras en total, contando las secciones añadidas. Sé conciso: sin repetir ideas, sin introducción ni despedida.")
            p.elementos.mapNotNull { t.elementos[it] }.forEach { appendLine(it) }
        }
        appendLine(t.marcas)
        propia?.instrucciones?.takeIf { it.isNotBlank() && it.trim() != p.instrucciones.trim() }?.let { appendLine("Instrucciones de la plantilla: ${it.trim()}") }
        p.instrucciones.takeIf { it.isNotBlank() }?.let { appendLine("Instrucciones del usuario (síguelas): ${it.trim()}") }
        append("Escribe en español.")
    }

    /** Petición de un resumen directo de toda la transcripción. */
    fun directo(t: TextosPrompt, p: PeticionResumen, lineas: List<LineaTranscripcion>, maxSalida: Int, propia: PlantillaPropia? = null) = PeticionLlm(
        sistema = sistema(t, p),
        usuario = instrucciones(t, p, propia) + "\n\nTranscripción:\n<<<\n" + lineas.joinToString("\n") { it.texto } + "\n>>>",
        maxTokensSalida = maxSalida,
        temperatura = p.temperatura,
    )

    /**
     * Petición de las notas parciales de un trozo. Bloque 3 (R1): no depende del tipo de resumen, de la plantilla ni de
     * los elementos (solo del trozo, del prompt de sistema, de la temperatura y de si es «Detallado»), así que todos los
     * resúmenes de la misma transcripción comparten las notas guardadas y cada uno solo hace su paso final.
     */
    fun parcial(t: TextosPrompt, p: PeticionResumen, trozo: List<LineaTranscripcion>, parte: Int, total: Int, maxSalida: Int) = PeticionLlm(
        sistema = sistema(t, p),
        usuario = t.parcial.replace("{PARTE}", "$parte").replace("{TOTAL}", "$total").replace("{PALABRAS}", "${palabrasParcial(p)}") +
            "\n\nTranscripción (parte $parte de $total):\n<<<\n" + trozo.joinToString("\n") { it.texto } + "\n>>>",
        maxTokensSalida = maxSalida,
        temperatura = p.temperatura,
    )

    /** Petición del resumen final a partir de los parciales. */
    fun final(t: TextosPrompt, p: PeticionResumen, parciales: List<String>, maxSalida: Int, propia: PlantillaPropia? = null) = PeticionLlm(
        sistema = sistema(t, p),
        usuario = t.final + "\n\n" + instrucciones(t, p, propia) + "\n\nResúmenes parciales:\n<<<\n" +
            parciales.mapIndexed { i, s -> "### Parte ${i + 1}\n${s.trim()}" }.joinToString("\n\n") + "\n>>>",
        maxTokensSalida = maxSalida,
        temperatura = p.temperatura,
    )

    /**
     * Palabras de las notas de cada parte: dos niveles para que casi todos los resúmenes compartan las notas (R1):
     * 250 hasta «Medio» y 400 en «Detallado».
     */
    fun palabrasParcial(p: PeticionResumen): Int = if (ExtensionResumen.de(p.extension) == ExtensionResumen.DETALLADO) 400 else 250

    /** Tokens de salida para una extensión (con margen: el español gasta ≈1,6 tokens por palabra). */
    fun maxSalida(p: PeticionResumen): Int =
        if (p.tipo == TipoResumen.CAPITULOS.name) 900 else (ExtensionResumen.de(p.extension).palabras * 3 + 600).coerceAtMost(4096)
}
