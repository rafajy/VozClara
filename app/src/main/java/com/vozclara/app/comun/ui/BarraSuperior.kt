package com.vozclara.app.comun.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.HourglassEmpty
import androidx.compose.material.icons.rounded.HourglassTop
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MediumTopAppBar
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vozclara.app.R
import com.vozclara.app.comun.ModoUso

@androidx.annotation.StringRes
fun ModoUso.nombreRes(): Int = when (this) {
    ModoUso.SIMPLE -> R.string.modo_simple
    ModoUso.MEDIO -> R.string.modo_medio
    ModoUso.AVANZADO -> R.string.modo_avanzado
}

@androidx.annotation.StringRes
fun ModoUso.descripcionRes(): Int = when (this) {
    ModoUso.SIMPLE -> R.string.modo_simple_desc
    ModoUso.MEDIO -> R.string.modo_medio_desc
    ModoUso.AVANZADO -> R.string.modo_avanzado_desc
}

/**
 * Barra superior común: logo (→ Inicio), título, búsqueda, trabajos, selector de modo y ajustes.
 * En Medio y Avanzado muestra bajo el título un chip discreto con el modo actual.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BarraSuperior(
    titulo: String,
    modo: ModoUso,
    mostrarAtras: Boolean,
    alAtras: () -> Unit,
    alLogo: () -> Unit,
    alBuscar: () -> Unit,
    alTrabajos: () -> Unit,
    alCambiarModo: (ModoUso) -> Unit,
    alAjustes: () -> Unit,
    scrollBehavior: TopAppBarScrollBehavior? = null,
    /** Trabajos en cola o en curso (indicador ⏳ con número). */
    trabajosActivos: Int = 0,
) {
    var menuModo by remember { mutableStateOf(false) }
    val iconoNavegacion: @Composable () -> Unit = {
        Row {
            if (mostrarAtras) {
                IconButton(onClick = alAtras) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = stringResource(R.string.cd_atras))
                }
            }
            IconButton(onClick = alLogo) {
                Icon(
                    painterResource(R.drawable.ic_logo),
                    contentDescription = stringResource(R.string.cd_logo_inicio),
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
    val acciones: @Composable RowScope.() -> Unit = {
        AccionesBarra(modo, menuModo, { menuModo = it }, alBuscar, alTrabajos, alCambiarModo, alAjustes, trabajosActivos)
    }
    if (mostrarAtras) {
        // Pantallas secundarias: flecha + logo + 4 acciones no dejan sitio al título en una fila,
        // así que el título y el chip de modo van en una segunda fila (barra mediana).
        // Corrección 10: más baja (96 dp en vez de 112; plegada, 56 en vez de 64). Con 88 la fila del título quedaba
        // justa con letra grande del sistema.
        MediumTopAppBar(
            scrollBehavior = scrollBehavior,
            collapsedHeight = 56.dp,
            expandedHeight = 96.dp,
            colors = TopAppBarDefaults.topAppBarColors(scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer),
            navigationIcon = iconoNavegacion,
            title = { LimitarEscalaTexto(ESCALA_MAX_BARRA) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        titulo,
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (modo != ModoUso.SIMPLE) {
                        Spacer(Modifier.width(8.dp))
                        ChipModo(modo)
                    }
                }
            } },
            actions = acciones,
        )
    } else {
        // Corrección 10: en Simple (sin chip de modo), 56 dp en vez de 64. En Medio y Avanzado el chip va debajo del
        // título y se queda en 64: a su lado (prueba de c26) no dejaba sitio al título («…» entre el logo y 4 acciones).
        TopAppBar(
            scrollBehavior = scrollBehavior,
            expandedHeight = if (modo == ModoUso.SIMPLE) 56.dp else TopAppBarDefaults.TopAppBarExpandedHeight,
            colors = TopAppBarDefaults.topAppBarColors(scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer),
            navigationIcon = iconoNavegacion,
            title = { LimitarEscalaTexto(ESCALA_MAX_BARRA) {
                Column {
                    Text(titulo, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (modo != ModoUso.SIMPLE) ChipModo(modo)
                }
            } },
            actions = acciones,
        )
    }
}

/**
 * Fase 15 (letra al 200 %): la barra superior tiene alto fijo y 4 acciones; su título crece como mucho hasta
 * [max] (el contenido de la pantalla sí llega al 200 %). Así no se corta en «Trans…» ni «Modo Ava».
 */
@Composable
fun LimitarEscalaTexto(max: Float, contenido: @Composable () -> Unit) {
    val d = androidx.compose.ui.platform.LocalDensity.current
    if (d.fontScale <= max) contenido()
    else androidx.compose.runtime.CompositionLocalProvider(
        androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(d.density, max),
        content = contenido,
    )
}

/** Tope de la escala de letra en las barras (superior e inferior). */
const val ESCALA_MAX_BARRA = 1.15f

/** Chip discreto con el modo actual (solo Medio y Avanzado). */
@Composable
private fun ChipModo(modo: ModoUso) {
    Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.secondaryContainer) {
        Text(
            stringResource(R.string.chip_modo, stringResource(modo.nombreRes())),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
}

@Composable
private fun RowScope.AccionesBarra(
    modo: ModoUso,
    menuModo: Boolean,
    cambiarMenu: (Boolean) -> Unit,
    alBuscar: () -> Unit,
    alTrabajos: () -> Unit,
    alCambiarModo: (ModoUso) -> Unit,
    alAjustes: () -> Unit,
    trabajosActivos: Int,
) {
    ConAyuda(stringResource(R.string.cd_buscar)) { IconButton(onClick = alBuscar) {
        Icon(Icons.Rounded.Search, contentDescription = stringResource(R.string.cd_buscar))
    } }
    val descripcion = if (trabajosActivos == 0) stringResource(R.string.cd_trabajos)
    else androidx.compose.ui.res.pluralStringResource(R.plurals.cd_trabajos_activos, trabajosActivos, trabajosActivos)
    ConAyuda(descripcion) { IconButton(onClick = alTrabajos) {
        androidx.compose.material3.BadgedBox(badge = {
            if (trabajosActivos > 0) androidx.compose.material3.Badge { Text(trabajosActivos.toString()) }
        }) {
            Icon(
                if (trabajosActivos > 0) Icons.Rounded.HourglassTop else Icons.Rounded.HourglassEmpty,
                contentDescription = descripcion,
            )
        }
    } }
    ConAyuda(stringResource(R.string.cd_modo, stringResource(modo.nombreRes()))) { IconButton(onClick = { cambiarMenu(true) }) {
        Icon(
            Icons.Rounded.Tune,
            contentDescription = stringResource(R.string.cd_modo, stringResource(modo.nombreRes())),
        )
        MenuModo(
            abierto = menuModo,
            modoActual = modo,
            alCerrar = { cambiarMenu(false) },
            alElegir = { cambiarMenu(false); alCambiarModo(it) },
        )
    } }
    ConAyuda(stringResource(R.string.cd_ajustes)) { IconButton(onClick = alAjustes) {
        Icon(Icons.Rounded.Settings, contentDescription = stringResource(R.string.cd_ajustes))
    } }
}

@Composable
private fun MenuModo(abierto: Boolean, modoActual: ModoUso, alCerrar: () -> Unit, alElegir: (ModoUso) -> Unit) {
    DropdownMenu(expanded = abierto, onDismissRequest = alCerrar, modifier = Modifier.selectableGroup()) {
        Text(
            stringResource(R.string.modo_menu_titulo),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
        ModoUso.entries.forEach { m ->
            DropdownMenuItem(
                modifier = Modifier.semantics { selected = m == modoActual; role = Role.RadioButton },
                leadingIcon = { RadioButton(selected = m == modoActual, onClick = null) },
                text = {
                    Column(Modifier.padding(vertical = 4.dp)) {
                        Text(stringResource(m.nombreRes()), style = MaterialTheme.typography.bodyLarge)
                        Text(
                            stringResource(m.descripcionRes()),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                onClick = { alElegir(m) },
            )
        }
        Spacer(Modifier.width(280.dp))
    }
}
