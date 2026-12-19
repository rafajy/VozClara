package com.vozclara.app.captura

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.FileOpen
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vozclara.app.Destino
import com.vozclara.app.R
import com.vozclara.app.captura.grabacion.AvisoGrabacion
import com.vozclara.app.captura.grabacion.EstadoGrabacion
import com.vozclara.app.captura.grabacion.FaseGrabacion
import com.vozclara.app.captura.grabacion.GrabacionGuardada
import com.vozclara.app.captura.importacion.EstadoImportacion
import com.vozclara.app.comun.Formato
import com.vozclara.app.comun.ModoUso
import com.vozclara.app.comun.alMenos
import com.vozclara.app.comun.ui.LocalAvisos
import com.vozclara.app.motores.audio.Recorte

/** Grabar e importar (docs/01_ESPECIFICACION.md §3). */
@Composable
fun PantallaCaptura(alIrA: (Destino) -> Unit, vm: CapturaViewModel = hiltViewModel()) {
    val estado by vm.estado.collectAsStateWithLifecycle()
    val guardada by vm.guardada.collectAsStateWithLifecycle()
    val aviso by vm.aviso.collectAsStateWithLifecycle()
    val importacion by vm.importacion.collectAsStateWithLifecycle()
    val modo by vm.modo.collectAsStateWithLifecycle()
    val ajustes by vm.ajustes.collectAsStateWithLifecycle()
    val simulacion by vm.simulacion.collectAsStateWithLifecycle()
    val eleccionVivo by vm.eleccionVivo.collectAsStateWithLifecycle()
    val modelosVivo by vm.modelosInstalados.collectAsStateWithLifecycle()
    val grabarAlAbrir by vm.grabarAlAbrir.collectAsStateWithLifecycle()
    val contexto = LocalContext.current
    val recursos = LocalResources.current
    val avisos = LocalAvisos.current
    val sinPermiso = stringResource(R.string.grabar_sin_permiso)

    val permisos = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        if (r[Manifest.permission.RECORD_AUDIO] == true) vm.empezar() else avisos.mostrar(sinPermiso)
    }
    val empezar = {
        val necesarios = buildList {
            add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
        }.filter { ContextCompat.checkSelfPermission(contexto, it) != PackageManager.PERMISSION_GRANTED }
        if (necesarios.isEmpty()) vm.empezar() else permisos.launch(necesarios.toTypedArray())
    }
    LaunchedEffect(grabarAlAbrir) {
        if (grabarAlAbrir) { vm.grabarAlAbrirHecho(); if (estado.fase == FaseGrabacion.INACTIVA) empezar() }
    }
    val textoAviso = aviso?.let { stringResource(it.texto()) }
    LaunchedEffect(aviso) { if (textoAviso != null) { avisos.mostrar(textoAviso); vm.avisoMostrado() } }

    var pidiendoNota by remember { mutableStateOf(false) }

    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        TarjetaGrabadora(
            estado = estado,
            simulacion = simulacion,
            alGrabarParar = { if (estado.fase == FaseGrabacion.INACTIVA) empezar() else vm.parar() },
            alPausar = { if (estado.fase == FaseGrabacion.PAUSADA) vm.reanudar() else vm.pausar() },
            alMarcar = { if (modo == ModoUso.AVANZADO) pidiendoNota = true else vm.marcar() },
        )
        estado.vivo?.let { TextoEnVivo(it) }
        OpcionesVivo(
            modo = modo,
            a = ajustes,
            eleccion = eleccionVivo,
            etiqueta = eleccionVivo?.let { vm.etiquetaVivo(it) }.orEmpty(),
            proveedores = vm.proveedoresVivo,
            modelos = modelosVivo,
            habilitadas = estado.fase == FaseGrabacion.INACTIVA,
            alCambiar = vm::cambiarGrabacion,
        )
        OpcionesGrabacion(
            modo = modo,
            ajustes = ajustes,
            habilitadas = estado.fase == FaseGrabacion.INACTIVA,
            alCambiar = vm::cambiarGrabacion,
        )
        TarjetaImportar(modo = modo, estado = importacion, alImportar = vm::importar, alVisto = vm::resultadoImportacionVisto)
    }

    if (pidiendoNota) {
        DialogoNota(alCancelar = { pidiendoNota = false }, alAceptar = { vm.marcar(it); pidiendoNota = false })
    }
    val falloFlujo by vm.avisoFlujo.collectAsStateWithLifecycle()
    LaunchedEffect(falloFlujo) {
        if (falloFlujo) { avisos.mostrar(recursos.getString(R.string.hacerlo_todo_error)); vm.avisoFlujo.value = false }
    }
    guardada?.let { g ->
        DialogoGuardada(
            g = g,
            alCerrar = { vm.cerrarGuardada(g.audioId, it) },
            alReproducir = { vm.reproducirGuardada(g.audioId, it) },
            alAccion = { nombre, destino ->
                if (destino != null) { vm.cerrarGuardada(g.audioId, nombre); alIrA(destino) }
                else {
                    vm.hacerloTodoGuardada(g.audioId, nombre)
                    avisos.mostrar(recursos.getString(R.string.inicio_hacerlo_todo_en_marcha).format(nombre.trim().ifEmpty { g.nombre }))
                }
            },
        )
    }
}

private fun AvisoGrabacion.texto(): Int = when (this) {
    AvisoGrabacion.MICRO_NO_DISPONIBLE -> R.string.aviso_micro_no_disponible
    AvisoGrabacion.MICRO_INTERRUMPIDO -> R.string.aviso_micro_interrumpido
    AvisoGrabacion.FORMATO_NO_COMPATIBLE -> R.string.aviso_formato_no_compatible
    AvisoGrabacion.SIN_MICRO_EXTERNO -> R.string.aviso_sin_micro_externo
    AvisoGrabacion.PARADA_POR_SILENCIO -> R.string.aviso_parada_silencio
    AvisoGrabacion.FIN_SIMULACION -> R.string.aviso_fin_simulacion
    AvisoGrabacion.ERROR_GUARDAR -> R.string.aviso_error_guardar
    AvisoGrabacion.DEMASIADO_CORTA -> R.string.aviso_demasiado_corta
}

@Composable
private fun TarjetaGrabadora(
    estado: EstadoGrabacion,
    simulacion: Boolean,
    alGrabarParar: () -> Unit,
    alPausar: () -> Unit,
    alMarcar: () -> Unit,
) {
    val activa = estado.fase == FaseGrabacion.GRABANDO || estado.fase == FaseGrabacion.PAUSADA
    // Corrección 10: más compacta (cronómetro, onda y botones más bajos) para dejar sitio al texto en vivo.
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            val etiqueta = stringResource(
                when (estado.fase) {
                    FaseGrabacion.INACTIVA -> R.string.grabar_listo
                    FaseGrabacion.GRABANDO -> R.string.notif_grabando
                    FaseGrabacion.PAUSADA -> R.string.notif_en_pausa
                    FaseGrabacion.GUARDANDO -> R.string.grabar_guardando
                },
            )
            Text(
                if (simulacion) stringResource(R.string.grabar_estado_simulacion, etiqueta) else etiqueta,
                style = MaterialTheme.typography.titleMedium,
                color = if (estado.fase == FaseGrabacion.GRABANDO) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
            Text(
                Formato.cronometro(estado.transcurridoMs),
                style = MaterialTheme.typography.displaySmall,
                modifier = Modifier.semantics { contentDescription = Formato.duracion(estado.transcurridoMs) },
            )
            Spacer(Modifier.height(4.dp))
            OndaEnVivo(estado.historial, Modifier.fillMaxWidth().height(56.dp))
            Spacer(Modifier.height(4.dp))
            MedidorNivel(estado.nivelDb, activa)
            AnimatedVisibility(estado.saturado) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp).semantics { liveRegion = LiveRegionMode.Assertive }) {
                    Icon(Icons.Rounded.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.grabar_saturacion), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                FilledTonalIconButton(onClick = alMarcar, enabled = activa, modifier = Modifier.size(56.dp)) {
                    Icon(Icons.Rounded.Bookmark, contentDescription = stringResource(R.string.accion_marcar))
                }
                FilledIconButton(
                    onClick = alGrabarParar,
                    enabled = estado.fase != FaseGrabacion.GUARDANDO,
                    modifier = Modifier.size(72.dp),
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = if (activa) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                        contentColor = if (activa) MaterialTheme.colorScheme.onError else MaterialTheme.colorScheme.onPrimary,
                    ),
                ) {
                    Icon(
                        if (activa) Icons.Rounded.Stop else Icons.Rounded.Mic,
                        contentDescription = stringResource(if (activa) R.string.cd_parar_grabacion else R.string.cd_empezar_grabacion),
                        modifier = Modifier.size(36.dp),
                    )
                }
                FilledTonalIconButton(onClick = alPausar, enabled = activa, modifier = Modifier.size(56.dp)) {
                    val pausada = estado.fase == FaseGrabacion.PAUSADA
                    Icon(
                        if (pausada) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                        contentDescription = stringResource(if (pausada) R.string.accion_reanudar else R.string.accion_pausar),
                    )
                }
            }
            if (estado.marcadores > 0) {
                Spacer(Modifier.height(8.dp))
                Text(
                    pluralStringResource(R.plurals.grabar_marcadores, estado.marcadores, estado.marcadores),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** Forma de onda en vivo: barras de los picos recientes, desplazándose hacia la izquierda. */
@Composable
private fun OndaEnVivo(historial: List<Float>, modifier: Modifier) {
    val color = MaterialTheme.colorScheme.primary
    val base = MaterialTheme.colorScheme.outlineVariant
    val descripcion = stringResource(R.string.cd_onda_en_vivo)
    Canvas(modifier.semantics { contentDescription = descripcion }) {
        val puntos = com.vozclara.app.captura.grabacion.ControlGrabacion.PUNTOS_HISTORIAL
        val paso = size.width / puntos
        val ancho = (paso * 0.6f).coerceAtLeast(1f)
        val centro = size.height / 2
        drawLine(base, Offset(0f, centro), Offset(size.width, centro), strokeWidth = 1f)
        val desde = puntos - historial.size
        historial.forEachIndexed { i, v ->
            val alto = (v.coerceIn(0f, 1f) * size.height).coerceAtLeast(2f)
            drawRoundRect(
                color = color,
                topLeft = Offset((desde + i) * paso, centro - alto / 2),
                size = Size(ancho, alto),
                cornerRadius = CornerRadius(ancho / 2, ancho / 2),
            )
        }
    }
}

/** Medidor de nivel (−60…0 dBFS): verde, ámbar desde −12 dB y rojo desde −3 dB. */
@Composable
private fun MedidorNivel(nivelDb: Float, activo: Boolean) {
    val fraccion = if (activo) ((nivelDb + 60f) / 60f).coerceIn(0f, 1f) else 0f
    val color = when {
        nivelDb > -3f -> MaterialTheme.colorScheme.error
        nivelDb > -12f -> MaterialTheme.colorScheme.tertiary
        else -> MaterialTheme.colorScheme.primary
    }
    val texto = if (activo) stringResource(R.string.grabar_nivel, nivelDb.toInt().toString()) else stringResource(R.string.grabar_nivel_reposo)
    Column(Modifier.fillMaxWidth()) {
        LinearProgressIndicator(
            progress = { fraccion },
            modifier = Modifier.fillMaxWidth().height(10.dp).semantics { contentDescription = texto },
            color = color,
            drawStopIndicator = {},
        )
        Text(texto, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun TarjetaImportar(
    modo: ModoUso,
    estado: EstadoImportacion,
    alImportar: (List<android.net.Uri>, Recorte?) -> Unit,
    alVisto: () -> Unit,
) {
    var recortar by rememberSaveable { mutableStateOf(false) }
    var inicio by rememberSaveable { mutableStateOf("") }
    var fin by rememberSaveable { mutableStateOf("") }
    val selector = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        val r = if (recortar && modo.alMenos(ModoUso.MEDIO)) Recorte(segundosAMs(inicio), segundosAMs(fin)) else null
        alImportar(uris, r)
    }
    Card {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Text(stringResource(R.string.importar_titulo), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            Text(stringResource(R.string.importar_desc), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(12.dp))
            Button(
                onClick = { selector.launch(arrayOf("audio/*", "video/*", "application/ogg")) },
                enabled = !estado.activa,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Icon(Icons.Rounded.FileOpen, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.importar_elegir))
            }
            if (modo.alMenos(ModoUso.MEDIO)) {
                FilaInterruptor(stringResource(R.string.importar_recortar), recortar) { recortar = it }
                if (recortar) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        OutlinedTextField(
                            inicio, { inicio = it.filter { c -> c.isDigit() || c == ',' || c == '.' } },
                            label = { Text(stringResource(R.string.importar_quitar_inicio)) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            singleLine = true, modifier = Modifier.weight(1f),
                        )
                        OutlinedTextField(
                            fin, { fin = it.filter { c -> c.isDigit() || c == ',' || c == '.' } },
                            label = { Text(stringResource(R.string.importar_quitar_final)) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            singleLine = true, modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
            if (estado.activa) {
                Spacer(Modifier.height(12.dp))
                LinearProgressIndicator(progress = { estado.hechos.toFloat() / estado.total.coerceAtLeast(1) }, modifier = Modifier.fillMaxWidth())
                Text(
                    stringResource(R.string.importar_progreso, estado.hechos + 1, estado.total, estado.actual),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            } else if (estado.terminada) {
                Spacer(Modifier.height(12.dp))
                Column(Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
                    if (estado.importados > 0) {
                        Text(pluralStringResource(R.plurals.importar_hechos, estado.importados, estado.importados), style = MaterialTheme.typography.bodyMedium)
                    }
                    estado.errores.forEach { nombre ->
                        Text(stringResource(R.string.importar_error, nombre), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                    }
                }
                TextButton(onClick = alVisto, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.accion_entendido)) }
            }
        }
    }
}

private fun segundosAMs(texto: String): Long = ((texto.replace(',', '.').toDoubleOrNull() ?: 0.0) * 1000).toLong().coerceAtLeast(0)

@Composable
fun FilaInterruptor(texto: String, valor: Boolean, habilitada: Boolean = true, alCambiar: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .semantics(mergeDescendants = true) { toggleableState = ToggleableState(valor) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(texto, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Switch(checked = valor, onCheckedChange = alCambiar, enabled = habilitada)
    }
}

@Composable
private fun DialogoNota(alCancelar: () -> Unit, alAceptar: (String) -> Unit) {
    var nota by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = alCancelar,
        title = { Text(stringResource(R.string.marcador_titulo)) },
        text = { OutlinedTextField(nota, { nota = it }, label = { Text(stringResource(R.string.marcador_nota)) }, singleLine = true) },
        confirmButton = { TextButton(onClick = { alAceptar(nota.trim()) }) { Text(stringResource(R.string.accion_marcar)) } },
        dismissButton = { TextButton(onClick = alCancelar) { Text(stringResource(R.string.accion_cancelar)) } },
    )
}

/** Al parar: propone el nombre y ofrece Reproducir, Tratar, Transcribir y Hacerlo todo. */
@Composable
private fun DialogoGuardada(
    g: GrabacionGuardada,
    alCerrar: (String) -> Unit,
    alReproducir: (String) -> Unit,
    alAccion: (String, Destino?) -> Unit,
) {
    var nombre by rememberSaveable(g.audioId) { mutableStateOf(g.nombre) }
    AlertDialog(
        onDismissRequest = { alCerrar(nombre) },
        title = { Text(stringResource(R.string.guardada_titulo)) },
        text = {
            Column {
                OutlinedTextField(nombre, { nombre = it }, label = { Text(stringResource(R.string.guardada_nombre)) }, singleLine = true)
                Spacer(Modifier.height(12.dp))
                Text(stringResource(R.string.guardada_acciones), style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AssistChip(onClick = { alReproducir(nombre) }, label = { Text(stringResource(R.string.accion_reproducir)) })
                    AssistChip(onClick = { alAccion(nombre, Destino.TRATAR) }, label = { Text(stringResource(R.string.destino_tratar)) })
                    AssistChip(onClick = { alAccion(nombre, Destino.TRANSCRIBIR) }, label = { Text(stringResource(R.string.destino_transcribir)) })
                    AssistChip(onClick = { alAccion(nombre, null) }, label = { Text(stringResource(R.string.inicio_hacerlo_todo)) })
                }
            }
        },
        confirmButton = { TextButton(onClick = { alCerrar(nombre) }) { Text(stringResource(R.string.accion_guardar)) } },
    )
}
