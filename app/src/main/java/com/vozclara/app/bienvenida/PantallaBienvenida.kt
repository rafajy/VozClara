package com.vozclara.app.bienvenida

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.vozclara.app.R
import com.vozclara.app.comun.ModoUso
import com.vozclara.app.comun.ui.Ilustracion
import com.vozclara.app.comun.ui.descripcionRes
import com.vozclara.app.comun.ui.nombreRes
import kotlinx.coroutines.launch

private const val PAGINAS = 3

/** Bienvenida de primer arranque: 3 pantallas deslizables (qué hace, privacidad, elegir modo). */
@Composable
fun PantallaBienvenida(modoInicial: ModoUso, alTerminar: (ModoUso) -> Unit) {
    val estado = rememberPagerState { PAGINAS }
    val ambito = rememberCoroutineScope()
    var modo by rememberSaveable { mutableStateOf(modoInicial) }

    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface)
            .safeDrawingPadding(),
    ) {
        Row(Modifier.fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.End) {
            if (estado.currentPage < PAGINAS - 1) {
                TextButton(onClick = { ambito.launch { estado.animateScrollToPage(PAGINAS - 1) } }) {
                    Text(stringResource(R.string.bienvenida_saltar))
                }
            } else {
                Spacer(Modifier.height(48.dp))
            }
        }
        HorizontalPager(state = estado, modifier = Modifier.weight(1f)) { pagina ->
            when (pagina) {
                0 -> Pagina(ImageVector.vectorResource(R.drawable.ic_logo), R.string.bienvenida_1_titulo, R.string.bienvenida_1_texto)
                1 -> Pagina(Icons.Rounded.Lock, R.string.bienvenida_2_titulo, R.string.bienvenida_2_texto)
                else -> PaginaModo(modo) { modo = it }
            }
        }
        val descPagina = stringResource(R.string.cd_pagina, estado.currentPage + 1, PAGINAS)
        Row(
            Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                Modifier
                    .weight(1f)
                    .semantics { contentDescription = descPagina },
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                repeat(PAGINAS) { i ->
                    Box(
                        Modifier
                            .size(if (i == estado.currentPage) 12.dp else 8.dp)
                            .background(
                                if (i == estado.currentPage) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                                CircleShape,
                            ),
                    )
                }
            }
            val ultima = estado.currentPage == PAGINAS - 1
            Button(
                onClick = {
                    if (ultima) alTerminar(modo) else ambito.launch { estado.animateScrollToPage(estado.currentPage + 1) }
                },
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(stringResource(if (ultima) R.string.bienvenida_empezar else R.string.bienvenida_siguiente))
            }
        }
    }
}

@Composable
private fun Pagina(icono: ImageVector, titulo: Int, texto: Int) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Ilustracion(icono)
        Spacer(Modifier.height(32.dp))
        Text(
            stringResource(titulo),
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() },
        )
        Spacer(Modifier.height(12.dp))
        Text(
            stringResource(texto),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun PaginaModo(modo: ModoUso, alElegir: (ModoUso) -> Unit) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(Icons.Rounded.Tune, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(48.dp))
        Spacer(Modifier.height(16.dp))
        Text(
            stringResource(R.string.bienvenida_3_titulo),
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() },
        )
        Spacer(Modifier.height(8.dp))
        Text(
            stringResource(R.string.bienvenida_3_texto),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(16.dp))
        Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            ModoUso.entries.forEach { m ->
                val elegido = m == modo
                Card(
                    shape = MaterialTheme.shapes.medium,
                    colors = CardDefaults.cardColors(
                        containerColor = if (elegido) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.medium)
                        .selectable(selected = elegido, role = Role.RadioButton) { alElegir(m) },
                ) {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = elegido, onClick = null)
                        Spacer(Modifier.size(12.dp))
                        Column {
                            Text(stringResource(m.nombreRes()), style = MaterialTheme.typography.titleMedium)
                            Text(stringResource(m.descripcionRes()), style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        }
    }
}
