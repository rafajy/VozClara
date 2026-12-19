package com.vozclara.app

import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.rounded.Home
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ShortNavigationBar
import androidx.compose.material3.ShortNavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.navigation.NavDestination
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import com.vozclara.app.reproductor.MiniReproductor
import com.vozclara.app.reproductor.ReproductorViewModel
import com.vozclara.app.ajustes.PantallaAjustes
import com.vozclara.app.ajustes.PantallaSeccionAjustes
import com.vozclara.app.ajustes.SeccionAjustes
import com.vozclara.app.busqueda.PantallaBusqueda
import com.vozclara.app.captura.PantallaCaptura
import com.vozclara.app.comun.ModoUso
import com.vozclara.app.comun.Peticion
import com.vozclara.app.comun.ui.Avisos
import com.vozclara.app.comun.ui.BarraSuperior
import com.vozclara.app.comun.ui.LocalAvisos
import com.vozclara.app.comun.ui.nombreRes
import com.vozclara.app.gestion.PantallaGestion
import com.vozclara.app.gestion.PantallaPapelera
import com.vozclara.app.inicio.PantallaInicio
import com.vozclara.app.resumen.PantallaResumen
import com.vozclara.app.texto.PantallaTexto
import com.vozclara.app.trabajos.PantallaTrabajos
import com.vozclara.app.transcripcion.PantallaTranscripcion
import com.vozclara.app.tratamiento.PantallaTratamiento
import kotlinx.coroutines.launch

/**
 * Navega a uno de los 6 destinos principales conservando el estado de cada uno (pila con Inicio en la base).
 * Antes quita las subpantallas abiertas encima (Ajustes y sus secciones, Búsqueda, Trabajos, Papelera): si no, quedaban
 * guardadas en la pila del destino y al volver a él se restauraban (la barra inferior «no respondía» desde Laboratorio).
 */
fun NavHostController.irADestino(ruta: Any) {
    while (previousBackStackEntry != null && currentBackStackEntry?.destination?.let { esPrincipal(it) } == false) {
        if (!popBackStack()) break
    }
    navigate(ruta) {
        popUpTo(graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

fun NavHostController.irAInicio() {
    navigate(RutaInicio) {
        popUpTo(graph.findStartDestination().id) { inclusive = false }
        launchSingleTop = true
    }
}

private fun NavDestination?.es(ruta: Any): Boolean = this?.hierarchy?.any { it.hasRoute(ruta::class) } == true

private fun esPrincipal(d: NavDestination): Boolean = d.es(RutaInicio) || Destino.entries.any { d.es(it.ruta) }

/** Esqueleto de la app: barra superior, contenido (NavHost), avisos y barra inferior de 6 destinos. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppVozClara(
    modo: ModoUso,
    alCambiarModo: (ModoUso) -> Unit,
    peticion: Peticion? = null,
    alPeticionHecha: () -> Unit = {},
    reproductor: ReproductorViewModel = hiltViewModel(),
) {
    val nav = rememberNavController()
    val vmTrabajos: com.vozclara.app.trabajos.TrabajosViewModel = hiltViewModel()
    val trabajosActivos by vmTrabajos.activos.collectAsStateWithLifecycle()
    LaunchedEffect(peticion) {
        when (peticion) {
            null -> Unit
            Peticion.ABRIR_TEXTO -> { nav.irADestino(RutaTexto); alPeticionHecha() }
            Peticion.ABRIR_TRANSCRIBIR -> { nav.irADestino(RutaTranscripcion); alPeticionHecha() }
            Peticion.ABRIR_TRATAR -> { nav.irADestino(RutaTratamiento); alPeticionHecha() }
            Peticion.ABRIR_RESUMIR -> { nav.irADestino(RutaResumen); alPeticionHecha() }
            else -> { nav.irADestino(RutaCaptura); alPeticionHecha() }
        }
    }
    val entrada by nav.currentBackStackEntryAsState()
    val destino = entrada?.destination
    val snackbar = remember { SnackbarHostState() }
    val ambito = rememberCoroutineScope()
    val accesibilidad = LocalContext.current.getSystemService(android.view.accessibility.AccessibilityManager::class.java)
    val avisos = remember {
        Avisos { t, accion, alAccion ->
            ambito.launch {
                snackbar.currentSnackbarData?.dismiss()
                // Con TalkBack, un aviso con acción («Deshacer») no desaparece solo: da tiempo a llegar al botón.
                val duracion = when {
                    accion == null -> SnackbarDuration.Short
                    accesibilidad?.isTouchExplorationEnabled == true -> SnackbarDuration.Indefinite
                    else -> SnackbarDuration.Long
                }
                val r = snackbar.showSnackbar(t, actionLabel = accion, withDismissAction = duracion == SnackbarDuration.Indefinite, duration = duracion)
                if (r == SnackbarResult.ActionPerformed) alAccion?.invoke()
            }
        }
    }
    val recursos = LocalResources.current
    LaunchedEffect(reproductor) {
        reproductor.control.errores.collect { avisos.mostrar(recursos.getString(R.string.aviso_no_se_puede_reproducir)) }
    }

    val seccion = entrada?.takeIf { destino.es(RutaAjustesSeccion("")) }?.toRoute<RutaAjustesSeccion>()?.seccion
    val titulo = when {
        destino.es(RutaInicio) -> stringResource(R.string.app_name)
        destino.es(RutaAjustes) -> stringResource(R.string.destino_ajustes)
        seccion != null -> stringResource(SeccionAjustes.desde(seccion).titulo)
        destino.es(RutaBusqueda) -> stringResource(R.string.destino_busqueda)
        destino.es(RutaChat) -> stringResource(R.string.destino_chat)
        destino.es(RutaTrabajos) -> stringResource(R.string.destino_trabajos)
        destino.es(RutaPapelera) -> stringResource(R.string.destino_papelera)
        else -> Destino.entries.firstOrNull { destino.es(it.ruta) }?.let { stringResource(it.titulo) }.orEmpty()
    }
    val principal = destino?.let { esPrincipal(it) } ?: true

    CompositionLocalProvider(LocalAvisos provides avisos) {
        Scaffold(
            topBar = {
                BarraSuperior(
                    titulo = titulo,
                    modo = modo,
                    mostrarAtras = !principal,
                    alAtras = { nav.popBackStack() },
                    alLogo = { nav.irAInicio() },
                    alBuscar = { nav.navigate(RutaBusqueda) { launchSingleTop = true } },
                    alTrabajos = { nav.navigate(RutaTrabajos) { launchSingleTop = true } },
                    alCambiarModo = { m ->
                        alCambiarModo(m)
                        avisos.mostrar(recursos.getString(R.string.modo_cambiado, recursos.getString(m.nombreRes())))
                    },
                    alAjustes = { nav.navigate(RutaAjustes) { launchSingleTop = true } },
                    trabajosActivos = trabajosActivos.size,
                )
            },
            bottomBar = {
                // El mini‑reproductor va encima de la barra inferior: el contenido recibe su altura como relleno.
                Column {
                    MiniReproductor(reproductor.control) { id ->
                        reproductor.activar(id)
                        nav.irADestino(RutaTexto)
                    }
                    // Corrección 10: barra corta (64 dp en vez de 80) y la casita (Inicio) delante de los 6 destinos.
                    // La etiqueta solo se ve en el seleccionado (como antes): 7 huecos de ≈58 dp no dan para todas.
                    @Composable
                    fun Elemento(seleccionado: Boolean, iconoSel: androidx.compose.ui.graphics.vector.ImageVector,
                                 icono: androidx.compose.ui.graphics.vector.ImageVector, etiqueta: String, alPulsar: () -> Unit) {
                        ShortNavigationBarItem(
                            selected = seleccionado,
                            onClick = alPulsar,
                            icon = {
                                // Seleccionado: la etiqueta visible ya lo nombra (evita doble lectura en TalkBack).
                                Icon(if (seleccionado) iconoSel else icono, contentDescription = if (seleccionado) null else etiqueta)
                            },
                            label = if (seleccionado) {
                                {
                                    com.vozclara.app.comun.ui.LimitarEscalaTexto(1f) {
                                        Text(etiqueta, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                                    }
                                }
                            } else null,
                        )
                    }
                    ShortNavigationBar {
                        Elemento(
                            destino.es(RutaInicio), androidx.compose.material.icons.Icons.Rounded.Home, androidx.compose.material.icons.Icons.Outlined.Home,
                            stringResource(R.string.destino_inicio),
                        ) { nav.irAInicio() }
                        Destino.entries.forEach { d ->
                            Elemento(destino.es(d.ruta), d.iconoSeleccionado, d.icono, stringResource(d.etiqueta)) { nav.irADestino(d.ruta) }
                        }
                    }
                }
            },
            snackbarHost = { SnackbarHost(snackbar) },
        ) { relleno ->
            val elegirAudio = { nav.irADestino(RutaGestion) }
            val grabarImportar = { nav.irADestino(RutaCaptura) }
            val sinAnim = com.vozclara.app.comun.tema.LocalApariencia.current.reducirAnimaciones
            NavHost(
                navController = nav,
                startDestination = RutaInicio,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(relleno)
                    .consumeWindowInsets(relleno),
                enterTransition = { if (sinAnim) EnterTransition.None else fadeIn(tween(220)) + slideInHorizontally(tween(220)) { it / 10 } },
                exitTransition = { if (sinAnim) ExitTransition.None else fadeOut(tween(120)) },
                popEnterTransition = { if (sinAnim) EnterTransition.None else fadeIn(tween(220)) + slideInHorizontally(tween(220)) { -it / 10 } },
                popExitTransition = { if (sinAnim) ExitTransition.None else fadeOut(tween(120)) },
            ) {
                composable<RutaInicio> { PantallaInicio(alIrA = { nav.irADestino(it.ruta) }) }
                composable<RutaCaptura> { PantallaCaptura(alIrA = { nav.irADestino(it.ruta) }) }
                composable<RutaTratamiento> { PantallaTratamiento(elegirAudio, grabarImportar) }
                composable<RutaTranscripcion> {
                    PantallaTranscripcion(elegirAudio, grabarImportar, alVerTexto = { nav.irADestino(RutaTexto) },
                        alAbrirModelos = { nav.navigate(RutaAjustesSeccion(SeccionAjustes.MODELOS_VOZ.name)) { launchSingleTop = true } })
                }
                composable<RutaTexto> {
                    PantallaTexto(elegirAudio, grabarImportar, alTranscribir = { nav.irADestino(RutaTranscripcion) },
                        alPreguntar = { nav.navigate(RutaChat) { launchSingleTop = true } })
                }
                composable<RutaResumen> {
                    PantallaResumen(
                        elegirAudio, grabarImportar,
                        alTranscribir = { nav.irADestino(RutaTranscripcion) },
                        alAjustesResumen = { nav.navigate(RutaAjustesSeccion(SeccionAjustes.MODELOS_RESUMEN.name)) { launchSingleTop = true } },
                        alPreguntar = { nav.navigate(RutaChat) { launchSingleTop = true } },
                    )
                }
                composable<RutaChat> {
                    com.vozclara.app.chat.PantallaChat(
                        elegirAudio, grabarImportar,
                        alTranscribir = { nav.irADestino(RutaTranscripcion) },
                        alAjustes = { nav.navigate(RutaAjustesSeccion(SeccionAjustes.MODELOS_RESUMEN.name)) { launchSingleTop = true } },
                    )
                }
                composable<RutaGestion> { PantallaGestion(grabarImportar, alPapelera = { nav.navigate(RutaPapelera) { launchSingleTop = true } }) }
                composable<RutaPapelera> { PantallaPapelera() }
                composable<RutaAjustes> { PantallaAjustes(alAbrir = { nav.navigate(RutaAjustesSeccion(it.name)) }) }
                composable<RutaAjustesSeccion> { e ->
                    PantallaSeccionAjustes(
                        SeccionAjustes.desde(e.toRoute<RutaAjustesSeccion>().seccion),
                        alTrabajos = { nav.navigate(RutaTrabajos) { launchSingleTop = true } },
                        alPapelera = { nav.navigate(RutaPapelera) { launchSingleTop = true } },
                        alSeccion = { s -> nav.navigate(RutaAjustesSeccion(s.name)) },
                    )
                }
                composable<RutaBusqueda> {
                    PantallaBusqueda(alAbrir = { d ->
                        nav.irADestino(if (d == com.vozclara.app.busqueda.DestinoBusqueda.RESUMIR) RutaResumen else RutaTexto)
                    })
                }
                composable<RutaTrabajos> { PantallaTrabajos() }
            }
        }
    }
}
