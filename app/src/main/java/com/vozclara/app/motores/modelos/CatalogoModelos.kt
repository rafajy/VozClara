package com.vozclara.app.motores.modelos

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Calidad que se elige en modo Medio; cada una apunta a un modelo Whisper. */
enum class CalidadAsr { RAPIDO, EQUILIBRADO, PRECISO }

@Serializable
data class ModeloWhisper(
    val id: String,
    val nombre: String,
    val calidad: CalidadAsr,
    val url: String,
    val bytes: Long,
    val sha256: String,
    /** 1–5, para la lista de Ajustes. */
    val precision: Int,
    val velocidad: Int,
    val ramMb: Int,
    val predeterminado: Boolean = false,
    val soloAvanzado: Boolean = false,
)

@Serializable
data class Catalogo(val version: Int, val verificado: String = "", val whisper: List<ModeloWhisper>)

/** Lee `assets/catalogo_modelos.json` (URL, tamaño y SHA-256 verificados de cada modelo). */
object CatalogoModelos {
    private val json = Json { ignoreUnknownKeys = true }

    fun leer(contexto: Context): Catalogo =
        contexto.assets.open("catalogo_modelos.json").use { json.decodeFromString(Catalogo.serializer(), it.readBytes().decodeToString()) }

    fun desdeTexto(texto: String): Catalogo = json.decodeFromString(Catalogo.serializer(), texto)

    /** Modelo que corresponde a una calidad: el predeterminado de esa calidad o el primero que no sea solo de Avanzado. */
    fun paraCalidad(catalogo: Catalogo, calidad: CalidadAsr): ModeloWhisper? {
        val deCalidad = catalogo.whisper.filter { it.calidad == calidad && !it.soloAvanzado }
        return deCalidad.firstOrNull { it.predeterminado } ?: deCalidad.lastOrNull()
    }

    fun predeterminado(catalogo: Catalogo): ModeloWhisper =
        catalogo.whisper.firstOrNull { it.predeterminado } ?: catalogo.whisper.first()
}
