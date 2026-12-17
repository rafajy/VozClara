package com.vozclara.app.resumen

import com.vozclara.app.motores.llm.PeticionLlm

/** Fase del resumen, para la etapa visible. */
sealed interface FaseResumen {
    data object Directo : FaseResumen
    data class Parte(val n: Int, val total: Int) : FaseResumen
    data object Final : FaseResumen
}

/**
 * Resumen directo o jerárquico (lógica pura sobre un generador, con tests): si la transcripción no cabe en
 * [maxTokensEntrada], se resume por partes y después se resumen los parciales (en varios niveles si aún no caben).
 * [generar] devuelve el texto; recibe un oyente que va recibiendo el texto acumulado (solo se muestra el final).
 */
class Resumidor(
    private val textos: TextosPrompt,
    private val maxTokensEntrada: Int,
    /** Partes ya resumidas en un intento anterior (se leen en vez de generarse) y dónde guardar las nuevas. */
    private val guardados: ParcialesGuardados? = null,
    private val modelo: String = "",
    private val generar: suspend (PeticionLlm, (String) -> Unit) -> String,
) {
    /** Una parte: la guardada si existe; si no, se genera y se guarda. */
    private suspend fun parte(pet: PeticionLlm): String =
        guardados?.leer(modelo, pet) ?: generar(pet) {}.also { guardados?.guardar(modelo, pet, it) }

    suspend fun resumir(
        p: PeticionResumen,
        lineas: List<LineaTranscripcion>,
        propia: PlantillaPropia? = null,
        progreso: (Float, FaseResumen) -> Unit = { _, _ -> },
        alTexto: (String) -> Unit = {},
    ): String {
        val limite = limite(p)
        val salida = Prompts.maxSalida(p)
        if (lineas.sumOf { Prompts.tokens(it.texto) + 1 } <= limite) {
            progreso(0f, FaseResumen.Directo)
            return generar(Prompts.directo(textos, p, lineas, salida, propia), alTexto)
        }
        val salidaParcial = (Prompts.palabrasParcial(p) * 3 + 400).coerceAtMost(2048)
        var trozos = Prompts.trocear(lineas, limite)
        // Pasos totales estimados: los trozos de la primera pasada + el final (los niveles extra son raros).
        val total = trozos.size + 1
        var hechos = 0
        var parciales: List<String> = emptyList()
        repeat(MAX_NIVELES) {
            parciales = trozos.mapIndexed { i, trozo ->
                progreso((hechos.toFloat() / total).coerceAtMost(0.95f), FaseResumen.Parte(i + 1, trozos.size))
                parte(Prompts.parcial(textos, p, trozo, i + 1, trozos.size, salidaParcial)).also { hechos++ }
            }
            if (parciales.sumOf { Prompts.tokens(it) + 8 } <= limite || parciales.size <= 1) {
                progreso(hechos.toFloat() / (hechos + 1), FaseResumen.Final)
                return generar(Prompts.final(textos, p, parciales, salida, propia), alTexto)
            }
            // Los parciales aún no caben juntos: se vuelven a agrupar y resumir.
            trozos = Prompts.trocear(parciales.map { LineaTranscripcion(0, it) }, limite)
        }
        progreso(hechos.toFloat() / (hechos + 1), FaseResumen.Final)
        return generar(Prompts.final(textos, p, recortar(parciales, limite), salida, propia), alTexto)
    }

    /** Tokens de transcripción por petición: lo del ajuste (Avanzado) sin pasar del motor, menos las instrucciones. */
    fun limite(p: PeticionResumen): Int {
        val motor = (maxTokensEntrada - RESERVA_INSTRUCCIONES).coerceAtLeast(MIN_TROZO)
        return if (p.tokensTrozo > 0) p.tokensTrozo.coerceIn(MIN_TROZO, motor) else motor
    }

    /** Último recurso tras [MAX_NIVELES]: se recorta cada parcial para que quepan todos. */
    private fun recortar(parciales: List<String>, limite: Int): List<String> {
        val porParte = (Prompts.caracteres(limite) / parciales.size.coerceAtLeast(1)).coerceAtLeast(200)
        return parciales.map { it.take(porParte) }
    }

    companion object {
        const val MAX_NIVELES = 3
        const val RESERVA_INSTRUCCIONES = 800
        const val MIN_TROZO = 500
    }
}
