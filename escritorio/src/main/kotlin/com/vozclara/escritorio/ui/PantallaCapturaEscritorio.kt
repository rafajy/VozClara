package com.vozclara.escritorio.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.vozclara.app.comun.Formato
import com.vozclara.app.comun.ModoUso
import com.vozclara.app.comun.alMenos
import com.vozclara.app.motores.audio.AnalizadorAudio
import com.vozclara.app.motores.audio.Recorte
import com.vozclara.escritorio.audio.Ffmpeg
import com.vozclara.escritorio.captura.*
import com.vozclara.escritorio.recursos.inicio_hacerlo_todo_en_marcha
import com.vozclara.escritorio.recursos.*
import com.vozclara.escritorio.sistema.SelectorArchivos
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** Grabar e importar (docs/01_ESPECIFICACION.md §3): en el PC, las dos tarjetas lado a lado. */
@Composable
fun PantallaCapturaEscritorio(app: EstadoApp, alIr: (DestinoEscritorio) -> Unit) {
    val ajustes by app.ajustes.collectAsState()
    Row(Modifier.fillMaxSize().padding(24.dp), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
        Column(Modifier.weight(1.2f).fillMaxHeight().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            TarjetaGrabar(app, ajustes.modo, ajustes.grabacion, ajustes.generales.plantillaNombre, alIr)
        }
        Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            TarjetaImportar(app, ajustes.modo)
        }
    }
}

/** Avisos de la grabación (micrófono, silencio, error…) y el diálogo al guardar, estés en la pantalla que estés. */
@Composable
fun AvisosGrabacion(app: EstadoApp, alIr: (DestinoEscritorio) -> Unit) {
    val g = app.grabador
    val e by g.estado.collectAsState()
    val avisos = LocalAvisos.current
    val textoAviso = e.aviso?.let { stringResource(it.texto()) }
    LaunchedEffect(e.aviso) { if (textoAviso != null) { avisos(textoAviso); if (e.guardado == null) g.olvidarResultado() } }
    DialogoGuardada(app, alIr)
}

@Composable
private fun TarjetaGrabar(app: EstadoApp, modo: ModoUso, a: AjustesGrabacionEscritorio, plantilla: String, alIr: (DestinoEscritorio) -> Unit) {
    val g = app.grabador
    val e by g.estado.collectAsState()
    val grabando = e.fase == FaseGrabacion.GRABANDO || e.fase == FaseGrabacion.PAUSA
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(Res.string.destino_grabar), style = MaterialTheme.typography.titleLarge, modifier = Modifier.fillMaxWidth().semantics { heading() })
            Text(
                when (e.fase) {
                    FaseGrabacion.LISTO -> stringResource(Res.string.grabar_listo)
                    FaseGrabacion.GUARDANDO -> stringResource(Res.string.grabar_guardando)
                    else -> Formato.cronometro(e.ms)
                },
                style = MaterialTheme.typography.displayMedium,
            )
            OndaEnVivo(e.picos, Modifier.fillMaxWidth().height(96.dp))
            NivelMicro(e.nivelDb, e.saturacion, grabando)
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                if (grabando) {
                    OutlinedIconButton(onClick = { if (e.fase == FaseGrabacion.PAUSA) g.reanudar() else g.pausar() }, modifier = Modifier.size(56.dp)) {
                        if (e.fase == FaseGrabacion.PAUSA) Icon(Icons.Rounded.FiberManualRecord, stringResource(Res.string.accion_reanudar))
                        else Icon(Icons.Rounded.Pause, stringResource(Res.string.accion_pausar))
                    }
                }
                val descBoton = stringResource(if (grabando) Res.string.cd_parar_grabacion else Res.string.cd_empezar_grabacion)
                FilledIconButton(
                    onClick = { if (grabando) g.detener() else app.empezarGrabacion() },
                    enabled = e.fase != FaseGrabacion.GUARDANDO,
                    shape = CircleShape,
                    colors = IconButtonDefaults.filledIconButtonColors(containerColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.size(88.dp),
                ) { Icon(if (grabando) Icons.Rounded.Stop else Icons.Rounded.Mic, descBoton, Modifier.size(44.dp)) }
                if (grabando) BotonMarcar(app, modo)
            }
            if (e.marcadores > 0) Text(pluralStringResource(Res.plurals.grabar_marcadores, e.marcadores, e.marcadores))
        }
    }
    // Texto en vivo (fase E4): el de Android, con el motor elegido como en el móvil.
    val vivo = remember { com.vozclara.escritorio.di.Inyector.obtener(com.vozclara.escritorio.captura.VivoEscritorio::class.java) }
    val estadoVivo by vivo.control.estado.collectAsState()
    estadoVivo.vivo?.let { com.vozclara.app.captura.TextoEnVivo(it) }
    val global = remember { com.vozclara.escritorio.di.Inyector.obtener(com.vozclara.app.comun.EstadoGlobal::class.java) }
    val ajustesAndroid by global.ajustes.collectAsState()
    val eleccion by vivo.eleccion.collectAsState()
    val modelosVivo by vivo.modelosInstalados.collectAsState()
    ajustesAndroid?.let { aa ->
        com.vozclara.app.captura.OpcionesVivo(
            modo = modo, a = aa.grabacion, eleccion = eleccion, etiqueta = eleccion?.let { vivo.etiqueta(it) }.orEmpty(),
            proveedores = vivo.proveedores, modelos = modelosVivo,
            habilitadas = !grabando && e.fase != FaseGrabacion.GUARDANDO,
            alCambiar = { cambio -> app.cambiarGrabacionAndroid(cambio) },
        )
    }
    OpcionesGrabacion(app, modo, a, bloqueadas = grabando || e.fase == FaseGrabacion.GUARDANDO)
}

private fun AvisoGrabacion.texto(): StringResource = when (this) {
    AvisoGrabacion.MICRO_NO_DISPONIBLE -> Res.string.aviso_micro_no_disponible
    AvisoGrabacion.MICRO_INTERRUMPIDO -> Res.string.aviso_micro_interrumpido
    AvisoGrabacion.PARADA_SILENCIO -> Res.string.aviso_parada_silencio
    AvisoGrabacion.DEMASIADO_CORTA -> Res.string.aviso_demasiado_corta
    AvisoGrabacion.ERROR_GUARDAR -> Res.string.aviso_error_guardar
    AvisoGrabacion.FFMPEG_FALTA -> Res.string.esc_ffmpeg_falta
}

@Composable
private fun BotonMarcar(app: EstadoApp, modo: ModoUso) {
    var dialogo by remember { mutableStateOf(false) }
    OutlinedButton(onClick = { if (modo == ModoUso.AVANZADO) dialogo = true else app.grabador.marcar() }, modifier = Modifier.heightIn(min = 56.dp)) {
        Icon(Icons.Rounded.BookmarkAdd, null); Spacer(Modifier.width(8.dp)); Text(stringResource(Res.string.accion_marcar))
    }
    if (dialogo) {
        var nota by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { dialogo = false },
            title = { Text(stringResource(Res.string.marcador_titulo)) },
            text = { OutlinedTextField(nota, { nota = it }, label = { Text(stringResource(Res.string.marcador_nota)) }, singleLine = true) },
            confirmButton = { TextButton(onClick = { app.grabador.marcar(nota); dialogo = false }) { Text(stringResource(Res.string.accion_guardar)) } },
            dismissButton = { TextButton(onClick = { dialogo = false }) { Text(stringResource(Res.string.accion_cancelar)) } },
        )
    }
}

/** Forma de onda en vivo: barras de los picos recientes, desplazándose hacia la izquierda. */
@Composable
private fun OndaEnVivo(picos: List<Float>, modifier: Modifier) {
    val color = MaterialTheme.colorScheme.primary
    val desc = stringResource(Res.string.cd_onda_en_vivo)
    Canvas(modifier.semantics { contentDescription = desc }) {
        val n = 120
        val ancho = size.width / n
        val medio = size.height / 2
        val ultimos = picos.takeLast(n)
        ultimos.forEachIndexed { i, p ->
            val x = size.width - (ultimos.size - i) * ancho + ancho / 2
            val h = (p.coerceIn(0f, 1f) * medio).coerceAtLeast(1f)
            drawLine(color, Offset(x, medio - h), Offset(x, medio + h), strokeWidth = (ancho * 0.6f).coerceAtLeast(1f))
        }
    }
}

@Composable
private fun NivelMicro(db: Float, saturacion: Boolean, activo: Boolean) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        LinearProgressIndicator(
            progress = { if (activo) ((db + 60f) / 60f).coerceIn(0f, 1f) else 0f },
            color = if (saturacion) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            when {
                saturacion -> stringResource(Res.string.grabar_saturacion)
                activo -> stringResource(Res.string.grabar_nivel, Formato.decimal(db.toDouble().coerceAtLeast(-90.0), 0))
                else -> stringResource(Res.string.grabar_nivel_reposo)
            },
            color = if (saturacion) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

/** Opciones de grabación por modo (tabla de §3). */
@Composable
private fun OpcionesGrabacion(app: EstadoApp, modo: ModoUso, a: AjustesGrabacionEscritorio, bloqueadas: Boolean) {
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(Res.string.opciones_grabacion), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            if (bloqueadas) Text(stringResource(Res.string.opciones_bloqueadas), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            val c = a.efectiva(modo)
            if (modo == ModoUso.SIMPLE) {
                Text(stringResource(Res.string.opciones_resumen_simple))
                return@Column
            }
            Text(stringResource(Res.string.opciones_resumen, c.formato.etiqueta, Formato.decimal(c.frecuencia / 1000.0, if (c.frecuencia % 1000 == 0) 0 else 1),
                stringResource(if (c.canales == 1) Res.string.canales_mono else Res.string.canales_estereo)),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            val cambiar: ((AjustesGrabacionEscritorio) -> AjustesGrabacionEscritorio) -> Unit = { f -> if (!bloqueadas) app.cambiarGrabacion(f) }
            if (modo == ModoUso.MEDIO) {
                Etiqueta(Res.string.opcion_calidad)
                Chips(listOf(CalidadGrabacion.VOZ to Res.string.calidad_voz, CalidadGrabacion.ALTA to Res.string.calidad_alta,
                    CalidadGrabacion.MAXIMA to Res.string.calidad_maxima), a.calidad, !bloqueadas) { v -> cambiar { it.copy(calidad = v) } }
            } else {
                Etiqueta(Res.string.opcion_formato)
                Chips(FormatoGrabacion.entries.map { it to null }, a.formato, !bloqueadas, { it.etiqueta }) { v -> cambiar { it.copy(formato = v) } }
                Etiqueta(Res.string.opcion_frecuencia)
                val khz = AjustesGrabacionEscritorio.FRECUENCIAS.associateWith { textoKhz(it) }
                Chips(AjustesGrabacionEscritorio.FRECUENCIAS.map { it to null }, a.frecuencia, !bloqueadas,
                    { khz.getValue(it) }) { v -> cambiar { it.copy(frecuencia = v) } }
                if (a.formato == FormatoGrabacion.WAV) {
                    Etiqueta(Res.string.opcion_bits)
                    val b16 = stringResource(Res.string.esc_bits_valor, 16); val b24 = stringResource(Res.string.esc_bits_valor, 24)
                    Chips(listOf(16 to null, 24 to null), a.bits, !bloqueadas, { if (it == 16) b16 else b24 }) { v -> cambiar { it.copy(bits = v) } }
                }
                Etiqueta(Res.string.opcion_canales)
                Chips(listOf(1 to Res.string.canales_mono, 2 to Res.string.canales_estereo), a.canales, !bloqueadas) { v -> cambiar { it.copy(canales = v) } }
            }
            SelectorDispositivo(a.dispositivo, !bloqueadas) { d -> cambiar { it.copy(dispositivo = d) } }
            Etiqueta(Res.string.opcion_ganancia)
            if (modo == ModoUso.MEDIO) {
                Chips(listOf(false to Res.string.valor_auto, true to Res.string.ganancia_manual), a.gananciaManual, !bloqueadas) { v -> cambiar { it.copy(gananciaManual = v) } }
            }
            if (modo == ModoUso.AVANZADO || a.gananciaManual) {
                var g by remember(a.gananciaDb) { mutableStateOf(a.gananciaDb) }
                Text(stringResource(Res.string.opcion_ganancia_db, Formato.decimal(g.toDouble(), 0)))
                Slider(g, { g = it }, onValueChangeFinished = { cambiar { it.copy(gananciaDb = g) } }, valueRange = -12f..24f, steps = 35, enabled = !bloqueadas)
            }
            Interruptor(stringResource(Res.string.opcion_parar_silencio), a.pararPorSilencio, !bloqueadas) { v -> cambiar { it.copy(pararPorSilencio = v) } }
            if (modo == ModoUso.AVANZADO && a.pararPorSilencio) {
                Text(stringResource(Res.string.opcion_umbral_silencio, Formato.decimal(a.umbralSilencioDb.toDouble(), 0)))
                Slider(a.umbralSilencioDb, { v -> cambiar { it.copy(umbralSilencioDb = v) } }, valueRange = -70f..-20f, steps = 49, enabled = !bloqueadas)
                Text(stringResource(Res.string.opcion_minutos_silencio, a.minutosSilencio))
                Slider(a.minutosSilencio.toFloat(), { v -> cambiar { it.copy(minutosSilencio = v.toInt()) } }, valueRange = 1f..30f, steps = 28, enabled = !bloqueadas)
            }
        }
    }
}

@Composable
private fun SelectorDispositivo(actual: String?, activo: Boolean, alElegir: (String?) -> Unit) {
    val dispositivos by produceState(emptyList<DispositivoCaptura>()) { value = withContext(Dispatchers.IO) { GrabadorEscritorio.dispositivos() } }
    var menu by remember { mutableStateOf(false) }
    Etiqueta(Res.string.esc_dispositivo)
    Box {
        OutlinedButton(onClick = { menu = true }, enabled = activo, modifier = Modifier.heightIn(min = 48.dp)) {
            val detalle = actual?.let { n -> dispositivos.firstOrNull { it.nombre == n } }
            Text(detalle?.let { stringResource(Res.string.esc_dispositivo_detalle, it.nombre, it.descripcion) } ?: actual
                ?: stringResource(Res.string.esc_dispositivo_sistema))
            Icon(Icons.Rounded.ArrowDropDown, null)
        }
        DropdownMenu(menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(text = { Text(stringResource(Res.string.esc_dispositivo_sistema)) }, onClick = { menu = false; alElegir(null) })
            dispositivos.forEach { d ->
                DropdownMenuItem(text = { Text(stringResource(Res.string.esc_dispositivo_detalle, d.nombre, d.descripcion)) }, onClick = { menu = false; alElegir(d.nombre) })
            }
        }
    }
}

@Composable
private fun textoKhz(hz: Int): String = stringResource(Res.string.esc_khz, Formato.decimal(hz / 1000.0, if (hz % 1000 == 0) 0 else 1))

@Composable
internal fun Etiqueta(t: StringResource) { Text(stringResource(t), style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 4.dp)) }

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun <T> Chips(
    opciones: List<Pair<T, StringResource?>>, actual: T, activo: Boolean, nombre: ((T) -> String)? = null, alElegir: (T) -> Unit,
) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        opciones.forEach { (v, res) ->
            FilterChip(
                selected = v == actual, enabled = activo, onClick = { alElegir(v) },
                label = { Text(res?.let { stringResource(it) } ?: nombre?.invoke(v) ?: v.toString()) },
                modifier = Modifier.heightIn(min = 48.dp),
            )
        }
    }
}

@Composable
internal fun Interruptor(texto: String, activo: Boolean, habilitado: Boolean = true, alCambiar: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(activo, enabled = habilitado, role = Role.Switch, onValueChange = alCambiar),
        verticalAlignment = Alignment.CenterVertically) {
        Text(texto, Modifier.weight(1f))
        Switch(checked = activo, onCheckedChange = null, enabled = habilitado)
    }
}

@Composable
private fun TarjetaImportar(app: EstadoApp, modo: ModoUso) {
    val imp by app.importador.estado.collectAsState()
    val ambito = rememberCoroutineScope()
    var recortar by remember { mutableStateOf(false) }
    var eligiendo by remember { mutableStateOf(false) }
    var quitarInicio by remember { mutableStateOf("0") }
    var quitarFinal by remember { mutableStateOf("0") }
    val titulo = stringResource(Res.string.importar_titulo)
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(titulo, style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
            Text(stringResource(Res.string.esc_importar_desc), color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (!Ffmpeg.disponible()) Text(stringResource(Res.string.esc_ffmpeg_falta), color = MaterialTheme.colorScheme.error)
            if (modo.alMenos(ModoUso.MEDIO)) {
                Interruptor(stringResource(Res.string.importar_recortar), recortar) { recortar = it }
                if (recortar) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(quitarInicio, { quitarInicio = it.filter(Char::isDigit).take(6) }, label = { Text(stringResource(Res.string.importar_quitar_inicio)) },
                        singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(quitarFinal, { quitarFinal = it.filter(Char::isDigit).take(6) }, label = { Text(stringResource(Res.string.importar_quitar_final)) },
                        singleLine = true, modifier = Modifier.weight(1f))
                }
            }
            Button(
                onClick = {
                    eligiendo = true
                    ambito.launch {
                        val elegidos = try { withContext(Dispatchers.IO) { SelectorArchivos.elegirVarios(titulo, ImportadorEscritorio.EXTENSIONES) } }
                            finally { eligiendo = false }
                        val recorte = if (recortar && modo.alMenos(ModoUso.MEDIO))
                            Recorte((quitarInicio.toLongOrNull() ?: 0) * 1000, (quitarFinal.toLongOrNull() ?: 0) * 1000) else null
                        app.importador.importar(elegidos, recorte)
                    }
                },
                enabled = Ffmpeg.disponible() && !eligiendo,
                modifier = Modifier.heightIn(min = 48.dp),
            ) { Icon(Icons.Rounded.FileOpen, null); Spacer(Modifier.width(8.dp)); Text(stringResource(Res.string.importar_elegir)) }
            if (imp.activa) {
                LinearProgressIndicator(progress = { imp.hechos.toFloat() / imp.total.coerceAtLeast(1) }, modifier = Modifier.fillMaxWidth())
                Text(stringResource(Res.string.importar_progreso, imp.hechos + 1, imp.total, imp.actual))
            } else if (imp.terminada) {
                if (imp.importados > 0) Text(pluralStringResource(Res.plurals.importar_hechos, imp.importados, imp.importados))
                imp.errores.forEach { Text(stringResource(Res.string.importar_error, it), color = MaterialTheme.colorScheme.error) }
            }
        }
    }
}

/** Al terminar una grabación: nombre (propuesto) y acciones rápidas (Reproducir, Tratar, Transcribir, Hacerlo todo). */
@Composable
private fun DialogoGuardada(app: EstadoApp, alIr: (DestinoEscritorio) -> Unit) {
    val e by app.grabador.estado.collectAsState()
    val id = e.guardado ?: return
    val audio by remember(id) { app.bd.audioDao().observar(id) }.collectAsState(null)
    val a = audio ?: return
    var nombre by remember(id) { mutableStateOf(a.nombre) }
    val ambito = rememberCoroutineScope()
    val avisos = LocalAvisos.current
    val enMarcha = stringResource(Res.string.inicio_hacerlo_todo_en_marcha)
    fun guardarY(despues: () -> Unit) {
        ambito.launch {
            val limpio = nombre.trim()
            if (limpio.isNotEmpty() && limpio != a.nombre) app.bd.audioDao().renombrar(id, limpio)
            app.cambiarAudioActivo(id)
            app.grabador.olvidarResultado()
            despues()
        }
    }
    AlertDialog(
        onDismissRequest = { guardarY {} },
        title = { Text(stringResource(Res.string.guardada_titulo)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(nombre, { nombre = it.take(120) }, label = { Text(stringResource(Res.string.guardada_nombre)) }, singleLine = true,
                    modifier = Modifier.fillMaxWidth())
                Text(stringResource(Res.string.guardada_acciones), style = MaterialTheme.typography.labelLarge)
                @OptIn(ExperimentalLayoutApi::class)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AssistChip(onClick = { guardarY { app.reproducir(a.copy(nombre = nombre.trim().ifEmpty { a.nombre })) } },
                        label = { Text(stringResource(Res.string.accion_reproducir)) }, leadingIcon = { Icon(Icons.Rounded.PlayArrow, null) })
                    AssistChip(onClick = { guardarY { alIr(DestinoEscritorio.TRATAR) } }, label = { Text(stringResource(Res.string.destino_tratar)) })
                    AssistChip(onClick = { guardarY { alIr(DestinoEscritorio.TRANSCRIBIR) } }, label = { Text(stringResource(Res.string.destino_transcribir)) })
                    AssistChip(onClick = { guardarY { app.hacerloTodo(id); avisos(enMarcha.format(nombre.trim().ifEmpty { a.nombre })) } }, label = { Text(stringResource(Res.string.inicio_hacerlo_todo)) })
                }
            }
        },
        confirmButton = { TextButton(onClick = { guardarY {} }) { Text(stringResource(Res.string.accion_guardar)) } },
    )
}
