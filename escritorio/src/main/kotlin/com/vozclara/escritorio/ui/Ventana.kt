package com.vozclara.escritorio.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Article
import androidx.compose.material.icons.automirrored.rounded.Article
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.awtTransferable
import kotlinx.coroutines.launch
import com.vozclara.escritorio.captura.efectiva
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.vozclara.app.comun.ModoUso
import com.vozclara.escritorio.recursos.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** Destinos de la barra lateral (los mismos que la barra inferior de Android) y la fase E en que llegan. */
enum class DestinoEscritorio(
    val etiqueta: StringResource, val subtitulo: StringResource?, val icono: ImageVector, val iconoSel: ImageVector,
    val fase: String?, val pendiente: StringResource?,
) {
    INICIO(Res.string.destino_inicio, null, Icons.Outlined.Home, Icons.Rounded.Home, null, null),
    GRABAR(Res.string.destino_grabar, Res.string.inicio_sub_grabar, Icons.Outlined.Mic, Icons.Rounded.Mic, "E2", Res.string.esc_proximamente_e2),
    TRATAR(Res.string.destino_tratar, Res.string.inicio_sub_tratar, Icons.Outlined.GraphicEq, Icons.Rounded.GraphicEq, "E3", Res.string.esc_proximamente_e3),
    TRANSCRIBIR(Res.string.destino_transcribir, Res.string.inicio_sub_transcribir, Icons.Outlined.Subtitles, Icons.Rounded.Subtitles, "E4", Res.string.esc_proximamente_e4),
    TEXTO(Res.string.destino_texto, Res.string.inicio_sub_texto, Icons.AutoMirrored.Outlined.Article, Icons.AutoMirrored.Rounded.Article, "E6", Res.string.esc_proximamente_e6),
    RESUMIR(Res.string.destino_resumir, Res.string.inicio_sub_resumir, Icons.Outlined.Summarize, Icons.Rounded.Summarize, "E7", Res.string.esc_proximamente_e7),
    GESTION(Res.string.destino_gestion, Res.string.inicio_sub_gestion, Icons.Outlined.LibraryMusic, Icons.Rounded.LibraryMusic, "E8", Res.string.esc_proximamente_e8),
    AJUSTES(Res.string.destino_ajustes, null, Icons.Outlined.Settings, Icons.Rounded.Settings, null, null),
}

fun ModoUso.nombre(): StringResource = when (this) {
    ModoUso.SIMPLE -> Res.string.modo_simple
    ModoUso.MEDIO -> Res.string.modo_medio
    ModoUso.AVANZADO -> Res.string.modo_avanzado
}

/** Avisos breves (snackbar) para cualquier pantalla. */
val LocalAvisos = staticCompositionLocalOf<(String) -> Unit> { {} }

/** Ventana principal: barra lateral (en el PC hay sitio a lo ancho), barra superior y el destino actual. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalComposeUiApi::class)
@Composable
fun ContenidoVentana(app: EstadoApp, inicial: DestinoEscritorio = DestinoEscritorio.INICIO, grabarAlAbrir: Boolean = false) {
    val ajustes by app.ajustes.collectAsState()
    var destino by remember { mutableStateOf(if (grabarAlAbrir) DestinoEscritorio.GRABAR else inicial) }
    if (grabarAlAbrir) LaunchedEffect(Unit) {
        val a = app.ajustes.value
        if (!app.grabador.ocupado()) app.grabador.iniciar(a.grabacion.efectiva(a.modo), a.generales.plantillaNombre)
    }
    val grabacion by app.grabador.estado.collectAsState()
    val enCurso = grabacion.fase == com.vozclara.escritorio.captura.FaseGrabacion.GRABANDO || grabacion.fase == com.vozclara.escritorio.captura.FaseGrabacion.PAUSA
    val snackbar = remember { SnackbarHostState() }
    val ambito = rememberCoroutineScope()
    val avisar: (String) -> Unit = { t -> ambito.launch { snackbar.currentSnackbarData?.dismiss(); snackbar.showSnackbar(t, withDismissAction = true) } }
    // Arrastrar audios o vídeos a la ventana: se importan (como «Compartir con VozClara» en Android).
    var encima by remember { mutableStateOf(false) }
    val destinoSoltar = remember {
        object : DragAndDropTarget {
            override fun onEntered(event: DragAndDropEvent) { encima = true }
            override fun onExited(event: DragAndDropEvent) { encima = false }
            override fun onEnded(event: DragAndDropEvent) { encima = false }
            override fun onDrop(event: DragAndDropEvent): Boolean {
                encima = false
                val archivos = archivosSoltados(event)
                if (archivos.isEmpty()) return false
                app.importador.importar(archivos)
                destino = DestinoEscritorio.GRABAR
                return true
            }
        }
    }
    val avisosAndroid = remember(avisar) {
        com.vozclara.app.comun.ui.Avisos { t, accion, alAccion ->
            ambito.launch {
                snackbar.currentSnackbarData?.dismiss()
                val r = snackbar.showSnackbar(t, actionLabel = accion, withDismissAction = true,
                    duration = if (accion == null) androidx.compose.material3.SnackbarDuration.Short else androidx.compose.material3.SnackbarDuration.Long)
                if (r == androidx.compose.material3.SnackbarResult.ActionPerformed) alAccion?.invoke()
            }
        }
    }
    // Toast de Android y avisos de los trabajos (Notificaciones) también salen como avisos de la ventana.
    DisposableEffect(avisar) {
        com.vozclara.escritorio.sistema.AccionesEscritorio.avisar = avisar
        com.vozclara.app.trabajos.Notificaciones.alAvisar = { titulo, texto, _ -> avisar(if (texto.isBlank()) titulo else "$titulo · $texto") }
        onDispose {
            com.vozclara.escritorio.sistema.AccionesEscritorio.avisar = {}
            com.vozclara.app.trabajos.Notificaciones.alAvisar = { _, _, _ -> }
        }
    }
    val actividad = remember { android.app.Activity(app.contexto) }
    val duenoVm = remember(app) { object : androidx.lifecycle.ViewModelStoreOwner { override val viewModelStore = app.almacenViewModels } }
    CompositionLocalProvider(
        LocalAvisos provides avisar,
        com.vozclara.app.comun.ui.LocalAvisos provides avisosAndroid,
        androidx.activity.compose.LocalActivity provides actividad,
        androidx.compose.ui.platform.LocalContext provides app.contexto,
        androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner provides duenoVm,
    ) {
    Row(Modifier.fillMaxSize().dragAndDropTarget(shouldStartDragAndDrop = { true }, target = destinoSoltar)) {
        NavigationRail(Modifier.fillMaxHeight()) {
            Spacer(Modifier.height(8.dp))
            DestinoEscritorio.entries.filter { it != DestinoEscritorio.AJUSTES }.forEach { d ->
                val sel = d == destino
                val etiqueta = stringResource(d.etiqueta)
                // Grabando fuera de «Grabar»: punto rojo y cronómetro en su entrada de la barra lateral.
                val grabandoAqui = d == DestinoEscritorio.GRABAR && enCurso
                val descGrabando = stringResource(Res.string.esc_grabando_lateral)
                NavigationRailItem(
                    selected = sel, onClick = { destino = d },
                    icon = {
                        if (grabandoAqui) BadgedBox(badge = { Badge(containerColor = MaterialTheme.colorScheme.error) }) {
                            Icon(if (sel) d.iconoSel else d.icono, contentDescription = descGrabando)
                        } else Icon(if (sel) d.iconoSel else d.icono, contentDescription = null)
                    },
                    label = { Text(if (grabandoAqui) com.vozclara.app.comun.Formato.duracion(grabacion.ms) else etiqueta) },
                )
            }
            Spacer(Modifier.weight(1f))
            NavigationRailItem(
                selected = destino == DestinoEscritorio.AJUSTES, onClick = { destino = DestinoEscritorio.AJUSTES },
                icon = { Icon(Icons.Outlined.Settings, contentDescription = null) },
                label = { Text(stringResource(Res.string.destino_ajustes)) },
            )
            Spacer(Modifier.height(8.dp))
        }
        Scaffold(
            topBar = {
                TopAppBar(
                    title = {
                        Text(if (destino == DestinoEscritorio.INICIO) stringResource(Res.string.esc_titulo_ventana) else stringResource(destino.etiqueta))
                    },
                    actions = { SelectorModo(ajustes.modo) { app.cambiarModo(it) } },
                )
            },
            bottomBar = { MiniReproductor(app.reproductor) { id -> app.cambiarAudioActivo(id); destino = DestinoEscritorio.TEXTO } },
            snackbarHost = { SnackbarHost(snackbar) },
        ) { relleno ->
            Box(Modifier.padding(relleno).fillMaxSize()) {
                when (destino) {
                    DestinoEscritorio.INICIO -> PantallaInicioEscritorio(app) { destino = it }
                    DestinoEscritorio.GRABAR -> PantallaCapturaEscritorio(app) { destino = it }
                    DestinoEscritorio.AJUSTES -> PantallaAjustesEscritorio(app)
                    // Fase E3: la pantalla Tratar de Android, tal cual (su ViewModel lo crea el Inyector).
                    DestinoEscritorio.TRATAR -> {
                        // «Elegir audio»: el selector con búsqueda (Gestión completa llega en E8).
                        var elegir by remember { mutableStateOf(false) }
                        if (elegir) DialogoElegirAudio(app, onCerrar = { elegir = false }) { app.cambiarAudioActivo(it.id); elegir = false }
                        com.vozclara.app.tratamiento.PantallaTratamiento(
                            alElegirAudio = { elegir = true }, alGrabarImportar = { destino = DestinoEscritorio.GRABAR },
                        )
                    }
                    DestinoEscritorio.TRANSCRIBIR, DestinoEscritorio.TEXTO, DestinoEscritorio.RESUMIR -> {
                        val vacio = when (destino) {
                            DestinoEscritorio.TRANSCRIBIR -> Res.string.vacio_transcribir
                            DestinoEscritorio.TEXTO -> Res.string.vacio_texto
                            else -> Res.string.vacio_resumir
                        }
                        val d = destino
                        ConAudioActivo(app, vacio, alGrabarImportar = { destino = DestinoEscritorio.GRABAR }) { Proximamente(d) }
                    }
                    else -> Proximamente(destino)
                }
                if (encima) Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.92f)) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(stringResource(Res.string.esc_soltar_para_importar), style = MaterialTheme.typography.headlineMedium)
                    }
                }
            }
        }
    }
    }
    // Avisos de la grabación y diálogo «Grabación guardada» en cualquier pantalla (se puede grabar y navegar).
    CompositionLocalProvider(LocalAvisos provides avisar) { AvisosGrabacion(app) { destino = it } }
    // Error del reproductor (archivo que no se puede leer).
    val rep by app.reproductor.estado.collectAsState()
    val textoError = stringResource(Res.string.aviso_no_se_puede_reproducir)
    LaunchedEffect(rep.error) { if (rep.error) avisar(textoError) }
}

/** Archivos soltados en la ventana con extensión de audio o vídeo. */
@OptIn(ExperimentalComposeUiApi::class)
private fun archivosSoltados(event: DragAndDropEvent): List<java.io.File> {
    val t = event.awtTransferable
    if (!t.isDataFlavorSupported(java.awt.datatransfer.DataFlavor.javaFileListFlavor)) return emptyList()
    @Suppress("UNCHECKED_CAST")
    val lista = runCatching { t.getTransferData(java.awt.datatransfer.DataFlavor.javaFileListFlavor) as List<java.io.File> }.getOrDefault(emptyList())
    return lista.filter { it.isFile && it.extension.lowercase() in com.vozclara.escritorio.captura.ImportadorEscritorio.EXTENSIONES }
}

@Composable
private fun SelectorModo(modo: ModoUso, alCambiar: (ModoUso) -> Unit) {
    var abierto by remember { mutableStateOf(false) }
    val descripcion = stringResource(Res.string.cd_modo, stringResource(modo.nombre()))
    Box {
        AssistChip(
            onClick = { abierto = true },
            label = { Text(stringResource(Res.string.esc_modo_chip, stringResource(modo.nombre()))) },
            leadingIcon = { Icon(Icons.Outlined.Tune, contentDescription = null) },
            modifier = Modifier.padding(end = 12.dp).semantics(mergeDescendants = true) { contentDescription = descripcion },
        )
        DropdownMenu(expanded = abierto, onDismissRequest = { abierto = false }) {
            ModoUso.entries.forEach { m ->
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(stringResource(m.nombre()))
                            Text(stringResource(when (m) {
                                ModoUso.SIMPLE -> Res.string.modo_simple_desc
                                ModoUso.MEDIO -> Res.string.modo_medio_desc
                                ModoUso.AVANZADO -> Res.string.modo_avanzado_desc
                            }), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    },
                    leadingIcon = { RadioButton(selected = m == modo, onClick = null) },
                    onClick = { abierto = false; alCambiar(m) },
                )
            }
        }
    }
}

@Composable
private fun PantallaInicioEscritorio(app: EstadoApp, alIr: (DestinoEscritorio) -> Unit) {
    val ajustes by app.ajustes.collectAsState()
    val avisos = LocalAvisos.current
    val pronto = stringResource(Res.string.esc_hacerlo_todo_pronto)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(stringResource(Res.string.inicio_saludo), style = MaterialTheme.typography.headlineMedium,
            modifier = Modifier.semantics { heading() })
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            ExtendedFloatingActionButton(
                onClick = {
                    alIr(DestinoEscritorio.GRABAR)
                    if (!app.grabador.grabando()) app.grabador.iniciar(ajustes.grabacion.efectiva(ajustes.modo), ajustes.generales.plantillaNombre)
                },
                icon = { Icon(Icons.Rounded.Mic, null) }, text = { Text(stringResource(Res.string.inicio_grabar_ahora)) },
            )
            OutlinedButton(onClick = { avisos(pronto) }, modifier = Modifier.heightIn(min = 56.dp)) {
                Icon(Icons.Rounded.AutoAwesome, null); Spacer(Modifier.width(8.dp)); Text(stringResource(Res.string.inicio_hacerlo_todo))
            }
        }
        val destinos = DestinoEscritorio.entries.filter { it.subtitulo != null }
        destinos.chunked(3).forEach { fila ->
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                fila.forEach { d ->
                    ElevatedCard(onClick = { alIr(d) }, modifier = Modifier.weight(1f).heightIn(min = 120.dp)) {
                        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(d.iconoSel, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(32.dp))
                            Text(stringResource(d.etiqueta), style = MaterialTheme.typography.titleLarge)
                            Text(stringResource(d.subtitulo!!), style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                repeat(3 - fila.size) { Spacer(Modifier.weight(1f)) }
            }
        }
        Recientes(app, alIr)
    }
}

/** Los 3 últimos audios: tocar = hacerlo activo e ir a Gestión; ▶ = reproducir sin abrir. */
@Composable
private fun Recientes(app: EstadoApp, alIr: (DestinoEscritorio) -> Unit) {
    val recientes by remember { app.bd.audioDao().observarRecientes(3) }.collectAsState(emptyList())
    Text(stringResource(Res.string.inicio_recientes), style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
    if (recientes.isEmpty()) {
        Text(stringResource(Res.string.inicio_recientes_vacio), color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    recientes.forEach { a ->
        ListItem(
            headlineContent = { Text(a.nombre) },
            supportingContent = { Text(stringResource(Res.string.esc_detalle_audio, com.vozclara.app.comun.Formato.duracion(a.duracionMs), a.formato, com.vozclara.app.comun.Formato.fecha(a.creadoEn))) },
            trailingContent = {
                IconButton(onClick = { app.reproducir(a) }) { Icon(Icons.Rounded.PlayArrow, stringResource(Res.string.cd_reproducir_audio, a.nombre)) }
            },
            modifier = Modifier.clickable { app.cambiarAudioActivo(a.id); alIr(DestinoEscritorio.GESTION) },
        )
    }
}

@Composable
private fun Proximamente(d: DestinoEscritorio) {
    Column(Modifier.fillMaxSize().padding(48.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center) {
        Icon(d.iconoSel, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(56.dp))
        Spacer(Modifier.height(16.dp))
        Text(stringResource(Res.string.esc_proximamente_titulo, d.fase.orEmpty()), style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.semantics { heading() })
        Spacer(Modifier.height(8.dp))
        d.pendiente?.let { Text(stringResource(it), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}
