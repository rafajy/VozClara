package com.vozclara.app.gestion

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.Subtitles
import androidx.compose.material.icons.outlined.Summarize
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.Summarize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TriStateCheckbox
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
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vozclara.app.R
import com.vozclara.app.comun.Formato
import com.vozclara.app.datos.bd.Audio
import com.vozclara.app.datos.bd.AudioConEstado
import com.vozclara.app.datos.bd.Etiqueta
import com.vozclara.app.datos.bd.OrigenAudio

/** Icono, nombre accesible y color de cada categoría de estado (docs/03_DISENO_UI.md). */
private data class InfoEstado(val categoria: CategoriaEstado, val nombre: Int, val encendido: androidx.compose.ui.graphics.vector.ImageVector, val apagado: androidx.compose.ui.graphics.vector.ImageVector)

private val ESTADOS = listOf(
    InfoEstado(CategoriaEstado.TRATADO, R.string.estado_tratado, Icons.Rounded.AutoFixHigh, Icons.Outlined.AutoFixHigh),
    InfoEstado(CategoriaEstado.TRANSCRITO, R.string.estado_transcrito, Icons.Rounded.Subtitles, Icons.Outlined.Subtitles),
    InfoEstado(CategoriaEstado.HABLANTES, R.string.estado_hablantes, Icons.Rounded.Groups, Icons.Outlined.Groups),
    InfoEstado(CategoriaEstado.RESUMIDO, R.string.estado_resumido, Icons.Rounded.Summarize, Icons.Outlined.Summarize),
)

/**
 * Iconos de estado: tratado, transcrito, con hablantes, resumido. Encendido = color primario relleno;
 * apagado = contorno gris. TalkBack lee un solo texto: «Tratado: sí, Transcrito: no…».
 */
@Composable
fun IconosEstado(e: AudioConEstado, modifier: Modifier = Modifier) {
    val textos = ESTADOS.map { i ->
        val nombre = stringResource(i.nombre)
        if (LogicaGestion.valor(e, i.categoria)) stringResource(R.string.estado_si, nombre) else stringResource(R.string.estado_no, nombre)
    }
    val descripcion = textos.joinToString(", ")
    Row(
        modifier.clearAndSetSemantics { contentDescription = descripcion },
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ESTADOS.forEach { i ->
            val on = LogicaGestion.valor(e, i.categoria)
            Icon(
                if (on) i.encendido else i.apagado,
                contentDescription = null,
                tint = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
fun DialogoRenombrar(nombreActual: String, alCancelar: () -> Unit, alGuardar: (String) -> Unit) {
    var texto by rememberSaveable { mutableStateOf(nombreActual) }
    val valido = texto.isNotBlank()
    AlertDialog(
        onDismissRequest = alCancelar,
        title = { Text(stringResource(R.string.renombrar_titulo)) },
        text = {
            OutlinedTextField(
                value = texto,
                onValueChange = { texto = it.take(200) },
                label = { Text(stringResource(R.string.renombrar_campo)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { if (valido) alGuardar(texto) }),
            )
        },
        confirmButton = { TextButton(onClick = { alGuardar(texto) }, enabled = valido) { Text(stringResource(R.string.accion_guardar)) } },
        dismissButton = { TextButton(onClick = alCancelar) { Text(stringResource(R.string.accion_cancelar)) } },
    )
}

@Composable
fun DialogoInfo(a: Audio, etiquetas: List<String>, alCerrar: () -> Unit) {
    val contexto = LocalContext.current
    val filas = listOf(
        R.string.info_formato to a.formato.ifEmpty { "—" },
        R.string.info_frecuencia to if (a.frecuencia > 0) stringResource(R.string.info_frecuencia_valor, a.frecuencia) else "—",
        R.string.info_canales to when (a.canales) {
            1 -> stringResource(R.string.info_mono); 2 -> stringResource(R.string.info_estereo); else -> a.canales.toString()
        },
        R.string.info_duracion to Formato.duracion(a.duracionMs),
        R.string.info_tamano to Formato.tamano(contexto, a.tamanoBytes),
        R.string.info_origen to stringResource(
            when (a.origen) { OrigenAudio.GRABADO -> R.string.origen_grabado; OrigenAudio.COMPARTIDO -> R.string.origen_compartido; else -> R.string.origen_importado },
        ),
        R.string.info_fecha to Formato.fecha(a.creadoEn),
        R.string.info_etiquetas to etiquetas.joinToString(", ").ifEmpty { stringResource(R.string.info_ninguna) },
    )
    AlertDialog(
        onDismissRequest = alCerrar,
        title = { Text(a.nombre, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                filas.forEach { (etiqueta, valor) ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                        Text(stringResource(etiqueta), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(0.4f))
                        Text(valor, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(0.6f))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = alCerrar) { Text(stringResource(R.string.accion_cerrar)) } },
    )
}

/**
 * Etiquetas de uno o varios audios: casilla por etiqueta (indeterminada si solo algunos la tienen),
 * campo para crear una nueva y botón para borrar etiquetas.
 */
@Composable
fun DialogoEtiquetas(
    ids: Set<Long>,
    etiquetas: List<Etiqueta>,
    porAudio: Map<Long, Set<Long>>,
    alPoner: (Long, Boolean) -> Unit,
    alCrear: (String) -> Unit,
    alBorrar: (Long) -> Unit,
    alCerrar: () -> Unit,
) {
    var nueva by rememberSaveable { mutableStateOf("") }
    val crear = { if (nueva.isNotBlank()) { alCrear(nueva); nueva = "" } }
    AlertDialog(
        onDismissRequest = alCerrar,
        title = { Text(stringResource(R.string.etiquetas_titulo)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(
                    value = nueva,
                    onValueChange = { nueva = it.take(40) },
                    label = { Text(stringResource(R.string.etiquetas_nueva)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { crear() }),
                    modifier = Modifier.fillMaxWidth(),
                )
                TextButton(onClick = crear, enabled = nueva.isNotBlank(), modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.etiquetas_crear))
                }
                HorizontalDivider()
                if (etiquetas.isEmpty()) {
                    Text(stringResource(R.string.etiquetas_vacio), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 12.dp))
                }
                etiquetas.forEach { et ->
                    val cuantos = ids.count { et.id in porAudio[it].orEmpty() }
                    val estado = when (cuantos) { 0 -> ToggleableState.Off; ids.size -> ToggleableState.On; else -> ToggleableState.Indeterminate }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .toggleable(value = estado == ToggleableState.On, role = Role.Checkbox) { alPoner(et.id, estado != ToggleableState.On) },
                        ) {
                            TriStateCheckbox(state = estado, onClick = null)
                            Text(et.nombre, modifier = Modifier.padding(start = 12.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        IconButton(onClick = { alBorrar(et.id) }) {
                            Icon(Icons.Rounded.Delete, contentDescription = stringResource(R.string.cd_borrar_etiqueta, et.nombre))
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = alCerrar) { Text(stringResource(R.string.accion_aceptar)) } },
    )
}

/** Comparte los audios originales con otras apps (FileProvider). Devuelve false si no hay ninguna app. */
fun compartirAudios(contexto: Context, audios: List<Audio>, vm: GestionViewModel): Boolean {
    if (audios.isEmpty()) return true
    val uris = audios.map { vm.uriCompartir(it) }
    val intento = if (uris.size == 1) {
        Intent(Intent.ACTION_SEND).setType(vm.mime(audios[0])).putExtra(Intent.EXTRA_STREAM, uris[0])
    } else {
        Intent(Intent.ACTION_SEND_MULTIPLE).setType("audio/*").putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
    }
    intento.clipData = ClipData.newRawUri(null, uris[0]).apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } }
    intento.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    return runCatching {
        contexto.startActivity(Intent.createChooser(intento, contexto.getString(R.string.compartir_titulo)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }.isSuccess
}
