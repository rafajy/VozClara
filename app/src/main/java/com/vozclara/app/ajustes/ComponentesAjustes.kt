package com.vozclara.app.ajustes

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** Título de un grupo de opciones dentro de una sección de Ajustes. */
@Composable
internal fun Cabecera(texto: String) {
    Text(
        texto,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier
            .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp)
            .semantics { heading() },
    )
}

@Composable
internal fun OpcionRadio(titulo: String, descripcion: String?, seleccionado: Boolean, alElegir: () -> Unit) {
    ListItem(
        leadingContent = { RadioButton(selected = seleccionado, onClick = null) },
        supportingContent = descripcion?.let { { Text(it) } },
        modifier = Modifier.selectable(selected = seleccionado, role = Role.RadioButton, onClick = alElegir)) { Text(titulo) }
}

/** Grupo de opciones excluyentes. */
@Composable
internal fun <T> GrupoRadio(opciones: List<Pair<T, String>>, elegido: T, descripciones: Map<T, String> = emptyMap(), alElegir: (T) -> Unit) {
    Column(Modifier.selectableGroup()) {
        opciones.forEach { (valor, texto) -> OpcionRadio(texto, descripciones[valor], valor == elegido) { alElegir(valor) } }
    }
}

/** Fila con interruptor; toda la fila responde al toque (objetivo ≥ 48 dp). */
@Composable
internal fun FilaInterruptor(titulo: String, descripcion: String?, valor: Boolean, habilitado: Boolean = true, alCambiar: (Boolean) -> Unit) {
    ListItem(
        supportingContent = descripcion?.let { { Text(it) } },
        trailingContent = { Switch(checked = valor, onCheckedChange = null, enabled = habilitado) },
        modifier = Modifier.toggleable(value = valor, enabled = habilitado, role = Role.Switch, onValueChange = alCambiar),
    ) { Text(titulo) }
}

/** Fila que hace una acción (abrir otra pantalla, borrar…). */
@Composable
internal fun FilaAccion(titulo: String, descripcion: String?, icono: ImageVector? = null, peligro: Boolean = false, alTocar: () -> Unit) {
    ListItem(
        leadingContent = icono?.let {
            { Icon(it, contentDescription = null, tint = if (peligro) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary) }
        },
        supportingContent = descripcion?.let { { Text(it) } },
        modifier = Modifier.heightIn(min = 56.dp).clickable(role = Role.Button, onClick = alTocar),
    ) { Text(titulo, color = if (peligro) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface) }
}

/** Par «etiqueta: valor» de solo lectura (Diagnóstico, Almacenamiento). */
@Composable
internal fun FilaDato(etiqueta: String, valor: String) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.Top,
    ) {
        Text(etiqueta, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(0.45f))
        Text(valor, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(0.55f))
    }
}
