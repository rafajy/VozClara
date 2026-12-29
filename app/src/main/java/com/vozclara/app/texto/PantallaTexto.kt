package com.vozclara.app.texto

import android.content.ClipData
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Article
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.QuestionAnswer
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vozclara.app.R
import com.vozclara.app.comun.Formato
import com.vozclara.app.comun.ModoUso
import com.vozclara.app.comun.ui.AccionVacio
import com.vozclara.app.comun.ui.EstadoVacio
import com.vozclara.app.comun.ui.LocalAvisos
import com.vozclara.app.comun.ui.PantallaSinAudioActivo
import com.vozclara.app.datos.bd.Hablante
import com.vozclara.app.datos.bd.Marcador
import com.vozclara.app.datos.bd.Segmento
import com.vozclara.app.datos.bd.Transcripcion
import com.vozclara.app.exportar.FormatoExport
import com.vozclara.app.exportar.OpcionesExport
import kotlinx.coroutines.launch

@Composable
fun PantallaTexto(alElegirAudio: () -> Unit, alGrabarImportar: () -> Unit, alTranscribir: () -> Unit = {}, alPreguntar: () -> Unit = {}, vm: TextoViewModel = hiltViewModel()) {
    PantallaSinAudioActivo(
        icono = Icons.AutoMirrored.Rounded.Article,
        texto = stringResource(R.string.vacio_texto),
        alElegirAudio = alElegirAudio,
        alGrabarImportar = alGrabarImportar,
    ) { _ -> ContenidoTexto(vm, alTranscribir, alPreguntar) }
}

/** Diálogo abierto en la pantalla Texto. */
private sealed interface Dialogo {
    data class EditarSegmento(val s: Segmento) : Dialogo
    data class MenuSegmento(val s: Segmento) : Dialogo
    data class ElegirHablante(val s: Segmento, val dividir: Boolean) : Dialogo
    data class EditarHablante(val h: Hablante) : Dialogo
    data class Nota(val tiempoMs: Long, val marcador: Marcador? = null) : Dialogo
    data object Marcadores : Dialogo
    data object Capitulos : Dialogo
    data object Versiones : Dialogo
    data object Estadisticas : Dialogo
    data object Exportar : Dialogo
}

@Composable
private fun ColumnScope.ContenidoTexto(vm: TextoViewModel, alTranscribir: () -> Unit, alPreguntar: () -> Unit) {
    val estado by vm.estado.collectAsStateWithLifecycle()
    val e = estado
    if (e == null) {
        EstadoVacio(
            icono = Icons.AutoMirrored.Rounded.Article,
            titulo = stringResource(R.string.texto_sin_transcripcion),
            texto = stringResource(R.string.texto_sin_transcripcion_desc),
            modifier = Modifier.weight(1f),
            acciones = listOf(AccionVacio(stringResource(R.string.accion_transcribir), alTranscribir)),
        )
        return
    }
    val modo by vm.modo.collectAsStateWithLifecycle()
    val medio = modo != ModoUso.SIMPLE
    val avanzado = modo == ModoUso.AVANZADO
    val contexto = LocalContext.current
    val portapapeles = LocalClipboard.current
    val alcance = rememberCoroutineScope()
    val avisos = LocalAvisos.current
    val recursos = LocalResources.current
    val doc = e.documento

    var verHablantes by rememberSaveable { mutableStateOf(true) }
    var verTiemposElegido by rememberSaveable { mutableStateOf(false) }
    var seguir by rememberSaveable { mutableStateOf(true) }
    var verConfianza by rememberSaveable { mutableStateOf(false) }
    var editandoElegido by rememberSaveable { mutableStateOf(false) }
    var buscando by rememberSaveable { mutableStateOf(false) }
    var consulta by rememberSaveable { mutableStateOf("") }
    var reemplazo by rememberSaveable { mutableStateOf("") }
    var mayusculas by rememberSaveable { mutableStateOf(false) }
    var coincidenciaActual by rememberSaveable { mutableIntStateOf(0) }
    var escala by rememberSaveable { mutableFloatStateOf(1f) }
    var lectura by rememberSaveable { mutableStateOf(false) }
    var dialogo by remember { mutableStateOf<Dialogo?>(null) }
    var menu by remember { mutableStateOf(false) }

    // En Simple no hay edición ni marcas de tiempo (lo elegido en Medio se recupera al volver).
    val editando = editandoElegido && medio
    val verTiempos = verTiemposElegido && medio
    val mensaje by vm.mensaje.collectAsStateWithLifecycle()
    mensaje?.let { m -> LaunchedEffect(m) { avisos.mostrar(m); vm.mensajeVisto() } }
    val (puedeDeshacer, puedeRehacer) = vm.deshacerRehacer.collectAsStateWithLifecycle().value
    val posicion by vm.posicion.collectAsStateWithLifecycle()
    val reproduciendo by vm.reproduciendo.collectAsStateWithLifecycle()
    val capitulos by vm.capitulos.collectAsStateWithLifecycle()

    val conHablantes = doc.conHablantes
    val mostrarTurnos = conHablantes && verHablantes
    val bloques = remember(doc, mostrarTurnos) { if (mostrarTurnos) Parrafos.turnos(doc.segmentos, doc.hablantes) else Parrafos.agrupar(doc.segmentos) }
    val coincidencias = remember(doc, consulta, mayusculas, buscando) { if (buscando && medio) Edicion.buscar(doc, consulta, mayusculas) else emptyList() }
    val actualBusqueda = coincidencias.getOrNull(coincidenciaActual.coerceIn(0, (coincidencias.size - 1).coerceAtLeast(0)))
    val segActual = remember(posicion, doc) { posicion?.let { p -> segmentoEn(doc.segmentos, p) } }
    val lista = rememberLazyListState()
    val cabecera = 1

    // Seguir la reproducción: si la frase actual sale de la vista, se desplaza hasta ella.
    val bloqueActual = segActual?.let { s -> bloques.indexOfFirst { b -> b.segmentos.any { it.id == s.id } } } ?: -1
    LaunchedEffect(bloqueActual, seguir, reproduciendo) {
        if (!seguir || !reproduciendo || bloqueActual < 0) return@LaunchedEffect
        val visibles = lista.layoutInfo.visibleItemsInfo.map { it.index }
        val i = bloqueActual + cabecera
        if (i !in visibles.dropLast(1)) lista.animateScrollToItem(i)
    }
    // Ir a la coincidencia actual de la búsqueda.
    LaunchedEffect(actualBusqueda) {
        val c = actualBusqueda ?: return@LaunchedEffect
        val i = bloques.indexOfFirst { b -> b.segmentos.any { it.id == c.segmentoId } }
        if (i >= 0) lista.animateScrollToItem(i + cabecera)
    }

    fun copiar(texto: String) = alcance.launch {
        portapapeles.setClipEntry(ClipEntry(ClipData.newPlainText(recursos.getString(R.string.app_name), texto)))
        avisos.mostrar(recursos.getString(R.string.texto_copiado))
    }

    fun compartirTexto() {
        val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, vm.textoPlano(mostrarTurnos))
        contexto.startActivity(Intent.createChooser(i, null))
    }

    // Guardar como (selector del sistema) con el tipo del formato elegido.
    // Se guarda como texto («PDF|1|0») para sobrevivir a que Android recree la pantalla con el selector abierto.
    var pendienteTexto by rememberSaveable { mutableStateOf<String?>(null) }
    fun pendiente(): Pair<FormatoExport, OpcionesExport>? = pendienteTexto?.split('|')?.takeIf { it.size == 3 }?.let { p ->
        runCatching { FormatoExport.valueOf(p[0]) }.getOrNull()?.let { it to OpcionesExport(conHablantes = p[1] == "1", conTiempos = p[2] == "1") }
    }
    val guardarComo = rememberLauncherForActivityResult(object : ActivityResultContracts.CreateDocument("*/*") {
        override fun createIntent(context: android.content.Context, input: String): Intent =
            super.createIntent(context, input).setType(pendiente()?.first?.mime ?: "*/*")
    }) { uri -> val p = pendiente(); if (uri != null && p != null) vm.exportarA(uri, p.first, p.second); pendienteTexto = null }

    fun compartirArchivo(f: FormatoExport, o: OpcionesExport) = alcance.launch {
        val archivo = vm.exportarACache(f, o) ?: return@launch
        val uri = FileProvider.getUriForFile(contexto, contexto.packageName + ".archivos", archivo)
        val i = Intent(Intent.ACTION_SEND).setType(f.mime).putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).apply { clipData = ClipData.newRawUri(archivo.name, uri) }
        runCatching { contexto.startActivity(Intent.createChooser(i, null)) }
            .onFailure { avisos.mostrar(recursos.getString(R.string.aviso_error_compartir_texto)) }
    }

    // ── Barra de herramientas ──
    // Teclado (PC): Ctrl+F buscar, Ctrl+Z / Ctrl+Y (o Ctrl+Mayús+Z) deshacer y rehacer, Ctrl+E exportar; Escape cierra
    // la búsqueda o el modo lectura.
    com.vozclara.app.comun.ui.Atajos.Registrar(androidx.compose.ui.input.key.Key.F, activo = medio && !lectura) { buscando = true }
    com.vozclara.app.comun.ui.Atajos.Registrar(androidx.compose.ui.input.key.Key.Z, activo = medio && puedeDeshacer) { vm.deshacer() }
    com.vozclara.app.comun.ui.Atajos.Registrar(androidx.compose.ui.input.key.Key.Y, activo = medio && puedeRehacer) { vm.rehacer() }
    com.vozclara.app.comun.ui.Atajos.Registrar(androidx.compose.ui.input.key.Key.Z, mayus = true, activo = medio && puedeRehacer) { vm.rehacer() }
    com.vozclara.app.comun.ui.Atajos.Registrar(androidx.compose.ui.input.key.Key.E, activo = medio) { dialogo = Dialogo.Exportar }
    androidx.activity.compose.BackHandler(enabled = buscando || lectura) { if (buscando) buscando = false else lectura = false }
    if (!lectura) {
        // Lo que no cabe se desplaza; hablantes y el menú ⋮ quedan siempre visibles a la derecha.
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                // Chat con el audio (E §9.1), en los tres modos.
                IconButton(onClick = alPreguntar) { Icon(Icons.Rounded.QuestionAnswer, stringResource(R.string.chat_preguntar)) }
                IconButton(onClick = { copiar(vm.textoPlano(mostrarTurnos)) }) { Icon(Icons.Rounded.ContentCopy, stringResource(R.string.copiar)) }
                IconButton(onClick = { compartirTexto() }) { Icon(Icons.Rounded.Share, stringResource(R.string.compartir)) }
                if (medio) {
                    IconButton(onClick = { dialogo = Dialogo.Exportar }) { Icon(Icons.Rounded.FileDownload, stringResource(R.string.exportar)) }
                    IconButton(onClick = { buscando = !buscando }) { Icon(Icons.Rounded.Search, stringResource(R.string.texto_buscar)) }
                    IconToggleButton(checked = editando, onCheckedChange = { editandoElegido = it }) {
                        Icon(Icons.Rounded.Edit, stringResource(R.string.texto_editar), tint = if (editando) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(onClick = vm::deshacer, enabled = puedeDeshacer) { Icon(Icons.AutoMirrored.Rounded.Undo, stringResource(R.string.deshacer)) }
                    IconButton(onClick = vm::rehacer, enabled = puedeRehacer) { Icon(Icons.AutoMirrored.Rounded.Redo, stringResource(R.string.rehacer)) }
                }
            }
            if (conHablantes) {
                IconToggleButton(checked = verHablantes, onCheckedChange = { verHablantes = it }) {
                    Icon(Icons.Rounded.Groups, stringResource(R.string.texto_ver_hablantes), tint = if (verHablantes) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, stringResource(R.string.mas_opciones)) }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    @Composable
                    fun casilla(texto: Int, valor: Boolean, cambiar: (Boolean) -> Unit) = DropdownMenuItem(
                        text = { Text(stringResource(texto)) }, onClick = { cambiar(!valor); menu = false },
                        trailingIcon = { Checkbox(checked = valor, onCheckedChange = null) },
                    )
                    @Composable
                    fun opcion(texto: Int, accion: () -> Unit) = DropdownMenuItem(text = { Text(stringResource(texto)) }, onClick = { menu = false; accion() })
                    if (medio) casilla(R.string.texto_tiempos_ver, verTiempos) { verTiemposElegido = it }
                    casilla(R.string.texto_seguir, seguir) { seguir = it }
                    if (avanzado) casilla(R.string.texto_confianza, verConfianza) { verConfianza = it }
                    if (capitulos.isNotEmpty()) opcion(R.string.texto_capitulos) { dialogo = Dialogo.Capitulos }
                    if (medio) opcion(R.string.texto_marcadores) { dialogo = Dialogo.Marcadores }
                    if (avanzado) opcion(R.string.texto_versiones) { dialogo = Dialogo.Versiones }
                    if (avanzado) opcion(R.string.texto_estadisticas) { dialogo = Dialogo.Estadisticas }
                    HorizontalDivider()
                    opcion(R.string.texto_letra_mayor) { escala = (escala + 0.15f).coerceAtMost(1.9f) }
                    opcion(R.string.texto_letra_menor) { escala = (escala - 0.15f).coerceAtLeast(0.7f) }
                    opcion(R.string.texto_modo_lectura) { lectura = true; buscando = false; editandoElegido = false }
                    if (com.vozclara.app.BuildConfig.DEBUG) opcion(R.string.lab_exportar_todos) { vm.exportarPrueba() }
                }
            }
        }
        if (buscando && medio) {
            BarraBusqueda(
                consulta = consulta, alCambiar = { consulta = it; coincidenciaActual = 0 },
                reemplazo = reemplazo, alCambiarReemplazo = { reemplazo = it },
                mayusculas = mayusculas, alCambiarMayusculas = { mayusculas = it; coincidenciaActual = 0 },
                total = coincidencias.size, actual = if (coincidencias.isEmpty()) 0 else coincidenciaActual.coerceIn(0, coincidencias.size - 1) + 1,
                alAnterior = { if (coincidencias.isNotEmpty()) coincidenciaActual = (coincidenciaActual - 1 + coincidencias.size) % coincidencias.size },
                alSiguiente = { if (coincidencias.isNotEmpty()) coincidenciaActual = (coincidenciaActual + 1) % coincidencias.size },
                alReemplazar = { actualBusqueda?.let { vm.reemplazar(consulta, reemplazo, mayusculas, it) } },
                alReemplazarTodas = { vm.reemplazar(consulta, reemplazo, mayusculas) },
                alCerrar = { buscando = false },
            )
        }
    } else {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.End) {
            OutlinedButton(onClick = { lectura = false }, modifier = Modifier.heightIn(min = 48.dp)) {
                Icon(Icons.Rounded.Close, contentDescription = null)
                Text(stringResource(R.string.texto_salir_lectura), Modifier.padding(start = 8.dp))
            }
        }
    }

    val porSegmento = remember(coincidencias) { coincidencias.groupBy { it.segmentoId } }
    val marcadoresPorBloque = remember(e.marcadores, bloques) { repartirMarcadores(e.marcadores, bloques) }
    val estilo = MaterialTheme.typography.bodyLarge.let { it.copy(fontSize = it.fontSize * escala, lineHeight = it.lineHeight * escala * if (lectura) 1.15f else 1f) }
    val colores = ColoresTexto(
        actual = MaterialTheme.colorScheme.primaryContainer, coincidencia = MaterialTheme.colorScheme.tertiaryContainer,
        coincidenciaActual = MaterialTheme.colorScheme.tertiary, sobreCoincidenciaActual = MaterialTheme.colorScheme.onTertiary,
        dudosa = MaterialTheme.colorScheme.error,
    )

    LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = lista, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            if (!lectura) {
                Text(
                    stringResource(R.string.texto_origen, vm.nombreModelo(e.transcripcion), Formato.fecha(e.transcripcion.creadaEn)).let { origen ->
                        if (e.transcripcion.tipo == Transcripcion.TIPO_VIVO) stringResource(R.string.texto_origen_con_tipo, origen, stringResource(R.string.transcripcion_tipo_vivo)) else origen
                    },
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (editando) Text(stringResource(R.string.texto_editando_ayuda), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            }
        }
        if (bloques.isEmpty()) item { Text(stringResource(R.string.texto_vacio_resultado), style = MaterialTheme.typography.bodyLarge) }
        itemsIndexed(bloques, key = { _, b -> b.segmentos.first().id }) { i, b ->
            val alTocar = { s: Segmento -> if (editando) dialogo = Dialogo.EditarSegmento(s) else vm.reproducirDesde(s.inicioMs) }
            val alMantener = { s: Segmento -> dialogo = Dialogo.MenuSegmento(s) }
            BloqueTexto(
                b = b, turno = mostrarTurnos, verTiempos = verTiempos, estilo = estilo, colores = colores,
                actualId = segActual?.id, coincidencias = porSegmento, coincidenciaActual = actualBusqueda,
                verConfianza = verConfianza && avanzado, marcadores = marcadoresPorBloque[i].orEmpty(),
                alTocar = alTocar, alMantener = alMantener,
                alTocarNombre = { b.hablante?.takeIf { h -> !h.varios }?.let { dialogo = Dialogo.EditarHablante(it) } },
                alTocarMarcador = { m -> if (medio) dialogo = Dialogo.Nota(m.tiempoMs, m) else vm.reproducirDesde(m.tiempoMs) },
            )
        }
    }

    // ── Diálogos ──
    when (val d = dialogo) {
        null -> Unit
        is Dialogo.EditarSegmento -> DialogoEditarSegmento(d.s, alGuardar = { vm.editarSegmento(d.s.id, it); dialogo = null }, alCerrar = { dialogo = null })
        is Dialogo.MenuSegmento -> DialogoMenuSegmento(
            s = d.s, medio = medio, avanzado = avanzado && conHablantes,
            alReproducir = { vm.reproducirDesde(d.s.inicioMs); dialogo = null },
            alEditar = { dialogo = Dialogo.EditarSegmento(d.s) },
            alCopiar = { copiar(d.s.texto); dialogo = null },
            alMarcar = { dialogo = Dialogo.Nota(d.s.inicioMs) },
            alReasignar = { dialogo = Dialogo.ElegirHablante(d.s, dividir = false) },
            alDividir = { dialogo = Dialogo.ElegirHablante(d.s, dividir = true) },
            alCerrar = { dialogo = null },
        )
        is Dialogo.ElegirHablante -> DialogoElegirHablante(
            hablantes = doc.hablantes.filter { !it.varios }, actual = d.s.hablanteId, dividir = d.dividir,
            alElegir = { id -> if (d.dividir) vm.dividirTurno(d.s.id, id) else vm.reasignar(d.s.id, id); dialogo = null },
            alCerrar = { dialogo = null },
        )
        is Dialogo.EditarHablante -> DialogoHablante(
            h = d.h, otros = doc.hablantes.filter { it.id != d.h.id && !it.varios }, avanzado = avanzado, puedeRegistrar = vm.puedeRegistrar(),
            alRenombrar = { vm.renombrar(d.h, it); dialogo = null },
            alGuardarVoz = { vm.guardarVoz(e.transcripcion, d.h, it); dialogo = null },
            alColor = { vm.cambiarColor(d.h, it) },
            alUnir = { destino -> vm.unir(d.h, destino); dialogo = null },
            alCerrar = { dialogo = null },
        )
        is Dialogo.Nota -> DialogoNota(
            tiempoMs = d.tiempoMs, marcador = d.marcador,
            alGuardar = { nota -> if (d.marcador != null) vm.editarMarcador(d.marcador, nota) else vm.añadirMarcador(d.tiempoMs, nota); dialogo = null },
            alBorrar = { d.marcador?.let(vm::borrarMarcador); dialogo = null },
            alReproducir = { vm.reproducirDesde(d.tiempoMs); dialogo = null },
            alCerrar = { dialogo = null },
        )
        Dialogo.Marcadores -> DialogoMarcadores(
            marcadores = e.marcadores,
            alAñadir = { dialogo = Dialogo.Nota(posicion ?: 0L) },
            alAbrir = { m -> dialogo = Dialogo.Nota(m.tiempoMs, m) },
            alCerrar = { dialogo = null },
        )
        Dialogo.Capitulos -> DialogoCapitulos(
            capitulos = capitulos, actual = com.vozclara.app.resumen.Capitulos.actual(capitulos, posicion ?: -1L),
            alElegir = { c -> vm.reproducirDesde(c.inicioMs); dialogo = null },
            alCerrar = { dialogo = null },
        )
        Dialogo.Versiones -> DialogoVersiones(
            versiones = e.versiones, activa = e.transcripcion.id, nombre = vm::nombreModelo,
            alUsar = { vm.usarVersion(it); dialogo = null },
            alComparar = { vm.comparar(it); dialogo = null },
            alBorrar = { vm.borrarVersion(it) },
            alCerrar = { dialogo = null },
        )
        Dialogo.Estadisticas -> DialogoEstadisticas(Estadisticas.de(doc, e.audio.duracionMs)) { dialogo = null }
        Dialogo.Exportar -> DialogoExportar(
            avanzado = avanzado, conHablantesInicial = mostrarTurnos, conTiemposInicial = verTiempos, hayHablantes = conHablantes,
            alCompartir = { f, o -> compartirArchivo(f, o); dialogo = null },
            alGuardar = { f, o ->
                pendienteTexto = "${f.name}|${if (o.conHablantes) 1 else 0}|${if (o.conTiempos) 1 else 0}"
                guardarComo.launch(vm.nombreArchivo(f)); dialogo = null
            },
            alCerrar = { dialogo = null },
        )
    }
    vm.comparacion.collectAsStateWithLifecycle().value?.let { (otra, trozos) ->
        DialogoComparacion(nombre = vm.nombreModelo(otra), fecha = Formato.fecha(otra.creadaEn), trozos = trozos, alCerrar = vm::cerrarComparacion)
    }
}

/** Segmento que suena en [posicionMs] (o el último que empezó antes, si cae en una pausa). */
internal fun segmentoEn(segmentos: List<Segmento>, posicionMs: Long): Segmento? {
    var lo = 0; var hi = segmentos.size - 1; var res = -1
    while (lo <= hi) {
        val m = (lo + hi) / 2
        if (segmentos[m].inicioMs <= posicionMs) { res = m; lo = m + 1 } else hi = m - 1
    }
    return segmentos.getOrNull(res)
}

/** Reparte los marcadores en el bloque donde caen (los anteriores al primero, en el primero). */
internal fun repartirMarcadores(marcadores: List<Marcador>, bloques: List<Bloque>): Map<Int, List<Marcador>> {
    if (bloques.isEmpty()) return emptyMap()
    return marcadores.groupBy { m -> bloques.indexOfLast { it.inicioMs <= m.tiempoMs }.coerceAtLeast(0) }
}

private data class ColoresTexto(val actual: Color, val coincidencia: Color, val coincidenciaActual: Color, val sobreCoincidenciaActual: Color, val dudosa: Color)

/** Párrafo o turno: el texto de sus segmentos (tocar = reproducir o editar; mantener = opciones del segmento). */
@Composable
private fun BloqueTexto(
    b: Bloque,
    turno: Boolean,
    verTiempos: Boolean,
    estilo: androidx.compose.ui.text.TextStyle,
    colores: ColoresTexto,
    actualId: Long?,
    coincidencias: Map<Long, List<Coincidencia>>,
    coincidenciaActual: Coincidencia?,
    verConfianza: Boolean,
    marcadores: List<Marcador>,
    alTocar: (Segmento) -> Unit,
    alMantener: (Segmento) -> Unit,
    alTocarNombre: () -> Unit,
    alTocarMarcador: (Marcador) -> Unit,
) {
    val (texto, rangos) = remember(b, actualId, coincidencias, coincidenciaActual, verConfianza, colores) {
        construir(b, actualId, coincidencias, coincidenciaActual, verConfianza, colores)
    }
    var disposicion by remember { mutableStateOf<TextLayoutResult?>(null) }
    // El gesto se crea una vez por bloque: las acciones actuales (p. ej. con «Editar» activado) se leen de aquí.
    val tocar by rememberUpdatedState(alTocar)
    val mantener by rememberUpdatedState(alMantener)
    fun segmentoTocado(offset: androidx.compose.ui.geometry.Offset): Segmento? {
        val l = disposicion ?: return null
        val i = l.getOffsetForPosition(offset)
        return rangos.firstOrNull { i in it.first }?.second ?: rangos.lastOrNull { it.first.first <= i }?.second
    }
    val etiquetaReproducir = stringResource(R.string.texto_reproducir_desde_aqui)
    val etiquetaOpciones = stringResource(R.string.texto_opciones_frase)
    val plantillaTocar = stringResource(R.string.texto_accion_frase)
    val plantillaOpciones = stringResource(R.string.texto_opciones_de_frase)
    val cuerpo = @Composable {
        Text(
            texto, style = estilo,
            onTextLayout = { disposicion = it },
            modifier = Modifier
                .fillMaxWidth()
                // Con ratón (PC): mano sobre las frases, que se pueden pulsar.
                .pointerHoverIcon(androidx.compose.ui.input.pointer.PointerIcon.Hand)
                .pointerInput(rangos) {
                    detectTapGestures(
                        onTap = { o -> segmentoTocado(o)?.let(tocar) },
                        onLongPress = { o -> segmentoTocado(o)?.let(mantener) },
                    )
                }
                // Con ratón (PC), el botón derecho abre las opciones de la frase, como mantener pulsado.
                .pointerInput(rangos) {
                    awaitPointerEventScope {
                        while (true) {
                            val e = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                            if (e.type == androidx.compose.ui.input.pointer.PointerEventType.Press && e.buttons.isSecondaryPressed) {
                                e.changes.firstOrNull()?.let { c -> segmentoTocado(c.position)?.let(mantener); c.consume() }
                            }
                        }
                    }
                }
                .semantics {
                    onClick(label = etiquetaReproducir) { b.segmentos.firstOrNull()?.let(tocar); true }
                    onLongClick(label = etiquetaOpciones) { b.segmentos.firstOrNull()?.let(mantener); true }
                    // Con TalkBack, cada frase del bloque tiene su acción (reproducir o editar, y sus opciones).
                    if (b.segmentos.size > 1) customActions = b.segmentos.flatMap { sg ->
                        val inicio = sg.texto.take(40)
                        listOf(
                            CustomAccessibilityAction(String.format(plantillaTocar, inicio)) { tocar(sg); true },
                            CustomAccessibilityAction(String.format(plantillaOpciones, inicio)) { mantener(sg); true },
                        )
                    }
                },
        )
        marcadores.forEach { m ->
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { alTocarMarcador(m) },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.Bookmark, contentDescription = stringResource(R.string.texto_marcador), tint = MaterialTheme.colorScheme.secondary)
                Text(Formato.duracion(m.tiempoMs) + if (m.nota.isNotBlank()) " · ${m.nota}" else "",
                    style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = 8.dp))
            }
        }
    }
    if (!turno) {
        Column {
            if (verTiempos) Text(Formato.duracion(b.inicioMs), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            cuerpo()
        }
        return
    }
    val color = b.hablante?.let { Color(it.colorArgb) } ?: MaterialTheme.colorScheme.outline
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
        Box(Modifier.width(4.dp).fillMaxHeight().background(color, RoundedCornerShape(2.dp)))
        Column(Modifier.padding(start = 12.dp).weight(1f)) {
            val nombre = b.hablante?.nombre ?: stringResource(R.string.hablante_desconocido)
            Row(
                Modifier.heightIn(min = 48.dp).clickable(enabled = b.hablante?.varios == false, onClickLabel = stringResource(R.string.hablante_editar), onClick = alTocarNombre),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // El color del hablante va en la barra y en el punto; el nombre, en el color de texto (contraste AA).
                Box(Modifier.size(10.dp).background(color, CircleShape))
                Text(nombre, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.padding(start = 8.dp, end = 8.dp))
                if (verTiempos) Text(Formato.duracion(b.inicioMs), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            cuerpo()
        }
    }
}

/** Texto del bloque con la frase actual, las coincidencias y las palabras dudosas resaltadas; y el rango de cada segmento. */
private fun construir(
    b: Bloque, actualId: Long?, coincidencias: Map<Long, List<Coincidencia>>, coincidenciaActual: Coincidencia?,
    verConfianza: Boolean, c: ColoresTexto,
): Pair<AnnotatedString, List<Pair<IntRange, Segmento>>> {
    val rangos = ArrayList<Pair<IntRange, Segmento>>()
    val texto = buildAnnotatedString {
        b.segmentos.forEachIndexed { i, s ->
            if (i > 0) append(' ')
            val ini = length
            // Se conserva el texto tal cual (sin recortar) para que los índices de la búsqueda coincidan.
            append(s.texto)
            val fin = length
            rangos += (ini until fin) to s
            if (s.id == actualId) addStyle(SpanStyle(background = c.actual), ini, fin)
            if (verConfianza) Edicion.bajaConfianza(s).forEach { r ->
                addStyle(SpanStyle(color = c.dudosa, textDecoration = TextDecoration.Underline), ini + r.first, ini + r.last + 1)
            }
            coincidencias[s.id]?.forEach { m ->
                val esActual = m == coincidenciaActual
                addStyle(
                    if (esActual) SpanStyle(background = c.coincidenciaActual, color = c.sobreCoincidenciaActual, fontWeight = FontWeight.Bold)
                    else SpanStyle(background = c.coincidencia),
                    ini + m.inicio, ini + m.fin,
                )
            }
        }
    }
    return texto to rangos
}
