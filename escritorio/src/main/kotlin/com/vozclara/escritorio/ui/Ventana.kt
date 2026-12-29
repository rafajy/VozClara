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
import androidx.compose.ui.Alignment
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

/** Ventana principal: barra lateral (en el PC hay sitio a lo ancho), barra superior y el destino actual. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ContenidoVentana(app: EstadoApp, inicial: DestinoEscritorio = DestinoEscritorio.INICIO) {
    val ajustes by app.ajustes.collectAsState()
    var destino by remember { mutableStateOf(inicial) }
    Row(Modifier.fillMaxSize()) {
        NavigationRail(Modifier.fillMaxHeight()) {
            Spacer(Modifier.height(8.dp))
            DestinoEscritorio.entries.filter { it != DestinoEscritorio.AJUSTES }.forEach { d ->
                val sel = d == destino
                val etiqueta = stringResource(d.etiqueta)
                NavigationRailItem(
                    selected = sel, onClick = { destino = d },
                    icon = { Icon(if (sel) d.iconoSel else d.icono, contentDescription = null) },
                    label = { Text(etiqueta) },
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
        ) { relleno ->
            Box(Modifier.padding(relleno).fillMaxSize()) {
                when (destino) {
                    DestinoEscritorio.INICIO -> PantallaInicioEscritorio { destino = it }
                    DestinoEscritorio.AJUSTES -> PantallaAjustesEscritorio(app)
                    else -> Proximamente(destino)
                }
            }
        }
    }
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
private fun PantallaInicioEscritorio(alIr: (DestinoEscritorio) -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(stringResource(Res.string.inicio_saludo), style = MaterialTheme.typography.headlineMedium,
            modifier = Modifier.semantics { heading() })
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
