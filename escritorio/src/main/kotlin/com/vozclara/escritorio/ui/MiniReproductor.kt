package com.vozclara.escritorio.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vozclara.app.comun.Formato
import com.vozclara.escritorio.recursos.*
import com.vozclara.escritorio.reproductor.ReproductorEscritorio
import org.jetbrains.compose.resources.stringResource

/** Mini-reproductor (dos filas, igual en los tres modos): nombre, insignia y tiempo; −10 s, pausa, +10 s, velocidad y ✕. */
@Composable
fun MiniReproductor(reproductor: ReproductorEscritorio, alAbrirTexto: (Long) -> Unit) {
    val e by reproductor.estado.collectAsState()
    AnimatedVisibility(e.visible, enter = slideInVertically { it }, exit = slideOutVertically { it }) {
        Surface(tonalElevation = 3.dp, shadowElevation = 4.dp) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { e.audioId?.let(alAbrirTexto) }, modifier = Modifier.weight(1f)) {
                        Text(e.nombre, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth())
                    }
                    AssistChip(onClick = {}, label = { Text(stringResource(if (e.tratado) Res.string.insignia_tratado else Res.string.insignia_original)) })
                    Spacer(Modifier.width(12.dp))
                    Text(stringResource(Res.string.mini_tiempo, Formato.duracion(e.posicionMs), Formato.duracion(e.duracionMs)),
                        style = MaterialTheme.typography.labelLarge)
                }
                var arrastrando by remember { mutableStateOf<Float?>(null) }
                val total = e.duracionMs.coerceAtLeast(1)
                val descProgreso = stringResource(Res.string.cd_mini_progreso)
                Slider(
                    value = arrastrando ?: (e.posicionMs.toFloat() / total),
                    onValueChange = { arrastrando = it },
                    onValueChangeFinished = { arrastrando?.let { reproductor.buscar((it * total).toLong()) }; arrastrando = null },
                    modifier = Modifier.fillMaxWidth().semantics { contentDescription = descProgreso },
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center, modifier = Modifier.fillMaxWidth()) {
                    com.vozclara.app.comun.ui.ConAyuda(stringResource(Res.string.cd_mini_atras10)) { IconButton(onClick = { reproductor.saltar(-10_000) }) { Icon(Icons.Rounded.Replay10, stringResource(Res.string.cd_mini_atras10)) } }
                    FilledIconButton(onClick = { reproductor.alternar() }) {
                        if (e.reproduciendo) Icon(Icons.Rounded.Pause, stringResource(Res.string.cd_mini_pausar))
                        else Icon(Icons.Rounded.PlayArrow, stringResource(Res.string.cd_mini_continuar))
                    }
                    com.vozclara.app.comun.ui.ConAyuda(stringResource(Res.string.cd_mini_adelante10)) { IconButton(onClick = { reproductor.saltar(10_000) }) { Icon(Icons.Rounded.Forward10, stringResource(Res.string.cd_mini_adelante10)) } }
                    var menu by remember { mutableStateOf(false) }
                    val valor = stringResource(Res.string.mini_velocidad_valor, Formato.decimal(e.velocidad.toDouble(), if (e.velocidad * 4 % 2 == 0f) 1 else 2))
                    val descVel = stringResource(Res.string.cd_mini_velocidad, valor)
                    Box {
                        TextButton(onClick = { menu = true }, modifier = Modifier.semantics { contentDescription = descVel }) { Text(valor) }
                        DropdownMenu(menu, onDismissRequest = { menu = false }) {
                            ReproductorEscritorio.VELOCIDADES.forEach { v ->
                                DropdownMenuItem(
                                    text = { Text(stringResource(Res.string.mini_velocidad_valor, Formato.decimal(v.toDouble(), if (v * 4 % 2 == 0f) 1 else 2))) },
                                    onClick = { menu = false; reproductor.cambiarVelocidad(v) },
                                )
                            }
                        }
                    }
                    com.vozclara.app.comun.ui.ConAyuda(stringResource(Res.string.cd_mini_parar)) { IconButton(onClick = { reproductor.parar() }) { Icon(Icons.Rounded.Close, stringResource(Res.string.cd_mini_parar)) } }
                }
            }
        }
    }
}
