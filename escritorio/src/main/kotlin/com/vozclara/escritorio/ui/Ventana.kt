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
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.vozclara.app.comun.ModoUso
import com.vozclara.escritorio.recursos.esc_parar_laboratorio
import com.vozclara.escritorio.recursos.inicio_hacerlo_todo_en_marcha
import com.vozclara.escritorio.recursos.inicio_hacerlo_todo_sin_audio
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

/** Navegación del PC: destino de la barra lateral y, encima, una pantalla secundaria (como las rutas de Android). */
class NavEscritorio(inicial: DestinoEscritorio) {
    private var principal by mutableStateOf(inicial)
    var secundaria by mutableStateOf<Secundaria?>(null)
    /** Ir a un destino cierra la secundaria abierta. */
    var destino: DestinoEscritorio
        get() = principal
        set(v) { principal = v; secundaria = null }
}

/** Pantallas que se abren encima del destino (con flecha «atrás»), como las rutas secundarias de Android. */
enum class Secundaria(val titulo: Int) {
    TRABAJOS(com.vozclara.app.R.string.destino_trabajos),
    PAPELERA(com.vozclara.app.R.string.destino_papelera),
    CHAT(com.vozclara.app.R.string.destino_chat),
    BUSQUEDA(com.vozclara.app.R.string.destino_busqueda),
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
fun ContenidoVentana(
    app: EstadoApp, inicial: DestinoEscritorio = DestinoEscritorio.INICIO, grabarAlAbrir: Boolean = false,
    seccionInicial: com.vozclara.app.ajustes.SeccionAjustes = com.vozclara.app.ajustes.SeccionAjustes.APARIENCIA,
    secundariaInicial: Secundaria? = null,
) {
    val ajustes by app.ajustes.collectAsState()
    val nav = remember { NavEscritorio(if (grabarAlAbrir) DestinoEscritorio.GRABAR else inicial).apply { secundaria = secundariaInicial } }
    androidx.activity.compose.BackHandler(enabled = nav.secundaria != null) { nav.secundaria = null }
    // Ctrl+Mayús+F: búsqueda global desde cualquier pantalla.
    com.vozclara.app.comun.ui.Atajos.Registrar(androidx.compose.ui.input.key.Key.F, mayus = true) { nav.secundaria = Secundaria.BUSQUEDA }
    // Sección de Ajustes abierta en el panel derecho (Transcribir › «Modelos» abre Modelos de voz…).
    var seccionAjustes by remember { mutableStateOf(seccionInicial) }
    var elegirAudio by remember { mutableStateOf(false) }
    if (grabarAlAbrir) LaunchedEffect(Unit) { app.empezarGrabacion() }
    // Bloqueo con el PIN de VozClara (Ajustes › Privacidad): al abrir (también con --grabar: la grabación sigue por
    // debajo, como en Android) y al volver a la ventana tras el tiempo elegido. Mientras está bloqueada, o aún no se
    // sabe (ajustes cargando), el contenido no se compone: ni diálogos, ni foco, ni teclas, ni arrastrar archivos.
    val global = remember { com.vozclara.escritorio.di.Inyector.obtener(com.vozclara.app.comun.EstadoGlobal::class.java) }
    val priv = global.ajustes.collectAsState().value?.privacidad
    var bloqueada by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(priv != null) { if (bloqueada == null && priv != null) bloqueada = priv.bloqueo }
    val enfocada = androidx.compose.ui.platform.LocalWindowInfo.current.isWindowFocused
    var fueraDesde by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(enfocada) {
        if (!enfocada) {
            // Un diálogo de archivos de VozClara (kdialog, zenity) no cuenta como estar fuera.
            if (com.vozclara.escritorio.sistema.SelectorArchivos.abiertos.get() == 0) fueraDesde = System.currentTimeMillis()
        } else fueraDesde?.let { desde ->
            fueraDesde = null
            if (priv != null && com.vozclara.app.comun.Bloqueo.debeBloquear(priv.bloqueo, priv.minutosBloqueo, System.currentTimeMillis() - desde)) bloqueada = true
        }
    }
    val tapada = bloqueada == true || bloqueada == null
    SideEffect { com.vozclara.escritorio.sistema.BloqueoEscritorio.bloqueada = tapada }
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
                nav.destino = DestinoEscritorio.GRABAR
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
    if (!tapada) Row(Modifier.fillMaxSize().dragAndDropTarget(shouldStartDragAndDrop = { !tapada }, target = destinoSoltar)) {
        NavigationRail(Modifier.fillMaxHeight()) {
            Spacer(Modifier.height(8.dp))
            DestinoEscritorio.entries.filter { it != DestinoEscritorio.AJUSTES }.forEach { d ->
                val sel = d == nav.destino
                val etiqueta = stringResource(d.etiqueta)
                // Grabando fuera de «Grabar»: punto rojo y cronómetro en su entrada de la barra lateral.
                val grabandoAqui = d == DestinoEscritorio.GRABAR && enCurso
                val descGrabando = stringResource(Res.string.esc_grabando_lateral)
                NavigationRailItem(
                    selected = sel, onClick = { nav.destino = d },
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
                selected = nav.destino == DestinoEscritorio.AJUSTES, onClick = { nav.destino = DestinoEscritorio.AJUSTES },
                icon = { Icon(Icons.Outlined.Settings, contentDescription = null) },
                label = { Text(stringResource(Res.string.destino_ajustes)) },
            )
            Spacer(Modifier.height(8.dp))
        }
        Scaffold(
            topBar = {
                val vmTrabajos: com.vozclara.app.trabajos.TrabajosViewModel = androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel()
                val activos by vmTrabajos.activos.collectAsState()
                val sec = nav.secundaria
                com.vozclara.app.comun.ui.BarraSuperior(
                    titulo = when {
                        sec != null -> androidx.compose.ui.res.stringResource(sec.titulo)
                        nav.destino == DestinoEscritorio.INICIO -> stringResource(Res.string.esc_titulo_ventana)
                        else -> stringResource(nav.destino.etiqueta)
                    },
                    modo = ajustes.modo,
                    mostrarAtras = sec != null,
                    alAtras = { nav.secundaria = null },
                    alLogo = { nav.destino = DestinoEscritorio.INICIO },
                    alBuscar = { nav.secundaria = Secundaria.BUSQUEDA },
                    alTrabajos = { nav.secundaria = Secundaria.TRABAJOS },
                    alCambiarModo = { m -> app.cambiarModo(m) },
                    alAjustes = { nav.destino = DestinoEscritorio.AJUSTES },
                    trabajosActivos = activos.size,
                )
            },
            bottomBar = {
                Column {
                    BarraLaboratorios(app)
                    MiniReproductor(app.reproductor) { id -> app.cambiarAudioActivo(id); nav.destino = DestinoEscritorio.TEXTO }
                }
            },
            snackbarHost = { SnackbarHost(snackbar) },
        ) { relleno ->
            Box(Modifier.padding(relleno).fillMaxSize()) {
                val grabarImportar = { nav.destino = DestinoEscritorio.GRABAR }
                val abrirElegir = { elegirAudio = true }
                if (elegirAudio) DialogoElegirAudio(app, onCerrar = { elegirAudio = false }) { app.cambiarAudioActivo(it.id); elegirAudio = false }
                val sec = nav.secundaria
                if (sec != null) when (sec) {
                    Secundaria.TRABAJOS -> com.vozclara.app.trabajos.PantallaTrabajos()
                    Secundaria.PAPELERA -> com.vozclara.app.gestion.PantallaPapelera()
                    Secundaria.CHAT -> com.vozclara.app.chat.PantallaChat(
                        abrirElegir, grabarImportar,
                        alTranscribir = { nav.destino = DestinoEscritorio.TRANSCRIBIR },
                        alAjustes = { seccionAjustes = com.vozclara.app.ajustes.SeccionAjustes.MODELOS_RESUMEN; nav.destino = DestinoEscritorio.AJUSTES },
                    )
                    Secundaria.BUSQUEDA -> com.vozclara.app.busqueda.PantallaBusqueda(alAbrir = { d ->
                        nav.destino = if (d == com.vozclara.app.busqueda.DestinoBusqueda.RESUMIR) DestinoEscritorio.RESUMIR else DestinoEscritorio.TEXTO
                    })
                } else when (nav.destino) {
                    DestinoEscritorio.INICIO -> PantallaInicioEscritorio(app) { nav.destino = it }
                    DestinoEscritorio.GRABAR -> PantallaCapturaEscritorio(app) { nav.destino = it }
                    DestinoEscritorio.AJUSTES -> PantallaAjustesEscritorio(
                        seccionAjustes, alSeccion = { seccionAjustes = it },
                        alTrabajos = { nav.secundaria = Secundaria.TRABAJOS }, alPapelera = { nav.secundaria = Secundaria.PAPELERA },
                    )
                    // Las pantallas de Android, tal cual (sus ViewModels los crea el Inyector).
                    DestinoEscritorio.TRATAR -> com.vozclara.app.tratamiento.PantallaTratamiento(abrirElegir, grabarImportar)
                    DestinoEscritorio.TRANSCRIBIR -> com.vozclara.app.transcripcion.PantallaTranscripcion(
                        abrirElegir, grabarImportar, alVerTexto = { nav.destino = DestinoEscritorio.TEXTO },
                        alAbrirModelos = { seccionAjustes = com.vozclara.app.ajustes.SeccionAjustes.MODELOS_VOZ; nav.destino = DestinoEscritorio.AJUSTES },
                    )
                    DestinoEscritorio.TEXTO -> com.vozclara.app.texto.PantallaTexto(
                        abrirElegir, grabarImportar, alTranscribir = { nav.destino = DestinoEscritorio.TRANSCRIBIR },
                        alPreguntar = { nav.secundaria = Secundaria.CHAT },
                    )
                    DestinoEscritorio.RESUMIR -> com.vozclara.app.resumen.PantallaResumen(
                        abrirElegir, grabarImportar,
                        alTranscribir = { nav.destino = DestinoEscritorio.TRANSCRIBIR },
                        alAjustesResumen = { seccionAjustes = com.vozclara.app.ajustes.SeccionAjustes.MODELOS_RESUMEN; nav.destino = DestinoEscritorio.AJUSTES },
                        alPreguntar = { nav.secundaria = Secundaria.CHAT },
                    )
                    DestinoEscritorio.GESTION -> com.vozclara.app.gestion.PantallaGestion(grabarImportar, alPapelera = { nav.secundaria = Secundaria.PAPELERA })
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
    if (!tapada) CompositionLocalProvider(LocalAvisos provides avisar) { AvisosGrabacion(app) { nav.destino = it } }
    CompositionLocalProvider(androidx.activity.compose.LocalActivity provides actividad) {
        if (bloqueada == true) com.vozclara.app.comun.PantallaBloqueo(alDesbloquear = { bloqueada = false }, alSalir = {})
    }
    com.vozclara.escritorio.sistema.BloqueoEscritorio.peticion.collectAsState().value?.let { DialogoPin(it) }
    // Base de datos de otra versión apartada al abrir (BaseDatosEscritorio): se avisa una vez, con su nombre.
    val apartada = com.vozclara.escritorio.datos.BaseDatosEscritorio.apartada
    val textoApartada = apartada?.let { stringResource(Res.string.esc_bd_incompatible, it.name) }
    LaunchedEffect(textoApartada) { if (textoApartada != null) avisar(textoApartada) }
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
private fun PantallaInicioEscritorio(app: EstadoApp, alIr: (DestinoEscritorio) -> Unit) {
    val ajustes by app.ajustes.collectAsState()
    val avisos = LocalAvisos.current
    // «Hacerlo todo» sobre el último audio (como en Android).
    val recientes by remember { app.bd.audioDao().observarRecientes(1) }.collectAsState(emptyList())
    val sinAudio = stringResource(Res.string.inicio_hacerlo_todo_sin_audio)
    val enMarcha = stringResource(Res.string.inicio_hacerlo_todo_en_marcha)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(stringResource(Res.string.inicio_saludo), style = MaterialTheme.typography.headlineMedium,
            modifier = Modifier.semantics { heading() })
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            ExtendedFloatingActionButton(
                onClick = {
                    alIr(DestinoEscritorio.GRABAR)
                    if (!app.grabador.grabando()) app.empezarGrabacion()
                },
                icon = { Icon(Icons.Rounded.Mic, null) }, text = { Text(stringResource(Res.string.inicio_grabar_ahora)) },
            )
            OutlinedButton(onClick = {
                val ultimo = recientes.firstOrNull()
                if (ultimo == null) avisos(sinAudio) else { app.hacerloTodo(ultimo.id); avisos(enMarcha.format(ultimo.nombre)) }
            }, modifier = Modifier.heightIn(min = 56.dp)) {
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

/**
 * Laboratorios en marcha, en cualquier pantalla (en Android van en la notificación con «Cancelar»): nombre, paso,
 * progreso y «Parar».
 */
@Composable
private fun BarraLaboratorios(app: EstadoApp) {
    val labs by app.laboratorios.collectAsState()
    if (labs.isEmpty()) return
    androidx.compose.material3.Surface(tonalElevation = 3.dp) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
            labs.values.forEach { l ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Science, null, modifier = Modifier.padding(end = 12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(if (l.paso.isBlank()) l.titulo else "${l.titulo} · ${l.paso}", style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        androidx.compose.material3.LinearProgressIndicator(progress = { l.progreso.coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
                    }
                    androidx.compose.material3.TextButton(onClick = l.parar, modifier = Modifier.padding(start = 8.dp)) {
                        Text(stringResource(Res.string.esc_parar_laboratorio))
                    }
                }
            }
        }
    }
}
