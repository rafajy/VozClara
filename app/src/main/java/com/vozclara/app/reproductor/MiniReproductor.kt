package com.vozclara.app.reproductor

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vozclara.app.R
import com.vozclara.app.comun.EstadoGlobal
import com.vozclara.app.comun.Formato
import com.vozclara.app.comun.ModoUso
import com.vozclara.app.datos.bd.Audio
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import javax.inject.Inject

@HiltViewModel
class ReproductorViewModel @Inject constructor(val control: ControlReproductor, private val global: EstadoGlobal) : ViewModel() {
    val estado = control.estado
    /** Tocar el nombre: el audio pasa a ser el activo (para abrir su texto). */
    fun activar(id: Long) = global.cambiarAudioActivo(id)
}

/**
 * Mini‑reproductor (docs/03_DISENO_UI.md › Mini‑reproductor): encima de la barra inferior, solo mientras hay audio cargado.
 * Botones por modo: pausa y parar (todos), ±10 s (Medio y Avanzado), velocidad (Avanzado).
 */
@Composable
fun MiniReproductor(modo: ModoUso, control: ControlReproductor, alAbrirTexto: (Long) -> Unit) {
    val estado by control.estado.collectAsStateWithLifecycle()
    // Se recuerda el último estado para que la animación de salida siga mostrando el contenido.
    val ultimo = remember { mutableStateOf<EstadoReproductor?>(null) }
    SideEffect { estado?.let { ultimo.value = it } }
    val mostrado = estado ?: ultimo.value
    AnimatedVisibility(
        visible = estado != null,
        enter = slideInVertically(spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessMediumLow)) { it } + fadeIn(),
        exit = slideOutVertically(spring(stiffness = Spring.StiffnessMedium)) { it } + fadeOut(),
    ) {
        mostrado?.let { ContenidoMini(it, modo, control, alAbrirTexto) }
    }
}

@Composable
private fun ContenidoMini(e: EstadoReproductor, modo: ModoUso, control: ControlReproductor, alAbrirTexto: (Long) -> Unit) {
    // Mientras se arrastra, la barra muestra la posición del dedo (no la del reproductor).
    var arrastre by remember { mutableStateOf<Float?>(null) }
    val fraccion = arrastre ?: LogicaReproductor.fraccion(e.posicionMs, e.duracionMs)
    val posicionVista = arrastre?.let { LogicaReproductor.posicionDeFraccion(it, e.duracionMs) } ?: e.posicionMs
    val textoTiempo = stringResource(R.string.mini_tiempo, Formato.duracion(posicionVista), Formato.duracion(e.duracionMs))

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
        shadowElevation = 3.dp,
        tonalElevation = 0.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column {
            BarraProgreso(
                fraccion = fraccion,
                descripcion = stringResource(R.string.cd_mini_progreso),
                estadoTexto = textoTiempo,
                alArrastrar = { arrastre = it },
                alSoltar = { f ->
                    control.irA(LogicaReproductor.posicionDeFraccion(f, e.duracionMs))
                    arrastre = null
                },
            )
            // En Avanzado hay 5 botones: van en una segunda fila para que el nombre no quede cortado.
            val dosFilas = modo == ModoUso.AVANZADO
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .padding(start = 16.dp, end = 4.dp, bottom = if (dosFilas) 0.dp else 4.dp),
            ) {
                InfoAudio(e, textoTiempo, Modifier.weight(1f)) { alAbrirTexto(e.audioId) }
                if (!dosFilas) BotonesMini(e, modo, control)
            }
            if (dosFilas) {
                Row(
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 4.dp),
                ) { BotonesMini(e, modo, control) }
            }
        }
    }
}

@Composable
private fun InfoAudio(e: EstadoReproductor, textoTiempo: String, modifier: Modifier, alPulsar: () -> Unit) {
    Column(
        modifier
            .clickable(onClickLabel = stringResource(R.string.mini_abrir_texto), onClick = alPulsar)
            .heightIn(min = 48.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                e.nombre,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            InsigniaVersion(e.version, Modifier.padding(start = 8.dp))
        }
        Text(textoTiempo, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Botones por modo: ±10 s (Medio y Avanzado), pausa, velocidad (Avanzado) y parar. */
@Composable
private fun BotonesMini(e: EstadoReproductor, modo: ModoUso, control: ControlReproductor) {
    if (modo != ModoUso.SIMPLE) {
        IconButton(onClick = { control.saltar(-ServicioReproduccion.SALTO_MS) }) {
            Icon(Icons.Rounded.Replay10, contentDescription = stringResource(R.string.cd_mini_atras10))
        }
    }
    IconButton(onClick = { control.alternar() }) {
        Icon(
            if (e.reproduciendo) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
            contentDescription = stringResource(if (e.reproduciendo) R.string.cd_mini_pausar else R.string.cd_mini_continuar),
        )
    }
    if (modo != ModoUso.SIMPLE) {
        IconButton(onClick = { control.saltar(ServicioReproduccion.SALTO_MS) }) {
            Icon(Icons.Rounded.Forward10, contentDescription = stringResource(R.string.cd_mini_adelante10))
        }
    }
    if (modo == ModoUso.AVANZADO) SelectorVelocidad(e.velocidad) { control.cambiarVelocidad(it) }
    IconButton(onClick = { control.parar() }) {
        Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.cd_mini_parar))
    }
}

/** «1», «1,5», «0,75»: número de la velocidad con coma decimal (el «×» lo pone strings.xml). */
fun numeroVelocidad(v: Float): String =
    (if (v % 1f == 0f) v.toInt().toString() else v.toString().trimEnd('0')).replace('.', ',')

@Composable
private fun textoVelocidad(v: Float): String = stringResource(R.string.mini_velocidad_valor, numeroVelocidad(v))

@Composable
private fun SelectorVelocidad(actual: Float, alElegir: (Float) -> Unit) {
    var abierto by remember { mutableStateOf(false) }
    val cd = stringResource(R.string.cd_mini_velocidad, textoVelocidad(actual))
    Box {
        TextButton(
            onClick = { abierto = true },
            modifier = Modifier
                .heightIn(min = 48.dp)
                .semantics { contentDescription = cd },
        ) { Text(textoVelocidad(actual)) }
        DropdownMenu(expanded = abierto, onDismissRequest = { abierto = false }) {
            LogicaReproductor.VELOCIDADES.forEach { v ->
                DropdownMenuItem(
                    text = { Text(textoVelocidad(v)) },
                    onClick = { alElegir(v); abierto = false },
                )
            }
        }
    }
}

/** Insignia «Original» / «Tratado» (el audio tratado llega en las fases 10–11). */
@Composable
fun InsigniaVersion(version: VersionAudio, modifier: Modifier = Modifier) {
    val esquema = MaterialTheme.colorScheme
    val (fondo, texto) = if (version == VersionAudio.TRATADO) esquema.tertiaryContainer to esquema.onTertiaryContainer
    else esquema.secondaryContainer to esquema.onSecondaryContainer
    Surface(color = fondo, contentColor = texto, shape = RoundedCornerShape(6.dp), modifier = modifier) {
        Text(
            stringResource(if (version == VersionAudio.TRATADO) R.string.insignia_tratado else R.string.insignia_original),
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

/** Barra de progreso fina (4 dp) con zona táctil ampliada (48 dp): tocar o arrastrar cambia la posición. */
@Composable
private fun BarraProgreso(
    fraccion: Float,
    descripcion: String,
    estadoTexto: String,
    alArrastrar: (Float) -> Unit,
    alSoltar: (Float) -> Unit,
) {
    val pista = MaterialTheme.colorScheme.surfaceVariant
    val relleno = MaterialTheme.colorScheme.primary
    var ultimaFraccion by remember { mutableFloatStateOf(0f) }
    // Los gestos se crean una vez: leen siempre las funciones actuales (si cambia el audio, cambia la duración).
    val arrastrar by rememberUpdatedState(alArrastrar)
    val soltar by rememberUpdatedState(alSoltar)
    Canvas(
        Modifier
            .fillMaxWidth()
            .height(48.dp)
            .semantics {
                contentDescription = descripcion
                stateDescription = estadoTexto
                progressBarRangeInfo = ProgressBarRangeInfo(fraccion, 0f..1f)
                setProgress { v -> alSoltar(v.coerceIn(0f, 1f)); true }
            }
            .pointerInput(Unit) {
                detectTapGestures { p -> soltar((p.x / size.width).coerceIn(0f, 1f)) }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { p -> ultimaFraccion = (p.x / size.width).coerceIn(0f, 1f); arrastrar(ultimaFraccion) },
                    onHorizontalDrag = { cambio, _ ->
                        ultimaFraccion = (cambio.position.x / size.width).coerceIn(0f, 1f)
                        arrastrar(ultimaFraccion)
                    },
                    onDragEnd = { soltar(ultimaFraccion) },
                    onDragCancel = { soltar(ultimaFraccion) },
                )
            },
    ) {
        val alto = 4.dp.toPx()
        val y = (size.height - alto) / 2
        val radio = CornerRadius(alto / 2)
        drawRoundRect(pista, Offset(0f, y), Size(size.width, alto), radio)
        drawRoundRect(relleno, Offset(0f, y), Size(size.width * fraccion, alto), radio)
        drawCircle(relleno, radius = 6.dp.toPx(), center = Offset(size.width * fraccion, size.height / 2))
    }
}

/**
 * Botón ▶ «reproducir sin abrir» (Recientes y Gestión): reproduce con el mini‑reproductor;
 * si ese audio ya está sonando, pausa.
 */
@Composable
fun BotonReproducir(audio: Audio, control: ControlReproductor) {
    // Solo se recompone cuando cambia si ESTE audio suena (no con cada avance de la posición).
    val sonando by remember(audio.id, control) {
        control.estado.map { it?.audioId == audio.id && it.reproduciendo }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(false)
    IconButton(onClick = { if (sonando) control.alternar() else control.reproducir(audio) }) {
        Icon(
            if (sonando) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
            contentDescription = stringResource(if (sonando) R.string.cd_pausar_audio else R.string.cd_reproducir_audio, audio.nombre),
        )
    }
}
