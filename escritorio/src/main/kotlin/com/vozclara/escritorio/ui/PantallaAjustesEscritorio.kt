package com.vozclara.escritorio.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.vozclara.app.comun.ModoUso
import com.vozclara.app.comun.TemaApp
import com.vozclara.app.datos.ajustes.AjustesApariencia
import com.vozclara.escritorio.datos.Carpetas
import com.vozclara.escritorio.recursos.*
import com.vozclara.nativo.Nativo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** Ajustes del PC (fase E1): apariencia, modo de uso y «Acerca de». El resto llega con cada fase. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PantallaAjustesEscritorio(app: EstadoApp) {
    val ajustes by app.ajustes.collectAsState()
    val a = ajustes.apariencia
    Column(Modifier.fillMaxHeight().widthIn(max = 760.dp).verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Cabecera(Res.string.ajustes_apariencia)
        listOf(TemaApp.SISTEMA to Res.string.tema_sistema, TemaApp.CLARO to Res.string.tema_claro, TemaApp.OSCURO to Res.string.tema_oscuro)
            .forEach { (t, nombre) -> FilaOpcion(stringResource(nombre), ajustes.tema == t) { app.cambiarTema(t) } }

        Subtitulo(Res.string.ajustes_acento)
        val acentos = listOf(Res.string.acento_vozclara, Res.string.acento_turquesa, Res.string.acento_verde, Res.string.acento_rojo,
            Res.string.acento_naranja, Res.string.acento_morado, Res.string.acento_azul)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            acentos.forEachIndexed { i, nombre ->
                FilterChip(selected = a.acento == i, onClick = { app.cambiarApariencia { it.copy(acento = i) } },
                    label = { Text(stringResource(nombre)) }, modifier = Modifier.heightIn(min = 48.dp))
            }
        }

        Subtitulo(Res.string.ajustes_tamano_texto)
        val nombresEscala = listOf(Res.string.escala_pequeno, Res.string.escala_normal, Res.string.escala_grande, Res.string.escala_muy_grande)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AjustesApariencia.ESCALAS.forEachIndexed { i, e ->
                FilterChip(selected = a.escalaTexto == e, onClick = { app.cambiarApariencia { it.copy(escalaTexto = e) } },
                    label = { Text(stringResource(nombresEscala[i])) }, modifier = Modifier.heightIn(min = 48.dp))
            }
        }
        Subtitulo(Res.string.ajustes_densidad)
        FilaOpcion(stringResource(Res.string.densidad_comoda), !a.compacta) { app.cambiarApariencia { it.copy(compacta = false) } }
        FilaOpcion(stringResource(Res.string.densidad_compacta), a.compacta) { app.cambiarApariencia { it.copy(compacta = true) } }
        FilaInterruptor(stringResource(Res.string.ajustes_alto_contraste), a.altoContraste) { app.cambiarApariencia { x -> x.copy(altoContraste = it) } }
        FilaInterruptor(stringResource(Res.string.ajustes_reducir_animaciones), a.reducirAnimaciones) { app.cambiarApariencia { x -> x.copy(reducirAnimaciones = it) } }

        Cabecera(Res.string.modo_menu_titulo)
        Text(stringResource(Res.string.esc_modo_uso_desc), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        ModoUso.entries.forEach { m -> FilaOpcion(stringResource(m.nombre()), ajustes.modo == m) { app.cambiarModo(m) } }

        Cabecera(Res.string.esc_ajustes_acerca)
        Text(stringResource(Res.string.esc_version, System.getProperty("jpackage.app-version") ?: stringResource(Res.string.esc_version_desarrollo)))
        val motor = remember { runCatching { if (Nativo.disponible()) Nativo.version() else null }.getOrNull() }
        Text(if (motor != null) stringResource(Res.string.esc_motor_nativo, motor) else stringResource(Res.string.esc_motor_nativo_no, "libvozclara_nativo.so"))
        Text(stringResource(Res.string.esc_carpeta_datos, Carpetas.datos.absolutePath))
        val audios by produceState<Int?>(null) { value = withContext(Dispatchers.IO) { runCatching { com.vozclara.app.datos.bd.OrigenAudio.entries.sumOf { app.bd.audioDao().contarGrabadosDesde(0, it) } }.getOrNull() } }
        audios?.let { Text(pluralStringResource(Res.plurals.esc_base_datos, it, it)) }
        com.vozclara.escritorio.datos.BaseDatosEscritorio.apartada?.let {
            Text(stringResource(Res.string.esc_bd_incompatible, it.name), color = MaterialTheme.colorScheme.error)
        }
    }
}

@Composable
private fun Cabecera(t: StringResource) {
    Spacer(Modifier.height(12.dp))
    Text(stringResource(t), style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.semantics { heading() })
}

@Composable
private fun Subtitulo(t: StringResource) {
    Text(stringResource(t), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
}

@Composable
private fun FilaOpcion(texto: String, seleccionado: Boolean, alElegir: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(seleccionado, role = Role.RadioButton, onClick = alElegir),
        verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected = seleccionado, onClick = null)
        Spacer(Modifier.width(12.dp))
        Text(texto)
    }
}

@Composable
private fun FilaInterruptor(texto: String, activo: Boolean, alCambiar: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(activo, role = Role.Switch, onValueChange = alCambiar),
        verticalAlignment = Alignment.CenterVertically) {
        Text(texto, Modifier.weight(1f))
        Switch(checked = activo, onCheckedChange = null)
    }
}
