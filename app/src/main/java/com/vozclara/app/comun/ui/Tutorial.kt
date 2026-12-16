package com.vozclara.app.comun.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Article
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Summarize
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.vozclara.app.R
import kotlinx.coroutines.launch

private class PaginaTutorial(val icono: ImageVector, val titulo: Int, val texto: Int)

private val paginasTutorial = listOf(
    PaginaTutorial(Icons.Rounded.Mic, R.string.tutorial_1_titulo, R.string.tutorial_1_texto),
    PaginaTutorial(Icons.Rounded.AutoAwesome, R.string.tutorial_2_titulo, R.string.tutorial_2_texto),
    PaginaTutorial(Icons.AutoMirrored.Rounded.Article, R.string.tutorial_3_titulo, R.string.tutorial_3_texto),
    PaginaTutorial(Icons.Rounded.Summarize, R.string.tutorial_4_titulo, R.string.tutorial_4_texto),
    PaginaTutorial(Icons.Rounded.LibraryMusic, R.string.tutorial_5_titulo, R.string.tutorial_5_texto),
    PaginaTutorial(Icons.Rounded.Tune, R.string.tutorial_6_titulo, R.string.tutorial_6_texto),
)

/** Tutorial breve (6 pantallas deslizables): desde Inicio la primera vez y desde Ajustes › Diagnóstico y recursos. */
@Composable
fun DialogoTutorial(alCerrar: () -> Unit) {
    Dialog(onDismissRequest = alCerrar, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val n = paginasTutorial.size
        val estado = rememberPagerState { n }
        val ambito = rememberCoroutineScope()
        Column(
            Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.surface)
                .safeDrawingPadding(),
        ) {
            Row(Modifier.fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = alCerrar, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.bienvenida_saltar)) }
            }
            HorizontalPager(state = estado, modifier = Modifier.weight(1f)) { i ->
                val p = paginasTutorial[i]
                Column(
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Box(
                        Modifier
                            .size(112.dp)
                            .background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(p.icono, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(56.dp))
                    }
                    Spacer(Modifier.padding(12.dp))
                    Text(
                        stringResource(p.titulo), style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center,
                        modifier = Modifier.semantics { heading() },
                    )
                    Spacer(Modifier.padding(6.dp))
                    Text(stringResource(p.texto), style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
                }
            }
            val descPagina = stringResource(R.string.cd_pagina, estado.currentPage + 1, n)
            Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(
                    Modifier
                        .weight(1f)
                        .semantics { contentDescription = descPagina },
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    repeat(n) { i ->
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
                if (estado.currentPage > 0) {
                    TextButton(
                        onClick = { ambito.launch { estado.animateScrollToPage(estado.currentPage - 1) } },
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) { Text(stringResource(R.string.tutorial_anterior)) }
                }
                val ultima = estado.currentPage == n - 1
                Button(
                    onClick = { if (ultima) alCerrar() else ambito.launch { estado.animateScrollToPage(estado.currentPage + 1) } },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text(stringResource(if (ultima) R.string.tutorial_terminar else R.string.bienvenida_siguiente)) }
            }
        }
    }
}

private val seccionesGuia = listOf(
    R.string.guia_1_titulo to R.string.guia_1_texto,
    R.string.guia_2_titulo to R.string.guia_2_texto,
    R.string.guia_3_titulo to R.string.guia_3_texto,
    R.string.guia_4_titulo to R.string.guia_4_texto,
    R.string.guia_5_titulo to R.string.guia_5_texto,
    R.string.guia_6_titulo to R.string.guia_6_texto,
    R.string.guia_7_titulo to R.string.guia_7_texto,
    R.string.guia_8_titulo to R.string.guia_8_texto,
    R.string.guia_9_titulo to R.string.guia_9_texto,
    R.string.guia_10_titulo to R.string.guia_10_texto,
    R.string.guia_11_titulo to R.string.guia_11_texto,
)

/** Guía de uso por apartados plegables (pantalla completa). */
@Composable
fun DialogoGuia(alCerrar: () -> Unit, alVerTutorial: () -> Unit) {
    Dialog(onDismissRequest = alCerrar, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        var abierta by rememberSaveable { mutableIntStateOf(0) }
        Column(
            Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.surface)
                .safeDrawingPadding(),
        ) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.diag_guia), style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.weight(1f).semantics { heading() },
                )
                IconButton(onClick = alCerrar) { Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.cerrar)) }
            }
            LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    TextButton(onClick = alVerTutorial, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.tutorial_ver)) }
                }
                itemsIndexed(seccionesGuia) { i, (titulo, texto) ->
                    val expandida = abierta == i
                    val estadoDesc = stringResource(if (expandida) R.string.cd_desplegado else R.string.cd_plegado)
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable(role = Role.Button) { abierta = if (expandida) -1 else i }
                                .heightIn(min = 56.dp)
                                .padding(horizontal = 16.dp)
                                .semantics { stateDescription = estadoDesc },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(stringResource(titulo), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f).semantics { heading() })
                            Icon(if (expandida) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, contentDescription = null)
                        }
                        AnimatedVisibility(expandida) {
                            Text(
                                stringResource(texto), style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}
