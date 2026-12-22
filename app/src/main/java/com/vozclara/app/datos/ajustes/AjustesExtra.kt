package com.vozclara.app.datos.ajustes

import kotlinx.serialization.Serializable

/** Ajustes › Apariencia (además de tema y color dinámico). */
@Serializable
data class AjustesApariencia(
    /** Color de acento manual cuando el color dinámico está apagado (índice de [ACENTOS]; 0 = el de VozClara). */
    val acento: Int = 0,
    /** Tamaño del texto de la app (se multiplica por el del sistema). */
    val escalaTexto: Float = 1f,
    /** Densidad compacta: menos relleno en listas y tarjetas (los objetivos táctiles siguen siendo ≥ 48 dp). */
    val compacta: Boolean = false,
    val reducirAnimaciones: Boolean = false,
    val altoContraste: Boolean = false,
) {
    companion object {
        /** Semillas de color de acento (ARGB). La 0 es la paleta propia de VozClara. */
        val ACENTOS = listOf(0xFF5B5BD6, 0xFF0B7A75, 0xFF2E7D32, 0xFFB3261E, 0xFFC2410C, 0xFF7B1FA2, 0xFF1565C0)
        val ESCALAS = listOf(0.85f, 1f, 1.15f, 1.3f)
    }
}

/** Ajustes › Información de procesamiento. */
@Serializable
data class AjustesProceso(
    /** Mostrar el resumen técnico (motor, modelo, tiempo, ×tiempo real) al terminar cada proceso. */
    val resumenTecnico: Boolean = true,
    /** Mostrar el porcentaje en la notificación de progreso (si no, la notificación es mínima y silenciosa). */
    val notifProgreso: Boolean = true,
    val sonidoAlTerminar: Boolean = true,
    val vibrarAlTerminar: Boolean = true,
)

/** Ajustes › Configuración de rendimiento. */
@Serializable
data class AjustesRendimiento(
    /** Aceleración del modelo de resumen local: AUTO (GPU y, si falla, CPU), GPU o CPU. */
    val aceleracion: Aceleracion = Aceleracion.AUTO,
    /**
     * Generación acelerada (bloque 4): decodificación especulativa con el «drafter» MTP que trae Gemma 4 E2B. Mismo
     * texto en calidad, varias palabras por paso. Si el modelo no la admite, se carga sin ella.
     */
    val mtp: Boolean = true,
    /** Corrección 11: núcleos KleidiAI de ARM en whisper (q8_0 y f16; eligen i8mm/dotprod/SME en tiempo de ejecución). */
    val kleidiai: Boolean = true,
    /** Procesar (tratar, transcribir, resumir) solo con el móvil cargando. */
    val soloCargando: Boolean = false,
    val nubeSoloWifi: Boolean = false,
    val descargasSoloWifi: Boolean = false,
    /** Ahorro de batería: no empezar trabajos con la batería baja. */
    val ahorroBateria: Boolean = false,
    /** Esperar entre trabajos si el móvil está muy caliente. */
    val pausarCalor: Boolean = true,
    /** Trabajos de resumen en paralelo con la nube (las transcripciones van siempre de una en una). */
    val maxSimultaneos: Int = 2,
    /** Corrección 8: con la app abierta, no apagar la pantalla mientras haya trabajos (van más rápido). */
    val pantallaEncendida: Boolean = false,
)

@Serializable
enum class Aceleracion { AUTO, GPU, CPU }

/** Acción automática tras grabar o importar un audio. */
@Serializable
enum class AccionTras { NADA, MEJORAR, TRANSCRIBIR, TODO }

/** Ajustes › Ajustes generales (además del modo y la papelera). */
@Serializable
data class AjustesGenerales(
    /** Plantilla del nombre automático de las grabaciones: {fecha}, {hora}, {n} (número de grabación del día). */
    val plantillaNombre: String = PLANTILLA_DEFECTO,
    val accionTras: AccionTras = AccionTras.NADA,
    /** Pasos de «Hacerlo todo». */
    val todoMejorar: Boolean = true,
    val todoTranscribir: Boolean = true,
    val todoResumir: Boolean = true,
    val confirmarBorrar: Boolean = false,
) {
    companion object { const val PLANTILLA_DEFECTO = "Grabación {fecha} {hora}" }
}

/** Ajustes › Privacidad y bloqueo. El modo solo local vive en [com.vozclara.app.motores.nube.AjustesNube]. */
@Serializable
data class AjustesPrivacidad(
    val bloqueo: Boolean = false,
    /** Minutos en segundo plano antes de volver a pedir la huella (0 = cada vez que se vuelve a la app). */
    val minutosBloqueo: Int = 0,
    /** FLAG_SECURE: oculta el contenido en Recientes y bloquea capturas. */
    val ocultarContenido: Boolean = false,
    /** Avisar antes de enviar a la nube con cualquier servicio (no solo con los que entrenan con los datos). */
    val avisarNube: Boolean = false,
) {
    companion object { val MINUTOS = listOf(0, 1, 5, 15, 60) }
}

/** Copia de seguridad automática (Ajustes › Almacenamiento). */
@Serializable
data class AjustesCopia(
    val frecuencia: FrecuenciaCopia = FrecuenciaCopia.NUNCA,
    /** Carpeta elegida con el selector del sistema (URI de árbol con permiso persistente). */
    val carpeta: String? = null,
    val conservar: Int = 5,
    val incluirModelos: Boolean = false,
    /** Instante de la última copia correcta (0 = nunca). */
    val ultima: Long = 0,
    val ultimoError: String? = null,
)

@Serializable
enum class FrecuenciaCopia { NUNCA, DIARIA, SEMANAL }

/**
 * Una medición de velocidad de un modelo de voz: de la prueba de rendimiento (20 s en primer plano) o, desde la
 * corrección 8, de una transcripción real de al menos [MedicionVoz.MIN_REAL_MS] ([real] = true).
 */
@Serializable
data class MedicionVoz(
    val modelo: String,
    val instante: Long,
    /** Segundos de audio por segundo de cálculo (×tiempo real; > 1 = más rápido que el tiempo real). */
    val velocidad: Float,
    val hilos: Int,
    /** Medida en una transcripción real (no en la prueba). */
    val real: Boolean = false,
    /** Fracción del tiempo con la pantalla apagada (solo en las reales). */
    val pantallaApagada: Float = 0f,
    /** Segundos de audio de la transcripción real. */
    val audioS: Int = 0,
) {
    companion object {
        const val MIN_REAL_MS = 120_000L
    }
}
