package com.vozclara.app.tratamiento

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vozclara.app.R
import com.vozclara.app.motores.audio.NivelOnda
import com.vozclara.app.motores.audio.Onda
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

/** Zona visible de la onda (zoom y desplazamiento) en ms. */
@Stable
class VistaOnda(duracionMs: Long) {
    var duracionMs by mutableLongStateOf(duracionMs.coerceAtLeast(1))
    var inicioMs by mutableDoubleStateOf(0.0)
    var anchoMs by mutableDoubleStateOf(this.duracionMs.toDouble())
    /** La vista sigue al cabezal mientras suena (se suspende mientras se toca la onda). */
    var tocando by mutableStateOf(false)

    val finMs: Double get() = inicioMs + anchoMs
    val conZoom: Boolean get() = anchoMs < duracionMs - 1

    fun ajustarDuracion(d: Long) {
        val nueva = d.coerceAtLeast(1)
        if (nueva == duracionMs) return
        // Si se veía el audio entero, se sigue viendo entero con la duración nueva (p. ej. tras un render).
        val entero = !conZoom
        duracionMs = nueva
        if (entero) { inicioMs = 0.0; anchoMs = nueva.toDouble(); return }
        anchoMs = anchoMs.coerceIn(MIN_ANCHO.coerceAtMost(nueva.toDouble()), nueva.toDouble())
        limitar()
    }

    fun encajar(desde: Long, hasta: Long) {
        val margen = (hasta - desde) * 0.05
        anchoMs = (hasta - desde + 2 * margen).coerceIn(MIN_ANCHO.coerceAtMost(duracionMs.toDouble()), duracionMs.toDouble())
        inicioMs = desde - margen
        limitar()
    }

    fun todo() { inicioMs = 0.0; anchoMs = duracionMs.toDouble() }

    /** Zoom ×[factor] (< 1 acerca) manteniendo [anclaMs] bajo el dedo. */
    fun zoom(factor: Double, anclaMs: Double) {
        val nuevo = (anchoMs * factor).coerceIn(MIN_ANCHO.coerceAtMost(duracionMs.toDouble()), duracionMs.toDouble())
        val frac = if (anchoMs > 0) (anclaMs - inicioMs) / anchoMs else 0.5
        inicioMs = anclaMs - frac * nuevo
        anchoMs = nuevo
        limitar()
    }

    fun desplazar(deltaMs: Double) { inicioMs += deltaMs; limitar() }

    fun centrarEn(ms: Double) { inicioMs = ms - anchoMs / 2; limitar() }

    private fun limitar() { inicioMs = inicioMs.coerceIn(0.0, (duracionMs - anchoMs).coerceAtLeast(0.0)) }

    companion object { const val MIN_ANCHO = 1000.0 }
}

/** «0:14,3» o «1:02:03,4». */
fun tiempoDecimas(ms: Long): String {
    val v = ms.coerceAtLeast(0)
    val d = (v / 100) % 10
    val s = v / 1000
    val h = s / 3600; val m = (s % 3600) / 60; val seg = s % 60
    return if (h > 0) String.format(Locale.ROOT, "%d:%02d:%02d,%d", h, m, seg, d) else String.format(Locale.ROOT, "%d:%02d,%d", m, seg, d)
}

/** «0:14,345» (ajuste fino de la selección). */
fun tiempoMilis(ms: Long): String {
    val v = ms.coerceAtLeast(0)
    val s = v / 1000
    val h = s / 3600; val m = (s % 3600) / 60; val seg = s % 60
    return if (h > 0) String.format(Locale.ROOT, "%d:%02d:%02d,%03d", h, m, seg, v % 1000) else String.format(Locale.ROOT, "%d:%02d,%03d", m, seg, v % 1000)
}

/**
 * Lee un tiempo escrito a mano: «1:05,3», «0:14,345», «1:02:03», «75,5» o «75.5» (segundos). Null si no se entiende.
 */
fun leerTiempo(texto: String): Long? {
    val t = texto.trim().replace('.', ',')
    if (t.isEmpty()) return null
    val partes = t.split(':')
    if (partes.size > 3 || partes.any { it.isEmpty() }) return null
    val ultima = partes.last().split(',')
    if (ultima.size > 2) return null
    val seg = ultima[0].toLongOrNull() ?: return null
    val frac = ultima.getOrNull(1)?.let { f -> if (f.isEmpty() || f.length > 3 || f.any { !it.isDigit() }) return null else f.padEnd(3, '0').toLong() } ?: 0L
    var total = 0L
    for (p in partes.dropLast(1)) total = total * 60 + (p.toLongOrNull()?.takeIf { it >= 0 } ?: return null)
    if (partes.size > 1 && seg >= 60) return null
    if (seg < 0) return null
    return (total * 60 + seg) * 1000 + frac
}

private enum class Objetivo { VENTANA, CABEZAL, TIRADOR_INICIO, TIRADOR_FIN, INTERIOR, VACIO }

/** Color del cabezal: rojo fijo (nunca el dinámico) para que se reconozca siempre (docs/03_DISENO_UI.md). */
@Composable
private fun colorCabezal(): Color =
    if (MaterialTheme.colorScheme.surface.luminance() < 0.5f) Color(0xFFFF5252) else Color(0xFFE53935)

/**
 * Editor de onda (docs/01_ESPECIFICACION.md §4 › Editor de onda): regla, onda, selección con tiradores y lupa,
 * cabezal rojo arrastrable y minibarra de vista general. Gestos: tocar = cabezal · arrastrar la barra roja = buscar ·
 * pulsación larga + arrastrar = seleccionar · tiradores = ajustar · dentro de la selección = moverla · pellizcar = zoom ·
 * dos dedos, un dedo fuera de la selección o minibarra = desplazar · doble toque = encajar.
 */
@Composable
fun EditorOnda(
    onda: Onda?,
    duracionMs: Long,
    /** Se lee solo donde hace falta (capa del cabezal), para no recomponer la pantalla a cada posición. */
    cabezalMs: () -> Long,
    reproduciendo: Boolean,
    velocidad: Float,
    seleccion: Pair<Long, Long>?,
    tratado: Boolean,
    altura: Dp,
    iman: Boolean,
    vista: VistaOnda,
    alMoverCabezal: (ms: Long, terminado: Boolean) -> Unit,
    alCambiarSeleccion: (inicio: Long, fin: Long, terminado: Boolean) -> Unit,
    alSeleccionarTodo: () -> Unit,
    modifier: Modifier = Modifier,
    /** Tramo resaltado (operación tocada en el registro, fase 11). */
    resaltado: Pair<Long, Long>? = null,
    /** Ventana de pre-escucha (recuadro que se arrastra por su franja superior). */
    ventana: Pair<Long, Long>? = null,
    alMoverVentana: ((inicioMs: Long, terminado: Boolean) -> Unit)? = null,
) {
    LaunchedEffect(duracionMs) { vista.ajustarDuracion(duracionMs) }
    val haptica = LocalHapticFeedback.current
    val medidor = rememberTextMeasurer()
    val esquema = MaterialTheme.colorScheme
    val rojo = colorCabezal()
    val colorOnda = if (tratado) esquema.primary else esquema.onSurfaceVariant
    val estiloRegla = TextStyle(fontSize = 10.sp, color = esquema.onSurfaceVariant)
    val estiloEtiqueta = TextStyle(fontSize = 12.sp, color = Color.White)

    // Cabezal visible a 60 fps: el reproductor da la posición cada pocos ms y aquí se extrapola mientras suena.
    var arrastreCabezal by remember { mutableStateOf<Long?>(null) }
    val fuenteCabezal by rememberUpdatedState(cabezalMs)
    val cabezalVisible = remember { mutableLongStateOf(cabezalMs()) }
    // Posición que se anuncia a TalkBack: solo cambia en pausa (mientras suena no se anuncia cada fotograma).
    var cabezalAnuncio by remember { mutableLongStateOf(cabezalMs()) }
    LaunchedEffect(reproduciendo, velocidad, duracionMs) {
        if (!reproduciendo) {
            snapshotFlow { fuenteCabezal() }.collect { cabezalVisible.longValue = it; cabezalAnuncio = it }
            return@LaunchedEffect
        }
        var base = fuenteCabezal()
        var t0 = withFrameNanos { it }
        while (true) {
            withFrameNanos { ahora ->
                val b = fuenteCabezal()
                if (b != base) { base = b; t0 = ahora }
                cabezalVisible.longValue = (base + (ahora - t0) / 1_000_000.0 * velocidad).toLong().coerceAtMost(duracionMs)
            }
        }
    }
    fun cabezalAhora(): Long = arrastreCabezal ?: cabezalVisible.longValue
    // Con zoom, la vista sigue al cabezal mientras suena (salvo mientras se toca la onda).
    LaunchedEffect(reproduciendo) {
        if (!reproduciendo) return@LaunchedEffect
        snapshotFlow { cabezalAhora() }.collect { cabezal ->
            if (vista.conZoom && !vista.tocando && arrastreCabezal == null) {
                if (cabezal < vista.inicioMs || cabezal > vista.inicioMs + vista.anchoMs * 0.9) vista.inicioMs = cabezal - vista.anchoMs * 0.1
                vista.desplazar(0.0)
            }
        }
    }
    val cabezal = cabezalAnuncio
    val ventanaActual by rememberUpdatedState(ventana)
    val alMoverVentanaActual by rememberUpdatedState(alMoverVentana)

    var lupa by remember { mutableStateOf<Pair<Float, Long>?>(null) }  // x del dedo y tiempo
    val seleccionActual by rememberUpdatedState(seleccion)
    val ondaActual by rememberUpdatedState(onda)
    val imanActivo by rememberUpdatedState(iman)
    var ultimoToque by remember { mutableLongStateOf(0L) }

    val descOnda = stringResource(R.string.onda_desc)
    val estadoOnda = seleccion?.let { stringResource(R.string.onda_estado_sel, tiempoDecimas(cabezal), tiempoDecimas(it.first), tiempoDecimas(it.second)) }
        ?: stringResource(R.string.onda_estado, tiempoDecimas(cabezal), tiempoDecimas(duracionMs))
    val accInicio = stringResource(R.string.onda_acc_inicio)
    val accFin = stringResource(R.string.onda_acc_fin)
    val accTodo = stringResource(R.string.sel_todo)

    Column(modifier) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(altura)
                .semantics {
                    contentDescription = descOnda
                    stateDescription = estadoOnda
                    progressBarRangeInfo = ProgressBarRangeInfo(cabezal.toFloat(), 0f..duracionMs.coerceAtLeast(1).toFloat())
                    setProgress { v ->
                        // TalkBack: deslizar arriba/abajo mueve el cabezal 1 s.
                        val destino = when {
                            abs(v - cabezal) < 1f -> cabezal
                            v > cabezal -> cabezal + 1000
                            else -> cabezal - 1000
                        }
                        alMoverCabezal(destino.coerceIn(0, duracionMs), true); true
                    }
                    customActions = listOf(
                        CustomAccessibilityAction(accInicio) {
                            val fin = seleccion?.second?.takeIf { it > cabezal } ?: duracionMs
                            alCambiarSeleccion(cabezal, fin, true); true
                        },
                        CustomAccessibilityAction(accFin) {
                            val ini = seleccion?.first?.takeIf { it < cabezal } ?: 0L
                            alCambiarSeleccion(ini, cabezal, true); true
                        },
                        CustomAccessibilityAction(accTodo) { alSeleccionarTodo(); true },
                    )
                }
                // Con ratón (PC o ratón en Android): Ctrl+rueda = zoom alrededor del puntero; Mayús+rueda o rueda horizontal
                // = desplazar. La rueda sola sigue desplazando la página.
                .pointerInput(vista) {
                    awaitPointerEventScope {
                        while (true) {
                            val ev = awaitPointerEvent()
                            if (ev.type != PointerEventType.Scroll) continue
                            val c = ev.changes.firstOrNull() ?: continue
                            val d = c.scrollDelta
                            val mods = ev.keyboardModifiers
                            when {
                                mods.isCtrlPressed && d.y != 0f -> {
                                    vista.zoom(if (d.y > 0) 1.25 else 0.8, vista.inicioMs + c.position.x / size.width * vista.anchoMs)
                                    ev.changes.forEach { it.consume() }
                                }
                                mods.isShiftPressed || d.x != 0f -> {
                                    val paso = if (d.x != 0f) d.x else d.y
                                    vista.desplazar(paso * vista.anchoMs * 0.1)
                                    ev.changes.forEach { it.consume() }
                                }
                            }
                        }
                    }
                }
                .pointerInput(duracionMs) {
                    val zonaCabezal = 24.dp.toPx()
                    val zonaTirador = 24.dp.toPx()
                    fun xATiempo(x: Float): Double = vista.inicioMs + (x / size.width) * vista.anchoMs
                    fun tiempoAX(t: Double): Float = ((t - vista.inicioMs) / vista.anchoMs * size.width).toFloat()
                    fun msPorPx(): Double = vista.anchoMs / size.width
                    fun ajustar(t: Double): Long {
                        val ms = t.roundToLong().coerceIn(0, duracionMs)
                        val o = ondaActual
                        return if (imanActivo && o != null) imanar(o, ms, (msPorPx() * 15.dp.toPx()).toLong()) else ms
                    }
                    awaitEachGesture {
                        val abajo = awaitFirstDown(requireUnconsumed = false)
                        vista.tocando = true
                        val x0 = abajo.position.x
                        val sel = seleccionActual
                        val enZonaTiradores = abajo.position.y > size.height - 40.dp.toPx()
                        val ven = ventanaActual
                        val objetivo = when {
                            ven != null && alMoverVentanaActual != null && abajo.position.y < 16.dp.toPx() + 28.dp.toPx() &&
                                x0 >= tiempoAX(ven.first.toDouble()) - 12.dp.toPx() && x0 <= tiempoAX(ven.second.toDouble()) + 12.dp.toPx() -> Objetivo.VENTANA
                            sel != null && abs(x0 - tiempoAX(sel.first.toDouble())) <= zonaTirador &&
                                (enZonaTiradores || abs(x0 - tiempoAX(cabezalAhora().toDouble())) > zonaCabezal) -> Objetivo.TIRADOR_INICIO
                            sel != null && abs(x0 - tiempoAX(sel.second.toDouble())) <= zonaTirador &&
                                (enZonaTiradores || abs(x0 - tiempoAX(cabezalAhora().toDouble())) > zonaCabezal) -> Objetivo.TIRADOR_FIN
                            abs(x0 - tiempoAX(cabezalAhora().toDouble())) <= zonaCabezal -> Objetivo.CABEZAL
                            sel != null && xATiempo(x0) in sel.first.toDouble()..sel.second.toDouble() -> Objetivo.INTERIOR
                            else -> Objetivo.VACIO
                        }
                        val slop = viewConfiguration.touchSlop
                        // ¿Toque, arrastre, dos dedos o pulsación larga?
                        var resultado = 0  // 1 = soltar, 2 = arrastre, 3 = dos dedos, 0 = pulsación larga
                        withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                            while (true) {
                                val ev = awaitPointerEvent()
                                if (ev.changes.count { it.pressed } >= 2) { resultado = 3; break }
                                val c = ev.changes.firstOrNull { it.id == abajo.id }
                                // Los gestos sobre la onda no desplazan la página (que es una lista desplazable).
                                ev.changes.forEach { it.consume() }
                                if (c == null || !c.pressed) { resultado = 1; break }
                                if ((c.position - abajo.position).getDistance() > slop) { resultado = 2; break }
                            }
                        }
                        when (resultado) {
                            1 -> {
                                val ahora = System.currentTimeMillis()
                                if (ahora - ultimoToque < 300) {
                                    val s = seleccionActual
                                    if (s != null) vista.encajar(s.first, s.second) else vista.todo()
                                    ultimoToque = 0
                                } else {
                                    ultimoToque = ahora
                                    alMoverCabezal(xATiempo(x0).roundToLong().coerceIn(0, duracionMs), true)
                                }
                            }
                            3 -> {
                                // Pellizcar = zoom; dos dedos = desplazar.
                                var anterior: Pair<Offset, Float>? = null
                                while (true) {
                                    val ev = awaitPointerEvent()
                                    val dedos = ev.changes.filter { it.pressed }
                                    if (dedos.size < 2) { if (dedos.isEmpty()) break else { anterior = null; continue } }
                                    val a = dedos[0].position; val b = dedos[1].position
                                    val centro = (a + b) / 2f
                                    val dist = (a - b).getDistance().coerceAtLeast(1f)
                                    anterior?.let { (c0, d0) ->
                                        vista.zoom((d0 / dist).toDouble(), xATiempo(centro.x))
                                        vista.desplazar(-(centro.x - c0.x) * msPorPx())
                                    }
                                    anterior = centro to dist
                                    ev.changes.forEach { it.consume() }
                                }
                            }
                            else -> {
                                // Con ratón (PC o ratón en Android), arrastrar sobre la onda selecciona sin esperar la pulsación larga.
                                val larga = resultado == 0 || (abajo.type == PointerType.Mouse && objetivo == Objetivo.VACIO)
                                if (larga) haptica.performHapticFeedback(HapticFeedbackType.LongPress)
                                val anclaSel = ajustar(xATiempo(x0))
                                val selIni = sel
                                var ultimoIman = -1L
                                var xAnterior = x0
                                while (true) {
                                    val ev = awaitPointerEvent()
                                    val c = ev.changes.firstOrNull { it.id == abajo.id } ?: break
                                    val x = c.position.x.coerceIn(0f, size.width.toFloat())
                                    val terminado = !c.pressed
                                    val t = xATiempo(x)
                                    when {
                                        larga -> {
                                            val p = ajustar(t)
                                            if (imanActivo && p != ultimoIman) { haptica.performHapticFeedback(HapticFeedbackType.TextHandleMove); ultimoIman = p }
                                            if (abs(p - anclaSel) >= 1) alCambiarSeleccion(min(anclaSel, p), max(anclaSel, p), terminado)
                                        }
                                        objetivo == Objetivo.CABEZAL -> {
                                            val p = t.roundToLong().coerceIn(0, duracionMs)
                                            arrastreCabezal = if (terminado) null else p
                                            alMoverCabezal(p, terminado)
                                        }
                                        objetivo == Objetivo.TIRADOR_INICIO || objetivo == Objetivo.TIRADOR_FIN -> {
                                            val s = selIni!!
                                            val p = ajustar(t)
                                            if (imanActivo && p != ultimoIman) { haptica.performHapticFeedback(HapticFeedbackType.TextHandleMove); ultimoIman = p }
                                            lupa = if (terminado) null else x to p
                                            val otro = if (objetivo == Objetivo.TIRADOR_INICIO) s.second else s.first
                                            alCambiarSeleccion(min(otro, p), max(otro, p), terminado)
                                        }
                                        objetivo == Objetivo.VENTANA -> {
                                            val v = ventanaActual!!
                                            val largo = v.second - v.first
                                            val d = ((x - x0) * msPorPx()).roundToLong()
                                            alMoverVentanaActual?.invoke((v.first + d).coerceIn(0, (duracionMs - largo).coerceAtLeast(0)), terminado)
                                        }
                                        objetivo == Objetivo.INTERIOR -> {
                                            val s = selIni!!
                                            val largo = s.second - s.first
                                            val d = ((x - x0) * msPorPx()).roundToLong()
                                            val ini = (s.first + d).coerceIn(0, (duracionMs - largo).coerceAtLeast(0))
                                            alCambiarSeleccion(ini, ini + largo, terminado)
                                        }
                                        else -> vista.desplazar(-(x - xAnterior) * msPorPx())
                                    }
                                    xAnterior = x
                                    c.consume()
                                    if (terminado) break
                                }
                                lupa = null
                                arrastreCabezal = null
                            }
                        }
                        vista.tocando = false
                    }
                },
        ) {
            // Capa de la onda, la regla y la selección (solo se repinta al cambiar la vista o la selección).
            Canvas(Modifier.fillMaxWidth().height(altura)) {
                val regla = 16.dp.toPx()
                val zonaOnda = Size(size.width, size.height - regla - 12.dp.toPx())
                dibujarRegla(vista, regla, medidor, estiloRegla, esquema.outlineVariant)
                val arriba = regla
                drawRect(esquema.surfaceContainerHighest, Offset(0f, arriba), zonaOnda)
                resaltado?.let { (a, b) ->
                    val xa = ((a - vista.inicioMs) / vista.anchoMs * size.width).toFloat()
                    val xb = ((b - vista.inicioMs) / vista.anchoMs * size.width).toFloat()
                    drawRect(esquema.tertiary.copy(alpha = 0.18f), Offset(xa, arriba), Size(xb - xa, zonaOnda.height))
                }
                onda?.let { dibujarOnda(it, vista.inicioMs, vista.anchoMs, Offset(0f, arriba), zonaOnda, colorOnda) }
                ventana?.let { (a, b) ->
                    val xa = ((a - vista.inicioMs) / vista.anchoMs * size.width).toFloat()
                    val xb = ((b - vista.inicioMs) / vista.anchoMs * size.width).toFloat()
                    drawRect(esquema.tertiary, Offset(xa, arriba), Size(xb - xa, zonaOnda.height), style = Stroke(2.dp.toPx()))
                    // Franja superior para arrastrar el recuadro.
                    drawRect(esquema.tertiary.copy(alpha = 0.55f), Offset(xa, arriba), Size(xb - xa, 20.dp.toPx()))
                }
                seleccion?.let { (a, b) ->
                    val xa = ((a - vista.inicioMs) / vista.anchoMs * size.width).toFloat()
                    val xb = ((b - vista.inicioMs) / vista.anchoMs * size.width).toFloat()
                    drawRect(esquema.primary.copy(alpha = 0.2f), Offset(xa, arriba), Size(xb - xa, zonaOnda.height))
                    drawLine(esquema.primary, Offset(xa, arriba), Offset(xa, arriba + zonaOnda.height), 2.dp.toPx())
                    drawLine(esquema.primary, Offset(xb, arriba), Offset(xb, arriba + zonaOnda.height), 2.dp.toPx())
                    val yT = size.height - 12.dp.toPx()
                    drawCircle(esquema.primary, 12.dp.toPx(), Offset(xa, yT))
                    drawCircle(esquema.primary, 12.dp.toPx(), Offset(xb, yT))
                    drawCircle(esquema.onPrimary, 4.dp.toPx(), Offset(xa, yT))
                    drawCircle(esquema.onPrimary, 4.dp.toPx(), Offset(xb, yT))
                }
            }
            // Capa del cabezal (60 fps) y de la lupa.
            Canvas(Modifier.fillMaxWidth().height(altura)) {
                val regla = 16.dp.toPx()
                val cabezal = cabezalAhora()
                val x = ((cabezal - vista.inicioMs) / vista.anchoMs * size.width).toFloat()
                if (x in -2f..size.width + 2f) {
                    drawLine(rojo, Offset(x, regla - 4.dp.toPx()), Offset(x, size.height - 12.dp.toPx()), 2.5.dp.toPx())
                    drawCircle(rojo, 5.dp.toPx(), Offset(x, regla - 4.dp.toPx()))
                }
                arrastreCabezal?.let { t -> etiqueta(medidor, tiempoDecimas(t), x, regla, rojo, estiloEtiqueta) }
                lupa?.let { (xd, t) ->
                    val o = onda ?: return@let
                    val w = 132.dp.toPx(); val h = 60.dp.toPx()
                    val izq = (xd - w / 2).coerceIn(0f, (size.width - w).coerceAtLeast(0f))
                    val arriba = regla + 2.dp.toPx()
                    drawRoundRect(esquema.surface, Offset(izq, arriba), Size(w, h), CornerRadius(8.dp.toPx()))
                    val anchoLupa = vista.anchoMs / size.width * w / 8.0
                    dibujarOnda(o, t - anchoLupa / 2, anchoLupa, Offset(izq, arriba), Size(w, h), colorOnda)
                    drawLine(esquema.primary, Offset(izq + w / 2, arriba), Offset(izq + w / 2, arriba + h), 1.5.dp.toPx())
                    drawRoundRect(esquema.outline, Offset(izq, arriba), Size(w, h), CornerRadius(8.dp.toPx()), style = Stroke(1.dp.toPx()))
                    etiqueta(medidor, tiempoDecimas(t), izq + w / 2, arriba + h + 2.dp.toPx(), esquema.primary, estiloEtiqueta)
                }
            }
        }
        MiniBarra(onda, vista, colorOnda, esquema.primary, seleccion)
    }
}

/** Minibarra de vista general: el audio completo con un rectángulo en la zona visible (se arrastra para desplazar). */
@Composable
private fun MiniBarra(onda: Onda?, vista: VistaOnda, colorOnda: Color, colorMarco: Color, seleccion: Pair<Long, Long>?) {
    val esquema = MaterialTheme.colorScheme
    val desc = stringResource(R.string.onda_minibarra)
    Canvas(
        Modifier
            .fillMaxWidth()
            // 48 dp de zona táctil (la barra se dibuja con todo ese alto).
            .height(48.dp)
            .semantics { contentDescription = desc }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val abajo = awaitFirstDown()
                    vista.tocando = true
                    vista.centrarEn(abajo.position.x / size.width * vista.duracionMs.toDouble())
                    while (true) {
                        val ev = awaitPointerEvent()
                        val c = ev.changes.firstOrNull { it.id == abajo.id } ?: break
                        if (!c.pressed) break
                        vista.desplazar(c.positionChange().x / size.width * vista.duracionMs.toDouble())
                        c.consume()
                    }
                    vista.tocando = false
                }
            },
    ) {
        val arriba = 6.dp.toPx(); val alto = size.height - 2 * arriba
        drawRect(esquema.surfaceContainerHigh, Offset(0f, arriba), Size(size.width, alto))
        onda?.let { dibujarOnda(it, 0.0, vista.duracionMs.toDouble(), Offset(0f, arriba), Size(size.width, alto), colorOnda.copy(alpha = 0.7f)) }
        seleccion?.let { (a, b) ->
            val xa = (a.toFloat() / vista.duracionMs * size.width); val xb = (b.toFloat() / vista.duracionMs * size.width)
            drawRect(colorMarco.copy(alpha = 0.25f), Offset(xa, arriba), Size(max(1f, xb - xa), alto))
        }
        if (vista.conZoom) {
            val xa = (vista.inicioMs / vista.duracionMs * size.width).toFloat()
            val w = max(6.dp.toPx(), (vista.anchoMs / vista.duracionMs * size.width).toFloat())
            drawRoundRect(colorMarco, Offset(xa, 1.dp.toPx()), Size(w, size.height - 2.dp.toPx()), CornerRadius(3.dp.toPx()), style = Stroke(2.dp.toPx()))
        }
    }
}

private fun DrawScope.etiqueta(medidor: androidx.compose.ui.text.TextMeasurer, texto: String, x: Float, y: Float, fondo: Color, estilo: TextStyle) {
    val r = medidor.measure(texto, estilo)
    val w = r.size.width + 12.dp.toPx(); val h = r.size.height + 4.dp.toPx()
    val izq = (x - w / 2).coerceIn(0f, (size.width - w).coerceAtLeast(0f))
    drawRoundRect(fondo, Offset(izq, y), Size(w, h), CornerRadius(4.dp.toPx()))
    drawText(r, topLeft = Offset(izq + 6.dp.toPx(), y + 2.dp.toPx()))
}

private val PASOS_REGLA = longArrayOf(100, 200, 500, 1000, 2000, 5000, 10_000, 15_000, 30_000, 60_000, 120_000, 300_000, 600_000, 1_800_000, 3_600_000)

private fun DrawScope.dibujarRegla(vista: VistaOnda, alto: Float, medidor: androidx.compose.ui.text.TextMeasurer, estilo: TextStyle, color: Color) {
    val minPx = 72.dp.toPx()
    val paso = PASOS_REGLA.firstOrNull { it / vista.anchoMs * size.width >= minPx } ?: PASOS_REGLA.last()
    var t = (vista.inicioMs / paso).toLong() * paso
    while (t <= vista.finMs) {
        val x = ((t - vista.inicioMs) / vista.anchoMs * size.width).toFloat()
        if (x >= 0) {
            drawLine(color, Offset(x, alto - 5.dp.toPx()), Offset(x, alto), 1.dp.toPx())
            val texto = if (paso < 1000) tiempoDecimas(t) else com.vozclara.app.comun.Formato.duracion(t)
            if (x + 40.dp.toPx() < size.width) drawText(medidor, texto, Offset(x + 2.dp.toPx(), 0f), estilo)
        }
        t += paso
    }
}

/** Dibuja la onda de [desdeMs, desdeMs + anchoMs) en el rectángulo dado, con la resolución de picos adecuada. */
private fun DrawScope.dibujarOnda(onda: Onda, desdeMs: Double, anchoMs: Double, origen: Offset, tam: Size, color: Color) {
    if (anchoMs <= 0 || tam.width <= 1f) return
    val columnas = tam.width.toInt().coerceAtLeast(1)
    val muestrasPorColumna = anchoMs * onda.frecuencia / 1000.0 / columnas
    val nivel: NivelOnda = onda.niveles.lastOrNull { it.muestrasPorPico <= muestrasPorColumna } ?: onda.niveles.first()
    val medio = origen.y + tam.height / 2
    val escala = tam.height / 2 / 32767f
    val grosor = max(1f, tam.width / columnas)
    val total = nivel.cantidad
    for (col in 0 until columnas) {
        val t0 = desdeMs + col * anchoMs / columnas
        val t1 = desdeMs + (col + 1) * anchoMs / columnas
        var i0 = (t0 * onda.frecuencia / 1000.0 / nivel.muestrasPorPico).toInt()
        var i1 = (t1 * onda.frecuencia / 1000.0 / nivel.muestrasPorPico).toInt()
        if (i1 <= i0) i1 = i0 + 1
        if (i0 >= total || i1 <= 0) continue
        i0 = i0.coerceAtLeast(0); i1 = i1.coerceAtMost(total)
        var mn = 0; var mx = 0
        for (k in i0 until i1) {
            val a = nivel.picos[2 * k].toInt(); val b = nivel.picos[2 * k + 1].toInt()
            if (a < mn) mn = a
            if (b > mx) mx = b
        }
        val x = origen.x + col * tam.width / columnas
        val y0 = medio - mx * escala; val y1 = medio - mn * escala
        drawLine(color, Offset(x, y0), Offset(x, max(y1, y0 + 1f)), grosor)
    }
}

/**
 * Imán (Avanzado): lleva [ms] al punto más silencioso a ±[radioMs] según los picos más finos (64 muestras ≈ 1,3 ms a
 * 48 kHz), que coincide con un silencio o un paso por cero de la envolvente.
 */
fun imanar(onda: Onda, ms: Long, radioMs: Long): Long {
    val nivel = onda.niveles.firstOrNull() ?: return ms
    val spp = nivel.muestrasPorPico
    val centro = (ms * onda.frecuencia / 1000 / spp).toInt()
    val radio = (radioMs * onda.frecuencia / 1000 / spp).toInt().coerceAtLeast(1)
    var mejor = centro; var valor = Int.MAX_VALUE
    for (k in (centro - radio).coerceAtLeast(0)..(centro + radio).coerceAtMost(nivel.cantidad - 1)) {
        val v = max(abs(nivel.picos[2 * k].toInt()), abs(nivel.picos[2 * k + 1].toInt())) * 4 + abs(k - centro)
        if (v < valor) { valor = v; mejor = k }
    }
    return ((mejor.toLong() * spp + spp / 2) * 1000 / onda.frecuencia).coerceAtLeast(0)
}
