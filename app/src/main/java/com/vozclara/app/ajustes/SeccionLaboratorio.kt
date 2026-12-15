package com.vozclara.app.ajustes

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.vozclara.app.BuildConfig
import com.vozclara.app.R
import com.vozclara.app.comun.ui.EstadoVacio
import com.vozclara.app.datos.ajustes.Ajustes

/**
 * Laboratorio. En builds de depuración incluye «Simular grabación desde archivo» (CLAUDE.md §7):
 * la grabación toma el audio de un archivo a velocidad real en lugar del micrófono.
 */
@Composable
fun SeccionLaboratorio(a: Ajustes, alCambiarSimulacion: (Boolean, String?) -> Unit) {
    if (!BuildConfig.DEBUG) {
        EstadoVacio(icono = SeccionAjustes.LABORATORIO.icono, titulo = stringResource(SeccionAjustes.LABORATORIO.titulo), texto = stringResource(R.string.ajustes_seccion_vacia))
        return
    }
    val contexto = LocalContext.current
    val elegir = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            runCatching { contexto.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            alCambiarSimulacion(true, uri.toString())
        }
    }
    Column(Modifier.verticalScroll(rememberScrollState())) {
        ListItem(
            headlineContent = { Text(stringResource(R.string.lab_simular)) },
            supportingContent = {
                Text(a.simulacionUri?.let { it.toUri().lastPathSegment?.substringAfterLast('/') } ?: stringResource(R.string.lab_simular_sin_archivo))
            },
            trailingContent = { Switch(checked = a.simulacionActiva, onCheckedChange = null) },
            modifier = Modifier.toggleable(
                value = a.simulacionActiva,
                role = Role.Switch,
                onValueChange = { activa -> if (activa && a.simulacionUri == null) elegir.launch(arrayOf("audio/*")) else alCambiarSimulacion(activa, a.simulacionUri) },
            ),
        )
        FilledTonalButton(onClick = { elegir.launch(arrayOf("audio/*")) }, modifier = Modifier.padding(horizontal = 16.dp).heightIn(min = 48.dp)) {
            Text(stringResource(R.string.lab_simular_elegir))
        }
    }
}
