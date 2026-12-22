package com.vozclara.app.ajustes

import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Analytics
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.MonitorHeart
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Summarize
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.ui.graphics.vector.ImageVector
import com.vozclara.app.R

/** Las 12 secciones de Ajustes (docs/01_ESPECIFICACION.md §10), en el orden de la especificación. */
enum class SeccionAjustes(@StringRes val titulo: Int, @StringRes val descripcion: Int, val icono: ImageVector) {
    APARIENCIA(R.string.ajustes_apariencia, R.string.ajustes_apariencia_desc, Icons.Rounded.Palette),
    INFO_PROCESO(R.string.ajustes_info_proceso, R.string.ajustes_info_proceso_desc, Icons.Rounded.Info),
    MODELOS_VOZ(R.string.ajustes_modelos_voz, R.string.ajustes_modelos_voz_desc, Icons.Rounded.RecordVoiceOver),
    MODELOS_RESUMEN(R.string.ajustes_modelos_resumen, R.string.ajustes_modelos_resumen_desc, Icons.Rounded.Summarize),
    MODELOS_HABLANTES(R.string.ajustes_modelos_hablantes, R.string.ajustes_modelos_hablantes_desc, Icons.Rounded.Groups),
    RENDIMIENTO_CONFIG(R.string.ajustes_rendimiento_config, R.string.ajustes_rendimiento_config_desc, Icons.Rounded.Memory),
    RENDIMIENTO_VOZ(R.string.ajustes_rendimiento_voz, R.string.ajustes_rendimiento_voz_desc, Icons.Rounded.Speed),
    /** Corrección 11: comparar modelos de grabación y de vivo con un trozo al azar de una grabación. */
    EVALUACION_MODELOS(R.string.ajustes_evaluacion, R.string.ajustes_evaluacion_desc, Icons.Rounded.Analytics),
    LABORATORIO(R.string.ajustes_laboratorio, R.string.ajustes_laboratorio_desc, Icons.Rounded.Science),
    DIAGNOSTICO(R.string.ajustes_diagnostico, R.string.ajustes_diagnostico_desc, Icons.Rounded.MonitorHeart),
    GENERALES(R.string.ajustes_generales, R.string.ajustes_generales_desc, Icons.Rounded.Tune),
    PRIVACIDAD(R.string.ajustes_privacidad, R.string.ajustes_privacidad_desc, Icons.Rounded.Lock),
    ALMACENAMIENTO(R.string.ajustes_almacenamiento, R.string.ajustes_almacenamiento_desc, Icons.Rounded.Backup),
    ;

    companion object {
        fun desde(nombre: String): SeccionAjustes = entries.firstOrNull { it.name == nombre } ?: APARIENCIA
    }
}
