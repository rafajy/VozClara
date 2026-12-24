package com.vozclara.app.comun

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vozclara.app.R
import com.vozclara.app.motores.modelos.ModeloWhisper
import java.util.Locale

/** Una opción de un selector de modelos (corrección 11). [id] null = «automático». */
data class OpcionModelo(
    val id: String?,
    val nombre: String,
    /** Una línea: error, velocidad, tamaño… */
    val detalle: String = "",
    /** Grupo en la lista (vacío = sin cabecera). */
    val grupo: String = "",
    /** Descargado o configurado: se puede usar ya. */
    val disponible: Boolean = true,
    /** Aviso corto (en color de error si [avisoGrave]). */
    val aviso: String? = null,
    val avisoGrave: Boolean = false,
)

/**
 * Campo compacto para elegir un modelo (corrección 11: antes, filas de chips que crecían con cada modelo). Muestra el
 * elegido y su detalle; al tocarlo abre una hoja con los modelos por grupos, búsqueda (si hay muchos) y el filtro
 * «Solo disponibles». Sirve para la transcripción, el vivo, los hablantes, el resumen y la nube.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CampoSelectorModelo(
    titulo: String,
    opciones: List<OpcionModelo>,
    elegido: String?,
    modifier: Modifier = Modifier,
    habilitado: Boolean = true,
    alElegir: (String?) -> Unit,
) {
    var abierto by rememberSaveable { mutableStateOf(false) }
    val actual = opciones.firstOrNull { it.id == elegido } ?: opciones.firstOrNull { it.id == null } ?: opciones.firstOrNull()
    val descripcion = stringResource(R.string.selector_modelo_abrir, titulo)
    OutlinedCard(
        onClick = { abierto = true },
        enabled = habilitado,
        modifier = modifier.fillMaxWidth().heightIn(min = 56.dp),
    ) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(titulo, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(actual?.nombre.orEmpty(), style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                actual?.detalle?.takeIf { it.isNotBlank() }?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
                }
            }
            Icon(Icons.Rounded.ArrowDropDown, contentDescription = descripcion)
        }
    }
    if (abierto) {
        ModalBottomSheet(onDismissRequest = { abierto = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
            ListaModelos(titulo, opciones, elegido) { id -> alElegir(id); abierto = false }
        }
    }
}

/** Contenido de la hoja: búsqueda, filtro y lista por grupos. */
@Composable
fun ListaModelos(titulo: String, opciones: List<OpcionModelo>, elegido: String?, alElegir: (String?) -> Unit) {
    var buscar by rememberSaveable { mutableStateOf("") }
    val hayNoDisponibles = opciones.any { !it.disponible }
    var soloDisponibles by rememberSaveable { mutableStateOf(false) }
    val q = buscar.trim().lowercase(Locale.ROOT)
    val visibles = opciones.filter { o ->
        (!soloDisponibles || o.disponible || o.id == elegido) &&
            (q.isEmpty() || o.nombre.lowercase(Locale.ROOT).contains(q) || o.detalle.lowercase(Locale.ROOT).contains(q))
    }
    Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
        Text(titulo, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp).semantics { heading() })
        if (opciones.size > 8) {
            OutlinedTextField(
                value = buscar, onValueChange = { buscar = it }, singleLine = true,
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                placeholder = { Text(stringResource(R.string.selector_modelo_buscar)) },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            )
        }
        if (hayNoDisponibles) {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = soloDisponibles, onClick = { soloDisponibles = !soloDisponibles },
                    label = { Text(stringResource(R.string.selector_modelo_solo_disponibles)) }, modifier = Modifier.heightIn(min = 48.dp))
            }
        }
        LazyColumn(Modifier.fillMaxWidth()) {
            var grupoAnterior: String? = null
            for (o in visibles) {
                if (o.grupo.isNotEmpty() && o.grupo != grupoAnterior) {
                    val g = o.grupo
                    item(key = "g_$g") {
                        Text(g, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 12.dp, bottom = 4.dp).semantics { heading() })
                    }
                }
                grupoAnterior = o.grupo
                item(key = "o_${o.id}_${o.grupo}") { FilaOpcion(o, o.id == elegido) { alElegir(o.id) } }
            }
            if (visibles.isEmpty()) item {
                Text(stringResource(R.string.selector_modelo_ninguno), modifier = Modifier.padding(24.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun FilaOpcion(o: OpcionModelo, elegida: Boolean, alTocar: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).selectable(elegida, role = Role.RadioButton, onClick = alTocar)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = elegida, onClick = null)
        Column(Modifier.weight(1f).padding(start = 16.dp)) {
            Text(
                if (o.disponible) o.nombre else stringResource(R.string.modelo_sin_descargar, o.nombre),
                style = MaterialTheme.typography.bodyLarge,
                color = if (o.disponible) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (o.detalle.isNotBlank()) Text(o.detalle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            o.aviso?.let {
                Text(it, style = MaterialTheme.typography.bodySmall,
                    color = if (o.avisoGrave) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.tertiary)
            }
        }
    }
}

/** Textos de un modelo local del catálogo para las listas (error medido, velocidad, tamaño y avisos). */
object TextosModelo {
    @Composable
    fun detalle(m: ModeloWhisper): String {
        val c = LocalContext.current
        return buildList {
            if (m.wer > 0f) add(stringResource(R.string.modelo_error_medido, "%.1f".format(androidx.compose.ui.platform.LocalConfiguration.current.locales[0], m.wer)))
            add(stringResource(R.string.modelo_velocidad_n, m.velocidad.coerceIn(1, 5)))
            add(Formato.tamano(c, m.bytes))
        }.joinToString(" · ")
    }

    /** El aviso más importante del modelo (o null). */
    @Composable
    fun aviso(m: ModeloWhisper): Pair<String, Boolean>? {
        val n = m.notas
        return when {
            "aviso_inventa" in n -> stringResource(R.string.nota_aviso_inventa) to true
            "vivo_recomendado" in n -> stringResource(R.string.nota_vivo_recomendado) to false
            "recomendado" in n -> stringResource(R.string.nota_recomendado) to false
            "lento_movil" in n -> stringResource(R.string.nota_lento_movil) to false
            "sin_puntuacion" in n -> stringResource(R.string.nota_sin_puntuacion) to false
            "sin_tiempos" in n -> stringResource(R.string.nota_sin_tiempos) to false
            "licencia_nc" in n -> stringResource(R.string.nota_licencia_nc) to false
            "contexto_corto" in n -> stringResource(R.string.nota_contexto_corto) to false
            else -> null
        }
    }

    /** Todas las notas, para la ficha del modelo en Ajustes. */
    @Composable
    fun notas(m: ModeloWhisper): List<String> = m.notas.mapNotNull { n ->
        when (n) {
            "aviso_inventa" -> stringResource(R.string.nota_aviso_inventa)
            "vivo_recomendado" -> stringResource(R.string.nota_vivo_recomendado)
            "recomendado" -> stringResource(R.string.nota_recomendado)
            "lento_movil" -> stringResource(R.string.nota_lento_movil)
            "sin_puntuacion" -> stringResource(R.string.nota_sin_puntuacion)
            "sin_tiempos" -> stringResource(R.string.nota_sin_tiempos)
            "licencia_nc" -> stringResource(R.string.nota_licencia_nc)
            // Corrección 14: modelos de resumen y de hablantes.
            "contexto_corto" -> stringResource(R.string.nota_contexto_corto)
            "solo_ingles" -> stringResource(R.string.nota_solo_ingles)
            // Corrección 15.
            "solo_cpu" -> stringResource(R.string.nota_solo_cpu)
            else -> null
        }
    }

    /** Grupo del modelo en las listas de transcripción. */
    @Composable
    fun grupo(m: ModeloWhisper): String = stringResource(
        when {
            m.esVivo -> R.string.grupo_modelos_vivo
            m.esWhisper -> R.string.grupo_modelos_whisper
            else -> R.string.grupo_modelos_rapidos
        },
    )

    @Composable
    fun opcion(m: ModeloWhisper, disponible: Boolean): OpcionModelo {
        val a = aviso(m)
        return OpcionModelo(m.id, m.nombre, detalle(m), grupo(m), disponible, a?.first, a?.second ?: false)
    }
}
