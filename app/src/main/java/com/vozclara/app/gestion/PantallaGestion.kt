package com.vozclara.app.gestion

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Label
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material3.Checkbox
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vozclara.app.R
import com.vozclara.app.comun.Formato
import com.vozclara.app.comun.ui.AccionVacio
import com.vozclara.app.comun.ui.EstadoVacio
import com.vozclara.app.comun.ui.LocalAvisos
import com.vozclara.app.datos.bd.AudioConEstado
import com.vozclara.app.datos.bd.OrigenAudio
import com.vozclara.app.reproductor.BotonReproducir
import kotlinx.coroutines.launch

/** Diálogo abierto en Gestión (uno a la vez). */
private sealed interface Dialogo {
    data class Renombrar(val id: Long) : Dialogo
    data class Info(val id: Long) : Dialogo
    data class Etiquetas(val ids: Set<Long>) : Dialogo
    /** Ajustes generales › «Confirmar antes de borrar». */
    data class ConfirmarBorrar(val ids: Set<Long>) : Dialogo
}

/** Gestión de audios (docs/01_ESPECIFICACION.md §8). */
@Composable
fun PantallaGestion(alGrabarImportar: () -> Unit, alPapelera: () -> Unit, vm: GestionViewModel = hiltViewModel()) {
    val estadoONulo by vm.estado.collectAsStateWithLifecycle()
    val espacio by vm.espacio.collectAsStateWithLifecycle()
    val e = estadoONulo ?: return
    val avisos = LocalAvisos.current
    val contexto = LocalContext.current
    val recursos = LocalResources.current
    var dialogo by remember { mutableStateOf<Dialogo?>(null) }
    // Se guarda para sobrevivir a la recreación de la Activity mientras está abierto el selector de carpeta.
    var pendientesExportar by rememberSaveable { mutableStateOf(LongArray(0)) }

    val elegirCarpeta = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        val ids = pendientesExportar.toSet()
        pendientesExportar = LongArray(0)
        if (uri != null && ids.isNotEmpty()) {
            vm.exportar(ids, uri) { n ->
                avisos.mostrar(
                    if (n == ids.size) recursos.getQuantityString(R.plurals.aviso_exportados, n, n)
                    else recursos.getString(R.string.aviso_error_exportar, n, ids.size),
                )
            }
        }
    }
    val exportar = { ids: Set<Long> -> pendientesExportar = ids.toLongArray(); elegirCarpeta.launch(null) }
    val compartir = { ids: Set<Long> ->
        if (!compartirAudios(contexto, vm.audiosDe(ids), vm)) avisos.mostrar(recursos.getString(R.string.aviso_error_compartir))
    }
    val borrarYa = { ids: Set<Long> ->
        vm.aPapelera(ids)
        avisos.mostrar(recursos.getQuantityString(R.plurals.aviso_papelera, ids.size, ids.size), recursos.getString(R.string.accion_deshacer)) {
            vm.restaurar(ids)
        }
    }
    val confirmarBorrar by vm.confirmarBorrar.collectAsStateWithLifecycle()
    val borrar = { ids: Set<Long> -> if (confirmarBorrar) dialogo = Dialogo.ConfirmarBorrar(ids) else borrarYa(ids) }
    /** «Hacerlo todo» (pasos = null) o una acción por lotes (Tratar, Transcribir, Resumir). */
    val lanzar = { ids: Set<Long>, pasos: List<com.vozclara.app.trabajos.PasoFlujo>? ->
        vm.lanzarFlujo(ids, pasos)
        vm.salirSeleccion()
        avisos.mostrar(recursos.getQuantityString(R.plurals.aviso_flujo_en_marcha, ids.size, ids.size))
    }
    val favorito = { a: AudioConEstado ->
        val nuevo = !a.audio.favorito
        vm.cambiarFavorito(setOf(a.audio.id), nuevo)
        avisos.mostrar(recursos.getString(if (nuevo) R.string.aviso_favorito_si else R.string.aviso_favorito_no, a.audio.nombre))
    }

    BackHandler(enabled = e.seleccionando) { vm.salirSeleccion() }

    if (e.total == 0) {
        Column(Modifier.fillMaxSize()) {
            if (e.enPapelera > 0) BotonPapelera(e.enPapelera, alPapelera, Modifier.align(Alignment.End))
            EstadoVacio(
                icono = Icons.Rounded.LibraryMusic,
                titulo = stringResource(R.string.vacio_gestion_titulo),
                texto = stringResource(R.string.vacio_gestion_desc),
                acciones = listOf(AccionVacio(stringResource(R.string.accion_grabar_importar), alGrabarImportar)),
                modifier = Modifier.weight(1f),
            )
        }
        return
    }

    Column(Modifier.fillMaxSize()) {
        if (e.seleccionando) {
            BarraSeleccion(
                e = e,
                alSalir = vm::salirSeleccion,
                alTodo = { vm.seleccionar(e.visibles.map { it.audio.id }) },
                alFavorito = {
                    // Si todos son ya favoritos, se quitan; si no, se marcan todos.
                    val todos = e.seleccion.all { e.porId[it]?.audio?.favorito == true }
                    vm.cambiarFavorito(e.seleccion, !todos)
                },
                alEtiquetas = { dialogo = Dialogo.Etiquetas(e.seleccion) },
                alExportar = { exportar(e.seleccion) },
                alCompartir = { compartir(e.seleccion) },
                alBorrar = { borrar(e.seleccion) },
                alLote = { pasos -> lanzar(e.seleccion, pasos) },
            )
        } else {
            Cabecera(e, vm, alPapelera)
        }
        Filtros(e, vm)
        Text(
            stringResource(
                R.string.gestion_resumen,
                pluralStringResource(R.plurals.gestion_n_audios, e.total, e.total),
                espacio?.let { Formato.tamano(contexto, it.totalBytes) } ?: "…",
            ),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
        if (e.visibles.isEmpty()) {
            EstadoVacio(
                icono = Icons.Rounded.Search,
                titulo = stringResource(R.string.gestion_sin_resultados_titulo),
                texto = stringResource(R.string.gestion_sin_resultados),
                acciones = listOf(AccionVacio(stringResource(R.string.gestion_quitar_filtros), vm::quitarFiltros)),
                modifier = Modifier.weight(1f),
            )
            return@Column
        }
        // Teclado de PC: Ctrl+A marca todos los de la lista; Supr lleva los marcados a la papelera.
        com.vozclara.app.comun.ui.Atajos.Registrar(androidx.compose.ui.input.key.Key.A) { vm.seleccionar(e.visibles.map { it.audio.id }) }
        com.vozclara.app.comun.ui.Atajos.Registrar(androidx.compose.ui.input.key.Key.Delete, ctrl = false, activo = e.seleccionando) { borrar(e.seleccion) }
        LazyColumn(contentPadding = PaddingValues(bottom = 8.dp), modifier = Modifier.weight(1f)) {
            items(e.visibles, key = { it.audio.id }) { a ->
                ElementoAudio(
                    a = a,
                    e = e,
                    vm = vm,
                    alBorrar = { borrar(setOf(a.audio.id)) },
                    alFavorito = { favorito(a) },
                    alMenu = { opcion ->
                        val id = a.audio.id
                        when (opcion) {
                            OpcionMenu.RENOMBRAR -> dialogo = Dialogo.Renombrar(id)
                            OpcionMenu.DUPLICAR -> {
                                val nombre = recursos.getString(R.string.duplicar_nombre, a.audio.nombre)
                                vm.duplicar(id, nombre) { ok ->
                                    avisos.mostrar(if (ok) recursos.getString(R.string.aviso_duplicado, nombre) else recursos.getString(R.string.aviso_error_duplicar))
                                }
                            }
                            OpcionMenu.FAVORITO -> favorito(a)
                            OpcionMenu.ETIQUETAS -> dialogo = Dialogo.Etiquetas(setOf(id))
                            OpcionMenu.INFO -> dialogo = Dialogo.Info(id)
                            OpcionMenu.COMPARTIR -> compartir(setOf(id))
                            OpcionMenu.EXPORTAR -> exportar(setOf(id))
                            OpcionMenu.HACERLO_TODO -> lanzar(setOf(id), null)
                            OpcionMenu.SELECCIONAR -> vm.alternarSeleccion(id)
                            OpcionMenu.PAPELERA -> borrar(setOf(id))
                        }
                    },
                )
                HorizontalDivider()
            }
        }
    }

    when (val d = dialogo) {
        is Dialogo.Renombrar -> e.porId[d.id]?.let { a ->
            DialogoRenombrar(a.audio.nombre, alCancelar = { dialogo = null }) { nombre -> vm.renombrar(d.id, nombre); dialogo = null }
        } ?: LaunchedEffect(d) { dialogo = null }
        is Dialogo.Info -> e.porId[d.id]?.let { a ->
            DialogoInfo(a.audio, e.nombresEtiquetas(d.id)) { dialogo = null }
        } ?: LaunchedEffect(d) { dialogo = null }
        is Dialogo.Etiquetas -> DialogoEtiquetas(
            ids = d.ids,
            etiquetas = e.etiquetas,
            porAudio = e.etiquetasPorAudio,
            alPoner = { et, poner -> vm.ponerEtiqueta(et, d.ids, poner) },
            alCrear = { vm.crearEtiqueta(it, d.ids) },
            alBorrar = vm::borrarEtiqueta,
            alCerrar = { dialogo = null },
        )
        is Dialogo.ConfirmarBorrar -> AlertDialog(
            onDismissRequest = { dialogo = null },
            title = { Text(pluralStringResource(R.plurals.confirmar_borrar_titulo, d.ids.size, d.ids.size)) },
            text = { Text(stringResource(R.string.confirmar_borrar_texto)) },
            confirmButton = { TextButton(onClick = { dialogo = null; borrarYa(d.ids) }) { Text(stringResource(R.string.lote_borrar)) } },
            dismissButton = { TextButton(onClick = { dialogo = null }) { Text(stringResource(R.string.cancelar)) } },
        )
        null -> Unit
    }
}

@Composable
private fun BotonPapelera(n: Int, alPulsar: () -> Unit, modifier: Modifier = Modifier) {
    TextButton(onClick = alPulsar, modifier = modifier.heightIn(min = 48.dp)) {
        Icon(Icons.Rounded.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
        Text(stringResource(R.string.accion_papelera, n), modifier = Modifier.padding(start = 6.dp), maxLines = 1, softWrap = false)
    }
}

/** Búsqueda, orden y acceso a la papelera. */
@Composable
private fun Cabecera(e: EstadoGestion, vm: GestionViewModel, alPapelera: () -> Unit) {
    // El texto vive en la propia pantalla (síncrono): así el cursor no salta al escribir deprisa.
    var texto by rememberSaveable { mutableStateOf(e.filtros.texto) }
    LaunchedEffect(e.filtros.texto) { if (e.filtros.texto.isEmpty()) texto = "" }
    Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp)) {
        OutlinedTextField(
            value = texto,
            onValueChange = { texto = it; vm.buscar(it) },
            placeholder = { Text(stringResource(R.string.gestion_buscar), maxLines = 1, overflow = TextOverflow.Ellipsis) },
            leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
            trailingIcon = {
                if (texto.isNotEmpty()) {
                    IconButton(onClick = { texto = ""; vm.buscar("") }) { Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.cd_limpiar_busqueda)) }
                }
            },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .padding(end = 8.dp),
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { MenuOrden(e.orden, vm::ordenar) }
            BotonPapelera(e.enPapelera, alPapelera)
        }
    }
}

@Composable
private fun nombreCampo(c: CampoOrden): String = stringResource(
    when (c) {
        CampoOrden.FECHA -> R.string.orden_fecha
        CampoOrden.NOMBRE -> R.string.orden_nombre
        CampoOrden.DURACION -> R.string.orden_duracion
        CampoOrden.TAMANO -> R.string.orden_tamano
    },
)

@Composable
private fun MenuOrden(orden: Orden, alElegir: (Orden) -> Unit) {
    var abierto by remember { mutableStateOf(false) }
    val direccion = stringResource(if (orden.ascendente) R.string.orden_ascendente else R.string.orden_descendente)
    Box {
        TextButton(onClick = { abierto = true }, modifier = Modifier.heightIn(min = 48.dp)) {
            Icon(Icons.AutoMirrored.Rounded.Sort, contentDescription = null, modifier = Modifier.size(18.dp))
            Text(
                stringResource(R.string.cd_orden, nombreCampo(orden.campo), direccion),
                modifier = Modifier.padding(start = 6.dp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        DropdownMenu(expanded = abierto, onDismissRequest = { abierto = false }) {
            CampoOrden.entries.forEach { c ->
                DropdownMenuItem(
                    text = { Text(nombreCampo(c)) },
                    leadingIcon = { RadioButton(selected = orden.campo == c, onClick = null) },
                    onClick = { alElegir(orden.copy(campo = c)); abierto = false },
                )
            }
            HorizontalDivider()
            listOf(false to R.string.orden_descendente, true to R.string.orden_ascendente).forEach { (asc, res) ->
                DropdownMenuItem(
                    text = { Text(stringResource(res)) },
                    leadingIcon = { RadioButton(selected = orden.ascendente == asc, onClick = null) },
                    onClick = { alElegir(orden.copy(ascendente = asc)); abierto = false },
                )
            }
        }
    }
}

/** Chips de filtro combinables (desplazables en horizontal). */
@Composable
private fun Filtros(e: EstadoGestion, vm: GestionViewModel) {
    val f = e.filtros
    val chips = listOf(
        FiltroEstado(CategoriaEstado.TRATADO, true) to R.string.filtro_tratados,
        FiltroEstado(CategoriaEstado.TRATADO, false) to R.string.filtro_no_tratados,
        FiltroEstado(CategoriaEstado.TRANSCRITO, true) to R.string.filtro_transcritos,
        FiltroEstado(CategoriaEstado.TRANSCRITO, false) to R.string.filtro_no_transcritos,
        FiltroEstado(CategoriaEstado.HABLANTES, true) to R.string.filtro_con_hablantes,
        FiltroEstado(CategoriaEstado.HABLANTES, false) to R.string.filtro_sin_hablantes,
        FiltroEstado(CategoriaEstado.RESUMIDO, true) to R.string.filtro_resumidos,
        FiltroEstado(CategoriaEstado.RESUMIDO, false) to R.string.filtro_no_resumidos,
    )
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
    ) {
        FilterChip(selected = f.todos, onClick = vm::todos, label = { Text(stringResource(R.string.filtro_todos)) })
        FilterChip(
            selected = f.soloFavoritos,
            onClick = vm::alternarFavoritos,
            label = { Text(stringResource(R.string.filtro_favoritos)) },
            leadingIcon = { Icon(Icons.Rounded.Star, contentDescription = null, modifier = Modifier.size(18.dp)) },
        )
        chips.forEach { (chip, res) ->
            FilterChip(selected = chip in f.estados, onClick = { vm.alternarFiltro(chip) }, label = { Text(stringResource(res)) })
        }
        e.etiquetas.forEach { et ->
            FilterChip(
                selected = et.id in f.etiquetas,
                onClick = { vm.alternarEtiqueta(et.id) },
                label = { Text(et.nombre) },
                leadingIcon = { Icon(Icons.AutoMirrored.Rounded.Label, contentDescription = null, modifier = Modifier.size(18.dp)) },
            )
        }
    }
}

/** Barra de selección múltiple con las acciones por lotes. */
@Composable
private fun BarraSeleccion(
    e: EstadoGestion,
    alSalir: () -> Unit,
    alTodo: () -> Unit,
    alFavorito: () -> Unit,
    alEtiquetas: () -> Unit,
    alExportar: () -> Unit,
    alCompartir: () -> Unit,
    alBorrar: () -> Unit,
    alLote: (List<com.vozclara.app.trabajos.PasoFlujo>?) -> Unit,
) {
    var mas by remember { mutableStateOf(false) }
    Surface(color = MaterialTheme.colorScheme.secondaryContainer) {
        Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = alSalir) { Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.cd_salir_seleccion)) }
                Text(
                    pluralStringResource(R.plurals.seleccion_n, e.seleccion.size, e.seleccion.size),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = alTodo) { Icon(Icons.Rounded.SelectAll, contentDescription = stringResource(R.string.cd_seleccionar_todo)) }
                Box {
                    IconButton(onClick = { mas = true }) { Icon(Icons.Rounded.MoreVert, contentDescription = stringResource(R.string.lote_mas)) }
                    DropdownMenu(expanded = mas, onDismissRequest = { mas = false }) {
                        // Acciones por lotes: cada audio entra en la cola con los ajustes por defecto.
                        listOf(
                            R.string.lote_tratar to listOf(com.vozclara.app.trabajos.PasoFlujo.MEJORAR),
                            R.string.lote_transcribir to listOf(com.vozclara.app.trabajos.PasoFlujo.TRANSCRIBIR),
                            R.string.lote_resumir to listOf(com.vozclara.app.trabajos.PasoFlujo.RESUMIR),
                            R.string.menu_hacerlo_todo to null,
                        ).forEach { (res, pasos) ->
                            DropdownMenuItem(
                                text = { Text(stringResource(res)) },
                                onClick = { mas = false; alLote(pasos) },
                            )
                        }
                    }
                }
            }
            Row(
                horizontalArrangement = Arrangement.SpaceEvenly,
                modifier = Modifier.fillMaxWidth(),
            ) {
                AccionLote(Icons.Rounded.Star, R.string.lote_favorito, alFavorito)
                AccionLote(Icons.AutoMirrored.Rounded.Label, R.string.lote_etiquetas, alEtiquetas)
                AccionLote(Icons.Rounded.FileUpload, R.string.lote_exportar, alExportar)
                AccionLote(Icons.Rounded.Share, R.string.lote_compartir, alCompartir)
                AccionLote(Icons.Rounded.Delete, R.string.lote_borrar, alBorrar)
            }
        }
    }
}

@Composable
private fun AccionLote(icono: androidx.compose.ui.graphics.vector.ImageVector, texto: Int, alPulsar: () -> Unit) {
    TextButton(onClick = alPulsar, modifier = Modifier.heightIn(min = 48.dp)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icono, contentDescription = null)
            Text(stringResource(texto), style = MaterialTheme.typography.labelSmall, maxLines = 1)
        }
    }
}

private enum class OpcionMenu { RENOMBRAR, DUPLICAR, FAVORITO, ETIQUETAS, INFO, COMPARTIR, EXPORTAR, HACERLO_TODO, SELECCIONAR, PAPELERA }

/**
 * Un audio de la lista: deslizar a la izquierda = papelera, a la derecha = favorito (también como acciones de TalkBack);
 * toque = audio activo (o marcar, si se está seleccionando); pulsación larga = empezar a seleccionar.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ElementoAudio(
    a: AudioConEstado,
    e: EstadoGestion,
    vm: GestionViewModel,
    alBorrar: () -> Unit,
    alFavorito: () -> Unit,
    alMenu: (OpcionMenu) -> Unit,
) {
    val avisos = LocalAvisos.current
    val recursos = LocalResources.current
    val contexto = LocalContext.current
    val ambito = rememberCoroutineScope()
    val audio = a.audio
    val menuAbierto = remember { mutableStateOf(false) }
    val seleccionandoAhora = androidx.compose.runtime.rememberUpdatedState(e.seleccionando)
    // Ctrl y Mayús del último clic (PC; en el móvil van siempre sueltas).
    val ctrlMayus = remember { booleanArrayOf(false, false) }
    val esActivo = audio.id == e.activo
    val marcado = audio.id in e.seleccion
    val estadoDeslizar = rememberSwipeToDismissBoxState()
    val textoPapelera = stringResource(R.string.menu_papelera)
    val textoFavorito = stringResource(if (audio.favorito) R.string.menu_quitar_favorito else R.string.menu_favorito)

    SwipeToDismissBox(
        state = estadoDeslizar,
        enableDismissFromStartToEnd = !e.seleccionando,
        enableDismissFromEndToStart = !e.seleccionando,
        onDismiss = { valor ->
            when (valor) {
                SwipeToDismissBoxValue.EndToStart -> alBorrar()
                SwipeToDismissBoxValue.StartToEnd -> { alFavorito(); ambito.launch { estadoDeslizar.reset() } }
                SwipeToDismissBoxValue.Settled -> Unit
            }
        },
        backgroundContent = {
            val haciaIzquierda = estadoDeslizar.dismissDirection == SwipeToDismissBoxValue.EndToStart
            val color = if (haciaIzquierda) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.tertiaryContainer
            Box(
                Modifier
                    .fillMaxSize()
                    .background(color)
                    .padding(horizontal = 24.dp),
                contentAlignment = if (haciaIzquierda) Alignment.CenterEnd else Alignment.CenterStart,
            ) {
                Icon(
                    if (haciaIzquierda) Icons.Rounded.Delete else if (audio.favorito) Icons.Rounded.StarBorder else Icons.Rounded.Star,
                    contentDescription = null,
                    tint = if (haciaIzquierda) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onTertiaryContainer,
                )
            }
        },
    ) {
        val compacta = com.vozclara.app.comun.tema.LocalApariencia.current.compacta
        ListItem(
            headlineContent = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (audio.favorito) {
                        Icon(
                            Icons.Rounded.Star,
                            contentDescription = stringResource(R.string.cd_favorito),
                            tint = MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier.size(18.dp).padding(end = 4.dp),
                        )
                    }
                    Text(audio.nombre, maxLines = if (compacta) 1 else 2, overflow = TextOverflow.Ellipsis)
                }
            },
            supportingContent = {
                Column {
                    Text(
                        stringResource(R.string.gestion_detalle, Formato.duracion(audio.duracionMs), audio.formato, Formato.fecha(audio.creadoEn), Formato.tamano(contexto, audio.tamanoBytes)),
                        maxLines = if (compacta) 1 else Int.MAX_VALUE, overflow = TextOverflow.Ellipsis,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = if (compacta) 0.dp else 4.dp)) {
                        IconosEstado(a)
                        val etiquetas = e.nombresEtiquetas(audio.id)
                        if (etiquetas.isNotEmpty()) {
                            Text(
                                etiquetas.joinToString(" · "),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.secondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(start = 10.dp),
                            )
                        }
                    }
                }
            },
            leadingContent = {
                if (e.seleccionando) {
                    Checkbox(checked = marcado, onCheckedChange = null)
                } else {
                    Icon(
                        when (audio.origen) { OrigenAudio.GRABADO -> Icons.Rounded.Mic; OrigenAudio.COMPARTIDO -> Icons.Rounded.Share; else -> Icons.Rounded.FileDownload },
                        contentDescription = stringResource(
                            when (audio.origen) { OrigenAudio.GRABADO -> R.string.origen_grabado; OrigenAudio.COMPARTIDO -> R.string.origen_compartido; else -> R.string.origen_importado },
                        ),
                    )
                }
            },
            trailingContent = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (esActivo) Icon(Icons.Rounded.CheckCircle, contentDescription = stringResource(R.string.cd_audio_activo), tint = MaterialTheme.colorScheme.primary)
                    if (!e.seleccionando) {
                        BotonReproducir(audio, vm.reproductor)
                        MenuAudio(audio.nombre, audio.favorito, menuAbierto, alMenu)
                    }
                }
            },
            colors = when {
                marcado -> ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.primaryContainer)
                esActivo -> ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
                else -> ListItemDefaults.colors()
            },
            modifier = Modifier
                .semantics {
                    selected = if (e.seleccionando) marcado else esActivo
                    if (!e.seleccionando) {
                        customActions = listOf(
                            CustomAccessibilityAction(textoPapelera) { alBorrar(); true },
                            CustomAccessibilityAction(textoFavorito) { alFavorito(); true },
                        )
                    }
                }
                // Con ratón (PC): clic derecho = menú ⋮ (o marcar, si ya se está seleccionando).
                .pointerInput(audio.id) {
                    awaitPointerEventScope {
                        while (true) {
                            val ev = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                            if (ev.type == androidx.compose.ui.input.pointer.PointerEventType.Press) {
                                ctrlMayus[0] = ev.keyboardModifiers.isCtrlPressed; ctrlMayus[1] = ev.keyboardModifiers.isShiftPressed
                            }
                            if (ev.type == androidx.compose.ui.input.pointer.PointerEventType.Press && ev.buttons.isSecondaryPressed) {
                                ev.changes.forEach { it.consume() }
                                if (seleccionandoAhora.value) vm.alternarSeleccion(audio.id) else menuAbierto.value = true
                            }
                        }
                    }
                }
                .combinedClickable(
                    onLongClick = { vm.alternarSeleccion(audio.id) },
                    onLongClickLabel = stringResource(R.string.menu_seleccionar),
                ) {
                    // Ctrl+clic marca o desmarca; Mayús+clic marca un tramo (teclado de PC; en el móvil no hay).
                    if (ctrlMayus[0]) vm.alternarSeleccion(audio.id)
                    else if (ctrlMayus[1]) vm.seleccionarTramo(audio.id, e.visibles.map { it.audio.id })
                    else if (e.seleccionando) {
                        vm.alternarSeleccion(audio.id)
                    } else {
                        vm.activar(audio.id)
                        avisos.mostrar(recursos.getString(R.string.gestion_activado, audio.nombre))
                    }
                },
        )
    }
}

@Composable
private fun MenuAudio(nombre: String, favorito: Boolean, estado: androidx.compose.runtime.MutableState<Boolean>, alElegir: (OpcionMenu) -> Unit) {
    var abierto by estado
    Box {
        IconButton(onClick = { abierto = true }) { Icon(Icons.Rounded.MoreVert, contentDescription = stringResource(R.string.cd_mas_opciones, nombre)) }
        DropdownMenu(expanded = abierto, onDismissRequest = { abierto = false }) {
            listOf(
                OpcionMenu.RENOMBRAR to R.string.menu_renombrar,
                OpcionMenu.DUPLICAR to R.string.menu_duplicar,
                OpcionMenu.FAVORITO to if (favorito) R.string.menu_quitar_favorito else R.string.menu_favorito,
                OpcionMenu.ETIQUETAS to R.string.menu_etiquetas,
                OpcionMenu.INFO to R.string.menu_info,
                OpcionMenu.COMPARTIR to R.string.menu_compartir,
                OpcionMenu.EXPORTAR to R.string.menu_exportar,
                OpcionMenu.HACERLO_TODO to R.string.menu_hacerlo_todo,
                OpcionMenu.SELECCIONAR to R.string.menu_seleccionar,
                OpcionMenu.PAPELERA to R.string.menu_papelera,
            ).forEach { (op, res) ->
                DropdownMenuItem(text = { Text(stringResource(res)) }, onClick = { abierto = false; alElegir(op) })
            }
        }
    }
}
