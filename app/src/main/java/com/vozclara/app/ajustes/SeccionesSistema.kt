package com.vozclara.app.ajustes

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Help
import androidx.compose.material.icons.rounded.School
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vozclara.app.R
import com.vozclara.app.comun.Bloqueo
import com.vozclara.app.comun.Formato
import com.vozclara.app.comun.ui.LocalAvisos
import com.vozclara.app.datos.ajustes.Ajustes
import com.vozclara.app.datos.ajustes.AjustesPrivacidad
import com.vozclara.app.datos.ajustes.FrecuenciaCopia
import com.vozclara.app.datos.copia.CopiaSeguridad
import com.vozclara.app.datos.copia.CopiaWorker
import com.vozclara.app.datos.copia.ErrorCopia
import com.vozclara.app.datos.copia.Manifiesto

// ── Privacidad y bloqueo ──

@Composable
internal fun SeccionPrivacidad(a: Ajustes, vm: SistemaViewModel = hiltViewModel()) {
    val p = a.privacidad
    val contexto = LocalContext.current
    val avisos = LocalAvisos.current
    val actividad = androidx.activity.compose.LocalActivity.current
    val disponible = remember { Bloqueo.disponible(contexto) }
    var confirmar by remember { mutableStateOf<Int?>(null) }
    Column(Modifier.verticalScroll(rememberScrollState())) {
        Cabecera(stringResource(R.string.priv_bloqueo))
        FilaInterruptor(
            stringResource(R.string.priv_bloqueo_activar),
            stringResource(if (disponible) R.string.priv_bloqueo_desc else R.string.priv_bloqueo_sin_pin),
            p.bloqueo && disponible, habilitado = disponible,
        ) { v ->
            if (!v) vm.cambiarPrivacidad { it.copy(bloqueo = false) }
            // Para activarlo hay que demostrar que se puede desbloquear (evita quedarse fuera).
            else actividad?.let { act -> Bloqueo.pedir(act, { vm.cambiarPrivacidad { it.copy(bloqueo = true) } }) { m -> m?.let { avisos.mostrar(it) } } }
        }
        if (p.bloqueo && disponible) {
            Text(stringResource(R.string.priv_bloqueo_tras), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 16.dp))
            GrupoRadio(
                AjustesPrivacidad.MINUTOS.map { m -> m to if (m == 0) stringResource(R.string.priv_bloqueo_inmediato) else pluralStringResource(R.plurals.minutos_n, m, m) },
                p.minutosBloqueo,
            ) { m -> vm.cambiarPrivacidad { it.copy(minutosBloqueo = m) } }
        }
        // En el PC no hay «Recientes» ni bloqueo de capturas por ventana.
        if (!com.vozclara.app.comun.Plataforma.PC) FilaInterruptor(stringResource(R.string.priv_ocultar), stringResource(R.string.priv_ocultar_desc), p.ocultarContenido) { v ->
            vm.cambiarPrivacidad { it.copy(ocultarContenido = v) }
        }
        Cabecera(stringResource(R.string.priv_nube))
        FilaInterruptor(stringResource(R.string.nube_modo_local), stringResource(R.string.nube_modo_local_desc), a.nube.soloLocal) { vm.cambiarSoloLocal(it) }
        FilaInterruptor(stringResource(R.string.priv_avisar_nube), stringResource(R.string.priv_avisar_nube_desc), p.avisarNube) { v ->
            vm.cambiarPrivacidad { it.copy(avisarNube = v) }
        }
        Cabecera(stringResource(R.string.priv_borrar))
        FilaAccion(stringResource(R.string.priv_borrar_claves), stringResource(R.string.priv_borrar_claves_desc), Icons.Rounded.Key, peligro = true) {
            confirmar = R.string.priv_borrar_claves
        }
        FilaAccion(stringResource(R.string.priv_borrar_todo), stringResource(R.string.priv_borrar_todo_desc), Icons.Rounded.DeleteForever, peligro = true) {
            confirmar = R.string.priv_borrar_todo
        }
    }
    confirmar?.let { que ->
        val todo = que == R.string.priv_borrar_todo
        val hecho = stringResource(R.string.priv_claves_borradas)
        AlertDialog(
            onDismissRequest = { confirmar = null },
            title = { Text(stringResource(if (todo) R.string.priv_borrar_todo_titulo else R.string.priv_borrar_claves_titulo)) },
            text = { Text(stringResource(if (todo) R.string.priv_borrar_todo_confirmar else R.string.priv_borrar_claves_confirmar)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmar = null
                    if (todo) vm.borrarTodo() else { vm.borrarClaves(); avisos.mostrar(hecho) }
                }) { Text(stringResource(R.string.borrar), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmar = null }) { Text(stringResource(R.string.cancelar)) } },
        )
    }
}

// ── Almacenamiento y copia de seguridad ──

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SeccionAlmacenamiento(a: Ajustes, alPapelera: () -> Unit, vm: SistemaViewModel = hiltViewModel()) {
    val contexto = LocalContext.current
    val avisos = LocalAvisos.current
    val uso by vm.uso.collectAsStateWithLifecycle()
    val trabajo by vm.trabajoCopia.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { vm.refrescarUso() }
    LaunchedEffect(trabajo == null) { if (trabajo == null) vm.refrescarUso() }
    var incluirModelos by remember { mutableStateOf(false) }
    var importando by remember { mutableStateOf<Pair<Uri, Manifiesto>?>(null) }
    val textoLiberado = stringResource(R.string.alm_liberado)
    val errorNoEs = stringResource(R.string.copia_error_no_es)
    val errorVersion = stringResource(R.string.copia_error_version)
    val exportarLanzador = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        // Permiso persistente: si Android reinicia el trabajo tras cerrar la app, aún puede escribir en el archivo.
        uri?.let { vm.retenerPermiso(it, escribir = true); vm.exportar(it, incluirModelos) }
    }
    val importarLanzador = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { u ->
            vm.retenerPermiso(u, escribir = false)
            vm.leerCopia(u) { r ->
                r.onSuccess { importando = u to it }
                    .onFailure { e -> avisos.mostrar(if ((e as? ErrorCopia)?.motivo == ErrorCopia.Motivo.VERSION_NUEVA) errorVersion else errorNoEs) }
            }
        }
    }
    val carpetaLanzador = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri -> uri?.let(vm::elegirCarpeta) }

    Column(Modifier.verticalScroll(rememberScrollState())) {
        Cabecera(stringResource(R.string.alm_uso))
        val u = uso
        if (u == null) LinearProgressIndicator(Modifier.fillMaxWidth().padding(16.dp))
        else {
            FilaDato(stringResource(R.string.alm_originales), Formato.tamano(contexto, u.originales))
            FilaDato(stringResource(R.string.alm_tratados), Formato.tamano(contexto, u.tratados))
            FilaDato(stringResource(R.string.alm_modelos), Formato.tamano(contexto, u.modelos))
            FilaDato(stringResource(R.string.alm_caches), Formato.tamano(contexto, u.caches))
            FilaDato(stringResource(R.string.alm_exportaciones), Formato.tamano(contexto, u.exportaciones))
            FilaDato(stringResource(R.string.alm_total), Formato.tamano(contexto, u.total))
            FilaDato(stringResource(R.string.alm_libre), Formato.tamano(contexto, u.libre))
        }
        Cabecera(stringResource(R.string.alm_liberar))
        FilaAccion(stringResource(R.string.alm_limpiar_caches), stringResource(R.string.alm_limpiar_caches_desc), Icons.Rounded.CleaningServices) {
            vm.limpiarCaches { b -> avisos.mostrar(textoLiberado.format(Formato.tamano(contexto, b))) }
        }
        FilaAccion(stringResource(R.string.alm_tratados_sin_uso), stringResource(R.string.alm_tratados_sin_uso_desc), Icons.Rounded.Delete) {
            vm.borrarTratadosSinUso { b -> avisos.mostrar(textoLiberado.format(Formato.tamano(contexto, b))) }
        }
        FilaAccion(stringResource(R.string.alm_papelera), stringResource(R.string.alm_papelera_desc), Icons.Rounded.Delete, alTocar = alPapelera)

        Cabecera(stringResource(R.string.copia_titulo))
        Text(
            stringResource(R.string.copia_desc), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        trabajo?.let { t ->
            val p = t.progress.getFloat(CopiaWorker.CLAVE_PROGRESO, -1f)
            Text(stringResource(R.string.copia_en_curso), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = 16.dp, top = 8.dp))
            if (p >= 0f) LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth().padding(16.dp))
            else LinearProgressIndicator(Modifier.fillMaxWidth().padding(16.dp))
        }
        FilaInterruptor(stringResource(R.string.copia_incluir_modelos), stringResource(R.string.copia_incluir_modelos_desc), incluirModelos) { incluirModelos = it }
        FilaAccion(stringResource(R.string.copia_exportar), stringResource(R.string.copia_exportar_desc), Icons.Rounded.FileUpload) {
            if (trabajo == null) exportarLanzador.launch(CopiaSeguridad.nombreArchivo(System.currentTimeMillis()))
        }
        FilaAccion(stringResource(R.string.copia_importar), stringResource(R.string.copia_importar_desc), Icons.Rounded.FileDownload) {
            if (trabajo == null) importarLanzador.launch(arrayOf("application/zip", "application/octet-stream", "application/x-zip-compressed"))
        }

        Cabecera(stringResource(R.string.copia_auto))
        val c = a.copia
        GrupoRadio(
            listOf(
                FrecuenciaCopia.NUNCA to stringResource(R.string.copia_nunca),
                FrecuenciaCopia.DIARIA to stringResource(R.string.copia_diaria),
                FrecuenciaCopia.SEMANAL to stringResource(R.string.copia_semanal),
            ),
            c.frecuencia,
        ) { f ->
            vm.cambiarCopia { it.copy(frecuencia = f) }
            if (f != FrecuenciaCopia.NUNCA && c.carpeta == null) carpetaLanzador.launch(null)
        }
        if (c.frecuencia != FrecuenciaCopia.NUNCA) {
            FilaAccion(
                stringResource(R.string.copia_carpeta),
                c.carpeta?.let { Uri.parse(it).lastPathSegment?.substringAfterLast(':') ?: it } ?: stringResource(R.string.copia_carpeta_falta),
                Icons.Rounded.Folder,
            ) { carpetaLanzador.launch(null) }
            Text(stringResource(R.string.copia_conservar), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 16.dp))
            FlowRow(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(1, 3, 5, 10).forEach { n ->
                    FilterChip(selected = c.conservar == n, onClick = { vm.cambiarCopia { it.copy(conservar = n) } }, label = { Text(n.toString()) })
                }
            }
            FilaInterruptor(stringResource(R.string.copia_incluir_modelos), null, c.incluirModelos) { v -> vm.cambiarCopia { it.copy(incluirModelos = v) } }
        }
        Text(
            when {
                c.ultimoError != null -> stringResource(R.string.copia_ultima_error, c.ultimoError)
                c.ultima > 0 -> stringResource(R.string.copia_ultima, Formato.fecha(c.ultima))
                else -> stringResource(R.string.copia_ultima_nunca)
            },
            style = MaterialTheme.typography.bodySmall,
            color = if (c.ultimoError != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
        )
    }

    importando?.let { (uri, m) ->
        AlertDialog(
            onDismissRequest = { importando = null },
            title = { Text(stringResource(R.string.copia_importar_titulo)) },
            text = {
                Text(
                    pluralStringResource(R.plurals.copia_importar_info, m.audios, Formato.fecha(m.creadaEn), m.audios) + "\n\n" +
                        stringResource(R.string.copia_importar_modo),
                )
            },
            confirmButton = {
                Column(horizontalAlignment = androidx.compose.ui.Alignment.End) {
                    TextButton(onClick = { importando = null; vm.importar(uri, reemplazar = false) }) { Text(stringResource(R.string.copia_fusionar)) }
                    TextButton(onClick = { importando = null; vm.importar(uri, reemplazar = true) }) {
                        Text(stringResource(R.string.copia_reemplazar), color = MaterialTheme.colorScheme.error)
                    }
                    TextButton(onClick = { importando = null }) { Text(stringResource(R.string.cancelar)) }
                }
            },
        )
    }
}

// ── Diagnóstico y recursos ──

@Composable
internal fun SeccionDiagnostico(alModelosVoz: () -> Unit, vm: SistemaViewModel = hiltViewModel()) {
    val contexto = LocalContext.current
    val avisos = LocalAvisos.current
    val micro by vm.micro.collectAsStateWithLifecycle()
    val probando by vm.probandoMicro.collectAsStateWithLifecycle()
    var dialogo by remember { mutableStateOf<Int?>(null) }
    var tutorialDesdeGuia by remember { mutableStateOf(false) }
    val sinPermiso = stringResource(R.string.diag_micro_permiso)
    val vacio = stringResource(R.string.diag_registro_vacio)
    Column(Modifier.verticalScroll(rememberScrollState())) {
        Cabecera(stringResource(R.string.diag_dispositivo))
        remember { vm.infoDispositivo() }.forEach { (e, v) -> FilaDato(stringResource(e), v) }
        Cabecera(stringResource(R.string.diag_modelos))
        remember { vm.estadoModelos() }.forEach { (e, v) -> FilaDato(stringResource(e), v) }
        Cabecera(stringResource(R.string.diag_pruebas))
        FilaAccion(
            stringResource(if (probando) R.string.diag_micro_probando else R.string.diag_micro),
            micro?.let { stringResource(R.string.diag_micro_resultado, Formato.decimal(it.picoDb.toDouble(), 0), Formato.decimal(it.mediaDb.toDouble(), 0), stringResource(veredicto(it.picoDb))) }
                ?: stringResource(R.string.diag_micro_desc),
            Icons.Rounded.Mic,
        ) { if (!vm.probarMicro()) avisos.mostrar(sinPermiso) }
        FilaAccion(stringResource(R.string.diag_conexion), stringResource(R.string.diag_conexion_desc), Icons.Rounded.NetworkCheck, alTocar = alModelosVoz)
        Cabecera(stringResource(R.string.diag_registro))
        FilaAccion(stringResource(R.string.diag_registro_ver), null, Icons.Rounded.Description) { dialogo = R.string.diag_registro_ver }
        FilaAccion(stringResource(R.string.diag_registro_exportar), stringResource(R.string.diag_registro_exportar_desc), Icons.Rounded.Share) {
            val uri = vm.uriRegistro()
            if (uri == null) avisos.mostrar(vacio)
            else contexto.startActivity(
                Intent.createChooser(
                    Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
                    null,
                ),
            )
        }
        FilaAccion(stringResource(R.string.diag_registro_borrar), null, Icons.Rounded.Delete) { vm.borrarRegistro(); avisos.mostrar(vacio) }
        Cabecera(stringResource(R.string.diag_recursos))
        FilaAccion(stringResource(R.string.tutorial), stringResource(R.string.tutorial_desc), Icons.Rounded.School) { dialogo = R.string.tutorial }
        FilaAccion(stringResource(R.string.diag_guia), stringResource(R.string.diag_guia_desc), Icons.Rounded.Help) { dialogo = R.string.diag_guia }
        FilaAccion(stringResource(R.string.diag_acerca), stringResource(R.string.diag_acerca_desc), Icons.Rounded.Info) { dialogo = R.string.diag_acerca }
    }
    when (dialogo) {
        // Visto desde aquí, Inicio deja de ofrecerlo; si se abrió desde la guía, se vuelve a ella.
        R.string.tutorial -> com.vozclara.app.comun.ui.DialogoTutorial {
            vm.marcarTutorialVisto(); dialogo = if (tutorialDesdeGuia) R.string.diag_guia else null; tutorialDesdeGuia = false
        }
        R.string.diag_guia -> com.vozclara.app.comun.ui.DialogoGuia(
            alCerrar = { dialogo = null }, alVerTutorial = { tutorialDesdeGuia = true; dialogo = R.string.tutorial },
        )
    }
    dialogo?.takeIf { it != R.string.tutorial && it != R.string.diag_guia }?.let { d ->
        val texto = when (d) {
            R.string.diag_registro_ver -> vm.leerRegistro().ifBlank { vacio }
            else -> stringResource(R.string.diag_acerca_texto, com.vozclara.app.BuildConfig.VERSION_NAME)
        }
        AlertDialog(
            onDismissRequest = { dialogo = null },
            title = { Text(stringResource(d)) },
            text = {
                SelectionContainer(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                    Text(texto, style = if (d == R.string.diag_registro_ver) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium)
                }
            },
            confirmButton = { TextButton(onClick = { dialogo = null }) { Text(stringResource(R.string.cerrar)) } },
        )
    }
}

private fun veredicto(picoDb: Float): Int = when {
    picoDb <= -90f -> R.string.diag_micro_mudo
    picoDb < -40f -> R.string.diag_micro_bajo
    picoDb > -1f -> R.string.diag_micro_satura
    else -> R.string.diag_micro_bien
}

// ── Rendimiento de voz ──

@Composable
internal fun SeccionRendimientoVoz(a: Ajustes, vm: SistemaViewModel = hiltViewModel()) {
    val estado by vm.estadoPrueba.collectAsStateWithLifecycle()
    val avisos = LocalAvisos.current
    val predeterminadoOk = stringResource(R.string.rendvoz_predeterminado_ok)
    Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        Text(
            stringResource(R.string.rendvoz_desc), style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(16.dp),
        )
        when (val e = estado) {
            is EstadoPrueba.Midiendo -> Column(Modifier.padding(horizontal = 16.dp)) {
                Text(e.modelo?.let { stringResource(R.string.rendvoz_midiendo, it) } ?: stringResource(R.string.rendvoz_preparando))
                LinearProgressIndicator(progress = { e.fraccion }, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp))
                OutlinedButton(onClick = vm::cancelarPrueba, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.cancelar)) }
            }
            else -> {
                if (e is EstadoPrueba.SinAudio) Text(
                    stringResource(R.string.rendvoz_sin_audio), color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
                FilledTonalButton(onClick = vm::medir, modifier = Modifier.padding(horizontal = 16.dp).heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.rendvoz_medir))
                }
            }
        }
        val mediciones = a.mediciones
        val rec = vm.recomendado(mediciones)
        if (rec != null) {
            Card(Modifier.fillMaxWidth().padding(16.dp)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.rendvoz_recomendado, rec.nombre), style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(R.string.rendvoz_recomendado_desc), style = MaterialTheme.typography.bodySmall)
                    if (a.transcripcion.modelo != rec.id) {
                        FilledTonalButton(onClick = { vm.usarComoPredeterminado(rec); avisos.mostrar(predeterminadoOk) }, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text(stringResource(R.string.rendvoz_usar))
                        }
                    }
                }
            }
        }
        if (mediciones.isNotEmpty()) {
            Cabecera(stringResource(R.string.rendvoz_historial))
            mediciones.forEach { m ->
                val nombre = vm.catalogoVoz.firstOrNull { it.id == m.modelo }?.nombre ?: m.modelo
                FilaDato(
                    nombre,
                    if (m.real) stringResource(
                        R.string.rendvoz_fila_real, Formato.duracion(m.audioS * 1000L), Formato.decimal(m.velocidad.toDouble(), 1),
                        (m.pantallaApagada * 100).toInt(), Formato.fecha(m.instante),
                    )
                    else stringResource(R.string.rendvoz_fila, Formato.decimal(m.velocidad.toDouble(), 1), m.hilos, Formato.fecha(m.instante)),
                )
            }
            TextButton(onClick = vm::borrarMediciones, modifier = Modifier.padding(horizontal = 8.dp)) { Text(stringResource(R.string.rendvoz_borrar)) }
        }
    }
}
