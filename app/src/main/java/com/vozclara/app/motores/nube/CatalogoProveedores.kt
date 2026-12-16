package com.vozclara.app.motores.nube

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** GRATIS (cupo que se renueva), CREDITO (saldo de regalo que se pausa al agotarse) o PAGO (pago por uso). */
enum class TipoProveedor { GRATIS, CREDITO, PAGO }

/** Límites orientativos del plan gratuito o del crédito (05_MODELOS_IA.md §4). Todos opcionales. */
@Serializable
data class Limites(
    val peticionesMin: Int? = null,
    val peticionesDia: Int? = null,
    val audioSegHora: Int? = null,
    val audioSegDia: Int? = null,
    val audioSegMes: Int? = null,
    val neuronasDia: Int? = null,
    val neuronasMinAudio: Double? = null,
    val credito: Double? = null,
    val moneda: String? = null,
    /** Coste aproximado por hora de audio (para estimar el saldo de los de crédito). */
    val costeHora: Double? = null,
    /** Resumen y chat: tokens (entrada + salida) al día. */
    val tokensDia: Long? = null,
)

@Serializable
data class Proveedor(
    val id: String,
    val nombre: String,
    val tipo: TipoProveedor,
    /** Formato de la API (qué cliente lo atiende): openai, gemini, mistral, cloudflare, elevenlabs, deepgram, assemblyai, speechmatics, gladia. */
    val api: String,
    val endpoint: String,
    /** URL barata para «Probar conexión». */
    val prueba: String,
    val consola: String,
    val docs: String = "",
    val modelos: List<String>,
    val hablantes: Boolean = false,
    /** Modelo que se usa cuando se piden hablantes (OpenAI: `gpt-4o-transcribe-diarize`); vacío = el elegido. */
    val modeloHablantes: String = "",
    val vivo: Boolean = false,
    /** Transcripción en vivo: URL del WebSocket (Gladia: la del POST que la devuelve). */
    val vivoUrl: String = "",
    /** Modelos de streaming (el primero es el predeterminado). */
    val vivoModelos: List<String> = emptyList(),
    val entrenaConDatos: Boolean = false,
    /** Cloudflare: además del token hace falta el ID de cuenta. */
    val necesitaCuenta: Boolean = false,
    /** Duración máxima de cada trozo que se envía (los audios más largos se trocean por silencios). */
    val maxSegundosTrozo: Int = 600,
    /** flac o wav. */
    val formatoTrozo: String = "flac",
    val limites: Limites = Limites(),
    /** Resumen y chat: tokens de entrada que caben en una petición (texto más largo → troceado jerárquico). */
    val maxTokensEntrada: Int = 0,
)

@Serializable
data class CatalogoNube(
    val version: Int, val verificado: String = "", val transcripcion: List<Proveedor>,
    /** Proveedores de resumen y chat (fase 12). Con el mismo id que uno de transcripción comparten la clave. */
    val resumen: List<Proveedor> = emptyList(),
) {
    fun proveedor(id: String): Proveedor? = transcripcion.firstOrNull { it.id == id } ?: resumen.firstOrNull { it.id == id }
    fun deResumen(id: String): Proveedor? = resumen.firstOrNull { it.id == id }
    /** Un proveedor por id (para las claves): primero los de transcripción. */
    val todos: List<Proveedor> get() = transcripcion + resumen.filter { r -> transcripcion.none { it.id == r.id } }
}

/** Lee `assets/proveedores.json` (endpoints, modelos y límites verificados; nada de esto va en el código). */
object CatalogoProveedores {
    private val json = Json { ignoreUnknownKeys = true }

    fun leer(contexto: Context): CatalogoNube =
        contexto.assets.open("proveedores.json").use { desdeTexto(it.readBytes().decodeToString()) }

    fun desdeTexto(texto: String): CatalogoNube = json.decodeFromString(CatalogoNube.serializer(), texto)
}
