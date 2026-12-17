package com.vozclara.app.resumen

import androidx.annotation.StringRes
import com.vozclara.app.R
import kotlinx.serialization.Serializable

/** Estructura de salida (E §7). La instrucción exacta de cada una está en `assets/plantillas_resumen.json`. */
enum class TipoResumen(@StringRes val titulo: Int) {
    PARRAFO(R.string.resumen_tipo_parrafo),
    ESQUEMA(R.string.resumen_tipo_esquema),
    IDEAS(R.string.resumen_tipo_ideas),
    ACADEMICO(R.string.resumen_tipo_academico),
    ACTA(R.string.resumen_tipo_acta),
    ENTREVISTA(R.string.resumen_tipo_entrevista),
    CRONOLOGICO(R.string.resumen_tipo_cronologico),
    EJECUTIVO(R.string.resumen_tipo_ejecutivo),
    TEMATICO(R.string.resumen_tipo_tematico),
    /** Bloque 3: índice de capítulos «- [mm:ss] Título» (se muestra también en Texto). */
    CAPITULOS(R.string.resumen_tipo_capitulos),
    ;

    companion object { fun de(n: String): TipoResumen = entries.firstOrNull { it.name == n } ?: IDEAS }
}

/** Extensión con su límite orientativo de palabras (05_MODELOS_IA.md §5). */
enum class ExtensionResumen(@StringRes val titulo: Int, val palabras: Int) {
    RAPIDO(R.string.resumen_ext_rapido, 60),
    BREVE(R.string.resumen_ext_breve, 150),
    MEDIO(R.string.resumen_ext_medio, 350),
    DETALLADO(R.string.resumen_ext_detallado, 800),
    ;

    companion object { fun de(n: String): ExtensionResumen = entries.firstOrNull { it.name == n } ?: MEDIO }
}

/** Elementos opcionales (casillas). */
enum class ElementoResumen(@StringRes val titulo: Int) {
    TAREAS(R.string.resumen_el_tareas),
    DECISIONES(R.string.resumen_el_decisiones),
    PREGUNTAS(R.string.resumen_el_preguntas),
    CITAS(R.string.resumen_el_citas),
    PUNTOS_CLAVE(R.string.resumen_el_puntos),
    PALABRAS_CLAVE(R.string.resumen_el_palabras),
}

/** Motor elegido en Medio/Avanzado (en Simple siempre Automático). */
enum class MotorResumenElegido(@StringRes val titulo: Int) {
    AUTOMATICO(R.string.resumen_motor_auto), LOCAL(R.string.resumen_motor_local), NUBE(R.string.resumen_motor_nube)
}

/** Plantilla propia del usuario (nombre, tipo, extensión e instrucciones). */
@Serializable
data class PlantillaPropia(
    val id: String,
    val nombre: String,
    val tipo: String = TipoResumen.IDEAS.name,
    val extension: String = ExtensionResumen.MEDIO.name,
    val instrucciones: String = "",
)

/** Opciones de Resumir guardadas en DataStore (JSON). */
@Serializable
data class AjustesResumen(
    /** Id de plantilla predefinida (`assets/plantillas_resumen.json`), `auto` o el id de una propia. */
    val plantilla: String = PLANTILLA_AUTO,
    val extension: String = ExtensionResumen.MEDIO.name,
    val tipos: List<String> = listOf(TipoResumen.IDEAS.name),
    val instrucciones: String = "",
    val elementos: List<String> = listOf(ElementoResumen.PUNTOS_CLAVE.name),
    val motor: String = MotorResumenElegido.AUTOMATICO.name,
    /** Avanzado: proveedor exacto para «Nube» (null = el primero disponible). */
    val proveedor: String? = null,
    /** Modelo local (Gemma); null = el predeterminado del catálogo. */
    val modeloLocal: String? = null,
    /** Avanzado: temperatura (null = la del motor). */
    val temperatura: Float? = null,
    /** Avanzado: prompt de sistema propio (vacío = el de la app). */
    val promptSistema: String = "",
    /** Avanzado: tokens de transcripción por trozo (0 = automático según el motor). */
    val tokensTrozo: Int = 0,
    val plantillasPropias: List<PlantillaPropia> = emptyList(),
    /** Motor del chat con el audio (Medio/Avanzado; en Simple siempre Automático). Fase 13. */
    val motorChat: String = MotorResumenElegido.AUTOMATICO.name,
) {
    companion object { const val PLANTILLA_AUTO = "auto" }
}

/** Todo lo que define un resumen concreto (se guarda en el resumen para regenerarlo igual). */
@Serializable
data class PeticionResumen(
    val plantilla: String = AjustesResumen.PLANTILLA_AUTO,
    val tipo: String = TipoResumen.IDEAS.name,
    val extension: String = ExtensionResumen.MEDIO.name,
    val instrucciones: String = "",
    val elementos: List<String> = emptyList(),
    val temperatura: Float? = null,
    val promptSistema: String = "",
    val tokensTrozo: Int = 0,
    /** Local: id del modelo; nube: cadena de proveedores y su modelo. */
    val local: String? = null,
    val nube: List<String> = emptyList(),
    val modelosNube: Map<String, String> = emptyMap(),
    /** Con local instalado, si la nube falla por cupos o red se termina en el móvil. */
    val respaldoLocal: String? = null,
    /** Plantilla propia usada (copiada: regenerar da el mismo resultado aunque luego se cambie o se borre). */
    val propia: PlantillaPropia? = null,
    /** Regenerar: resumen anterior que se borra cuando este termina bien. */
    val sustituye: Long? = null,
)
