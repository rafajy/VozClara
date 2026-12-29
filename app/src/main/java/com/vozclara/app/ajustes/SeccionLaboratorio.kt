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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.ui.platform.LocalResources
import com.vozclara.app.comun.ui.LocalAvisos
import androidx.compose.material3.ListItem
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.vozclara.app.BuildConfig
import com.vozclara.app.R
import com.vozclara.app.datos.ajustes.Ajustes

/**
 * Laboratorio. En builds de depuración incluye «Simular grabación desde archivo» (CLAUDE.md §7):
 * la grabación toma el audio de un archivo a velocidad real en lugar del micrófono.
 */
@Composable
fun SeccionLaboratorio(
    a: Ajustes,
    alCambiarAislarVoz: (Boolean) -> Unit,
    alCambiarSimulacion: (Boolean, String?) -> Unit,
    alCrearDatosPrueba: (alTerminar: (Boolean) -> Unit) -> Unit,
    alQuitarSimulados: () -> Unit,
    alMedirVivo: (alTerminar: (String?) -> Unit) -> Unit = {},
) {
    val aislar: @Composable () -> Unit = {
        ListItem(
            headlineContent = { Text(stringResource(R.string.lab_aislar)) },
            supportingContent = { Text(stringResource(R.string.lab_aislar_desc)) },
            trailingContent = { Switch(checked = a.labAislarVoz, onCheckedChange = null) },
            modifier = Modifier.toggleable(value = a.labAislarVoz, role = Role.Switch, onValueChange = alCambiarAislarVoz),
        )
    }
    if (!BuildConfig.DEBUG) {
        Column(Modifier.verticalScroll(rememberScrollState())) { aislar() }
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
        aislar()
        HorizontalDivider()
        // En el PC el grabador no simula (se prueba con «Importar»).
        if (!com.vozclara.app.comun.Plataforma.PC) {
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
        HorizontalDivider(Modifier.padding(top = 16.dp))
        val avisos = LocalAvisos.current
        val recursos = LocalResources.current
        ListItem(
            headlineContent = { Text(stringResource(R.string.lab_datos_titulo)) },
            supportingContent = { Text(stringResource(R.string.lab_datos_desc)) },
        )
        FlowRow(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(onClick = {
                alCrearDatosPrueba { ok -> avisos.mostrar(recursos.getString(if (ok) R.string.lab_datos_creados else R.string.lab_datos_sin_audio)) }
            }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.lab_datos_crear)) }
            OutlinedButton(onClick = {
                alQuitarSimulados()
                avisos.mostrar(recursos.getString(R.string.lab_datos_quitados))
            }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.lab_datos_quitar)) }
        }
        HorizontalDivider(Modifier.padding(top = 16.dp))
        var midiendo by remember { mutableStateOf(false) }
        var informe by remember { mutableStateOf<String?>(null) }
        ListItem(
            headlineContent = { Text(stringResource(R.string.lab_medir_vivo)) },
            supportingContent = { Text(informe ?: stringResource(R.string.lab_medir_vivo_desc)) },
        )
        FilledTonalButton(
            onClick = {
                midiendo = true
                alMedirVivo { r -> midiendo = false; informe = r ?: recursos.getString(R.string.lab_medir_vivo_sin) }
            },
            enabled = !midiendo,
            modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp).heightIn(min = 48.dp),
        ) { Text(stringResource(if (midiendo) R.string.lab_medir_vivo_midiendo else R.string.lab_medir_vivo_boton)) }
    }
}
