package com.vozclara.app.transcripcion

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vozclara.app.R
import com.vozclara.app.ajustes.AsistenteConectarGratis
import com.vozclara.app.ajustes.NubeViewModel
import com.vozclara.app.ajustes.nombreCalidad
import com.vozclara.app.motores.asr.MotivoSinNube
import com.vozclara.app.motores.nube.LogicaCupos
import com.vozclara.app.motores.nube.TipoProveedor
import androidx.compose.material3.AlertDialog
import com.vozclara.app.comun.Formato
import com.vozclara.app.comun.ModoUso
import com.vozclara.app.comun.ui.PantallaSinAudioActivo
import com.vozclara.app.datos.bd.AudioConEstado
import com.vozclara.app.datos.bd.Segmento
import com.vozclara.app.datos.bd.Trabajo
import com.vozclara.app.motores.asr.AjustesTranscripcion
import com.vozclara.app.motores.asr.MotorElegido
import com.vozclara.app.motores.hablantes.AjustesHablantes
import com.vozclara.app.motores.hablantes.PreajusteHablantes
import com.vozclara.app.motores.hablantes.PreajustesHablantes
import com.vozclara.app.motores.hablantes.Solapamiento
import com.vozclara.app.motores.modelos.CalidadAsr
import com.vozclara.app.motores.modelos.EstadoModelo
import com.vozclara.app.trabajos.ColaTrabajos
import com.vozclara.app.trabajos.TranscripcionWorker
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

@Composable
fun PantallaTranscripcion(
    alElegirAudio: () -> Unit,
    alGrabarImportar: () -> Unit,
    alVerTexto: () -> Unit = {},
    alAbrirModelos: () -> Unit = {},
    vm: TranscripcionViewModel = hiltViewModel(),
) {
    PantallaSinAudioActivo(
        icono = Icons.Rounded.Subtitles,
        texto = stringResource(R.string.vacio_transcribir),
        alElegirAudio = alElegirAudio,
        alGrabarImportar = alGrabarImportar,
    ) { audio -> ContenidoTranscribir(audio, vm, alVerTexto, alAbrirModelos) }
}

@Composable
private fun ColumnScope.ContenidoTranscribir(
    audio: AudioConEstado, vm: TranscripcionViewModel, alVerTexto: () -> Unit, alAbrirModelos: () -> Unit,
) {
    val modo by vm.modo.collectAsStateWithLifecycle()
    val a by vm.ajustes.collectAsStateWithLifecycle()
    val trabajo by vm.trabajo.collectAsStateWithLifecycle()
    val previa by vm.vistaPrevia.collectAsStateWithLifecycle()
    val activa by vm.activa.collectAsStateWithLifecycle()
    val aviso by vm.aviso.collectAsStateWithLifecycle()
    val estados by vm.estadosModelos.collectAsStateWithLifecycle()
    val sinNube by vm.sinNube.collectAsStateWithLifecycle()
    val conectados by vm.conectados.collectAsStateWithLifecycle()
    val ajustesNube by vm.ajustesNube.collectAsStateWithLifecycle()
    val duracion = audio.audio.duracionMs
    var asistente by rememberSaveable { mutableStateOf(false) }
    if (asistente) AsistenteConectarGratis(hiltViewModel<NubeViewModel>(), alCerrar = { asistente = false }, alVerTodos = alAbrirModelos)

    var fragmento by rememberSaveable(audio.audio.id) { mutableStateOf(false) }
    var desde by rememberSaveable(audio.audio.id) { mutableFloatStateOf(0f) }
    var hasta by rememberSaveable(audio.audio.id) { mutableFloatStateOf(1f) }

    Column(
        Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val t = trabajo
        if (t != null && t.activo) {
            TarjetaProgreso(t, previa, vm::nombreProveedor) { vm.cancelar(t) }
            return@Column
        }
        when {
            t?.estado == Trabajo.ERROR -> com.vozclara.app.comun.ui.TarjetaError(
                stringResource(R.string.transcribir_error_titulo), t.error, conDetalles = modo == ModoUso.AVANZADO,
                alReintentar = { vm.reintentar(t) },
            )
            t?.estado == Trabajo.CANCELADO -> TarjetaMensaje(stringResource(R.string.transcribir_cancelada), null)
        }
        if (activa != null) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.transcribir_lista), style = MaterialTheme.typography.titleMedium)
                    val tecnico by vm.resumenTecnico.collectAsStateWithLifecycle()
                    val durAudio by vm.duracionAudio.collectAsStateWithLifecycle()
                    if (tecnico) {
                        val t = activa!!
                        Text(
                            stringResource(R.string.transcribir_lista_detalle, vm.nombreModelo(t), Formato.duracion(t.duracionProcesoMs)),
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        val audioMs = (t.fragmentoFinMs ?: durAudio) - (t.fragmentoInicioMs ?: 0L)
                        if (t.duracionProcesoMs > 0 && audioMs > 0) {
                            Text(
                                stringResource(R.string.transcribir_tecnico_velocidad, Formato.decimal(audioMs.toDouble() / t.duracionProcesoMs, 1)),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    FilledTonalButton(onClick = alVerTexto, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.ver_texto)) }
                }
            }
        }

        aviso?.let { av ->
            when (av) {
                is AvisoTranscribir.FaltaModelo -> {
                    val e = estados[av.modelo.id] ?: EstadoModelo.NoDescargado
                    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(stringResource(if (av.hablantes) R.string.falta_huella_titulo else R.string.falta_modelo_titulo), style = MaterialTheme.typography.titleMedium)
                            Text(stringResource(if (av.hablantes) R.string.falta_huella_texto else R.string.falta_modelo_texto,
                                av.modelo.nombre, Formato.tamano(LocalContext.current, av.modelo.bytes)))
                            when (e) {
                                is EstadoModelo.Descargando -> LinearProgressIndicator(progress = { e.fraccion }, modifier = Modifier.fillMaxWidth())
                                EstadoModelo.Verificando, is EstadoModelo.EnCola -> LinearProgressIndicator(Modifier.fillMaxWidth())
                                EstadoModelo.Descargado -> Text(stringResource(R.string.falta_modelo_listo))
                                else -> Unit
                            }
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (e is EstadoModelo.NoDescargado || e is EstadoModelo.Error) {
                                    Button(onClick = { vm.descargar(av.modelo) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.modelo_descargar)) }
                                }
                                TextButton(onClick = alAbrirModelos, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.ver_modelos)) }
                            }
                        }
                    }
                }
                is AvisoTranscribir.NubeNoDisponible -> {
                    TarjetaMensaje(stringResource(R.string.nube_no_disponible_titulo), stringResource(textoSinNube(av.motivo)))
                    if (av.motivo == MotivoSinNube.SIN_CLAVES) {
                        FilledTonalButton(onClick = { asistente = true }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.nube_ir_ajustes)) }
                    }
                }
                is AvisoTranscribir.Privacidad -> AlertDialog(
                    onDismissRequest = vm::cerrarAviso,
                    title = { Text(stringResource(R.string.nube_privacidad_titulo)) },
                    text = { Text(stringResource(if (av.proveedores.any { it.entrenaConDatos }) R.string.nube_privacidad_texto else R.string.privacidad_aviso_envio_audio, av.proveedores.joinToString(", ") { it.nombre })) },
                    confirmButton = { TextButton(onClick = { vm.aceptarPrivacidad(av) }) { Text(stringResource(R.string.nube_privacidad_aceptar)) } },
                    dismissButton = { TextButton(onClick = vm::cerrarAviso) { Text(stringResource(R.string.cancelar)) } },
                )
                is AvisoTranscribir.Largo -> AlertDialog(
                    onDismissRequest = vm::cerrarAviso,
                    title = { Text(stringResource(R.string.largo_titulo)) },
                    text = {
                        val tiempo = textoTiempo(av.segundos)
                        Text(stringResource(R.string.largo_texto, tiempo) + if (av.hayNube) "\n\n" + stringResource(R.string.largo_nube) else "")
                    },
                    confirmButton = { TextButton(onClick = { vm.aceptarLargo(av) }) { Text(stringResource(R.string.largo_transcribir)) } },
                    dismissButton = { TextButton(onClick = vm::cerrarAviso) { Text(stringResource(R.string.cancelar)) } },
                )
            }
        }

        if (modo != ModoUso.SIMPLE) {
            OpcionesMedio(a, vm::cambiar, sinNube, alConectar = { asistente = true })
            if (a.motor != MotorElegido.LOCAL && sinNube == null) {
                OpcionesNube(modo, a.motor, ajustesNube.proveedor, conectados) { id -> vm.cambiarNube { it.copy(proveedor = id) } }
            }
            if (duracion > 2_000) {
                FilaInterruptor(stringResource(R.string.opcion_fragmento), stringResource(R.string.opcion_fragmento_desc), fragmento) { fragmento = it }
                if (fragmento) {
                    val textoFragmento = stringResource(R.string.opcion_fragmento)
                    RangeSlider(
                        value = desde..hasta,
                        onValueChange = { desde = it.start; hasta = it.endInclusive },
                        modifier = Modifier.padding(horizontal = 8.dp).semantics { contentDescription = textoFragmento },
                    )
                    Text(
                        stringResource(R.string.fragmento_rango, Formato.duracion((desde * duracion).toLong()), Formato.duracion((hasta * duracion).toLong())),
                        style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 8.dp),
                    )
                }
            }
        }
        if (modo == ModoUso.AVANZADO) OpcionesAvanzadas(a, vm, estados)
        if (modo != ModoUso.SIMPLE) OpcionesDeHablantes(modo, a.hablantes) { c -> vm.cambiar { it.copy(hablantes = c(it.hablantes)) } }

        Button(
            onClick = {
                if (fragmento && modo != ModoUso.SIMPLE) vm.transcribir((desde * duracion).toLong(), (hasta * duracion).toLong())
                else vm.transcribir()
            },
            modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp),
        ) {
            Icon(Icons.Rounded.Subtitles, contentDescription = null)
            Text(stringResource(if (activa != null) R.string.transcribir_otra_vez else R.string.accion_transcribir), Modifier.padding(start = 8.dp),
                style = MaterialTheme.typography.titleMedium)
        }
        Button(
            onClick = {
                if (fragmento && modo != ModoUso.SIMPLE) vm.transcribir((desde * duracion).toLong(), (hasta * duracion).toLong(), conHablantes = true)
                else vm.transcribir(conHablantes = true)
            },
            modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp),
        ) {
            Icon(Icons.Rounded.Groups, contentDescription = null)
            Text(stringResource(R.string.accion_transcribir_hablantes), Modifier.padding(start = 8.dp), style = MaterialTheme.typography.titleMedium)
        }
        val act = activa
        if (act != null) {
            OutlinedButton(onClick = vm::reconocerHablantes, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
                Icon(Icons.Rounded.Groups, contentDescription = null)
                Text(stringResource(if (act.conHablantes) R.string.accion_rehacer_hablantes else R.string.accion_anadir_hablantes), Modifier.padding(start = 8.dp))
            }
            Text(stringResource(R.string.accion_anadir_hablantes_desc), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun TarjetaProgreso(t: Trabajo, previa: List<Segmento>, nombreProveedor: (String) -> String, alCancelar: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val etapa = when {
                t.estado == Trabajo.EN_COLA -> stringResource(R.string.etapa_en_cola)
                t.etapa == ColaTrabajos.ETAPA_CANCELANDO -> stringResource(R.string.etapa_cancelando)
                t.etapa == TranscripcionWorker.ETAPA_PREPARANDO -> stringResource(R.string.etapa_preparando)
                t.etapa == TranscripcionWorker.ETAPA_CARGANDO -> stringResource(R.string.etapa_cargando)
                t.etapa == TranscripcionWorker.ETAPA_HABLANTES -> stringResource(R.string.etapa_hablantes)
                t.etapa.startsWith(TranscripcionWorker.ETAPA_NUBE) ->
                    stringResource(R.string.etapa_nube, nombreProveedor(t.etapa.removePrefix(TranscripcionWorker.ETAPA_NUBE)))
                t.etapa.startsWith(TranscripcionWorker.ETAPA_FUSION) ->
                    stringResource(R.string.etapa_fusion, t.etapa.removePrefix(TranscripcionWorker.ETAPA_FUSION))
                else -> stringResource(R.string.etapa_transcribiendo)
            }
            Text(etapa, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            LinearProgressIndicator(progress = { t.progreso }, modifier = Modifier.fillMaxWidth())
            val pct = (t.progreso * 100).roundToInt()
            Text(
                t.restanteS?.let { stringResource(R.string.progreso_restante, pct, textoTiempo(it)) } ?: stringResource(R.string.progreso_pct, pct),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
            if (previa.isNotEmpty()) {
                Text(stringResource(R.string.vista_previa), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                Text(previa.takeLast(8).joinToString(" ") { it.texto }, style = MaterialTheme.typography.bodyLarge)
            }
            OutlinedButton(onClick = alCancelar, enabled = t.etapa != ColaTrabajos.ETAPA_CANCELANDO, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(R.string.cancelar))
            }
        }
    }
}

@Composable
private fun TarjetaMensaje(titulo: String, texto: String?, error: Boolean = false) {
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = if (error) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(titulo, style = MaterialTheme.typography.titleSmall)
            if (!texto.isNullOrBlank()) Text(texto, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun OpcionesMedio(
    a: AjustesTranscripcion, cambiar: ((AjustesTranscripcion) -> AjustesTranscripcion) -> Unit, sinNube: MotivoSinNube?, alConectar: () -> Unit,
) {
    Titulo(stringResource(R.string.opcion_motor))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(MotorElegido.AUTOMATICO to R.string.motor_automatico, MotorElegido.LOCAL to R.string.motor_local, MotorElegido.NUBE to R.string.motor_nube)
            .forEach { (m, res) ->
                // Sin claves (o en modo solo local) «Nube» queda deshabilitada y se explica por qué debajo.
                val habilitado = m != MotorElegido.NUBE || sinNube == null
                FilterChip(selected = a.motor == m && habilitado, onClick = { cambiar { it.copy(motor = m) } }, label = { Text(stringResource(res)) },
                    enabled = habilitado, modifier = Modifier.heightIn(min = 48.dp))
            }
    }
    if (sinNube != null) {
        Text(stringResource(textoSinNube(sinNube)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (sinNube == MotivoSinNube.SIN_CLAVES) {
            TextButton(onClick = alConectar, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.nube_ir_ajustes)) }
        }
    }
    Titulo(stringResource(R.string.opcion_calidad))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        CalidadAsr.entries.forEach { c ->
            FilterChip(selected = a.calidad == c, onClick = { cambiar { it.copy(calidad = c) } },
                label = { Text(stringResource(nombreCalidad(c))) }, modifier = Modifier.heightIn(min = 48.dp))
        }
    }
    // Estado local + guardado con retardo: escribir directamente en DataStore hacía saltar el cursor.
    var vocabulario by rememberSaveable { mutableStateOf(a.vocabulario) }
    LaunchedEffect(vocabulario) {
        delay(400)
        if (vocabulario != a.vocabulario) cambiar { it.copy(vocabulario = vocabulario) }
    }
    OutlinedTextField(
        value = vocabulario,
        onValueChange = { v -> vocabulario = v.take(500) },
        label = { Text(stringResource(R.string.opcion_vocabulario)) },
        supportingText = { Text(stringResource(R.string.opcion_vocabulario_desc)) },
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        modifier = Modifier.fillMaxWidth(),
    )
    FilaInterruptor(stringResource(R.string.opcion_muletillas), stringResource(R.string.opcion_muletillas_desc), a.quitarMuletillas) { v ->
        cambiar { it.copy(quitarMuletillas = v) }
    }
    FilaInterruptor(stringResource(R.string.opcion_numeros), stringResource(if (a.numerosEnCifras) R.string.opcion_numeros_cifras else R.string.opcion_numeros_letras),
        a.numerosEnCifras) { v -> cambiar { it.copy(numerosEnCifras = v) } }
    FilaInterruptor(stringResource(R.string.opcion_fuente_tratado), stringResource(R.string.opcion_fuente_tratado_desc), a.usarTratado) { v ->
        cambiar { it.copy(usarTratado = v) }
    }
}

/** Medio: qué servicio se usará y cuánto le queda hoy. Avanzado y «Nube»: elegir el servicio exacto. */
@Composable
private fun OpcionesNube(modo: ModoUso, motor: MotorElegido, exacto: String?, conectados: List<ProveedorConUso>, alElegir: (String?) -> Unit) {
    if (conectados.isEmpty()) return
    if (modo == ModoUso.AVANZADO && motor == MotorElegido.NUBE) {
        com.vozclara.app.comun.CampoSelectorModelo(
            stringResource(R.string.nube_proveedor),
            listOf(com.vozclara.app.comun.OpcionModelo(null, stringResource(R.string.motor_automatico))) + conectados.map { c ->
                com.vozclara.app.comun.OpcionModelo(
                    c.proveedor.id, c.proveedor.nombre, stringResource(textoTipo(c.proveedor.tipo)),
                    aviso = if (LogicaCupos.agotado(c.proveedor, c.uso)) stringResource(R.string.nube_agotado_hoy) else null,
                )
            },
            exacto?.takeIf { e -> conectados.any { it.proveedor.id == e } },
            modifier = Modifier.padding(vertical = 8.dp),
        ) { alElegir(it) }
    }
    val elegido = conectados.firstOrNull { it.proveedor.id == exacto && modo == ModoUso.AVANZADO && motor == MotorElegido.NUBE }
        ?: conectados.firstOrNull { !LogicaCupos.agotado(it.proveedor, it.uso) } ?: conectados.first()
    val p = elegido.proveedor
    val partes = buildList {
        add(stringResource(R.string.nube_se_usara, stringResource(R.string.nube_etiqueta_chip, p.nombre, stringResource(textoTipo(p.tipo)))))
        if (LogicaCupos.agotado(p, elegido.uso)) add(stringResource(R.string.nube_agotado_hoy))
        else LogicaCupos.audioRestanteS(p, elegido.uso)?.let { add(stringResource(R.string.nube_uso_queda, Formato.duracion(it * 1000))) }
    }
    Text(partes.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

private fun textoSinNube(m: MotivoSinNube): Int = when (m) {
    MotivoSinNube.SOLO_LOCAL -> R.string.nube_solo_local
    MotivoSinNube.SIN_CLAVES -> R.string.nube_sin_claves
    MotivoSinNube.AGOTADOS -> R.string.nube_agotados
    MotivoSinNube.SIN_RED -> R.string.nube_sin_red
}

private fun textoTipo(t: TipoProveedor): Int = when (t) {
    TipoProveedor.GRATIS -> R.string.nube_tipo_gratis
    TipoProveedor.CREDITO -> R.string.nube_tipo_credito
    TipoProveedor.PAGO -> R.string.nube_tipo_pago
}

@Composable
private fun OpcionesAvanzadas(a: AjustesTranscripcion, vm: TranscripcionViewModel, estados: Map<String, EstadoModelo>) {
    val automatico = stringResource(R.string.modelo_segun_calidad)
    val grupoRapidos = stringResource(R.string.grupo_modelos_rapidos)
    // Corrección 11: campo con hoja (búsqueda, grupos, solo descargados) en vez de una fila de chips por modelo.
    com.vozclara.app.comun.CampoSelectorModelo(
        stringResource(R.string.opcion_modelo_exacto),
        // «Automático» siempre arriba; después los de sherpa-onnx (más rápidos) y luego Whisper.
        listOf(com.vozclara.app.comun.OpcionModelo(null, automatico, grupo = stringResource(R.string.grupo_automatico))) +
            vm.catalogo.map { m -> com.vozclara.app.comun.TextosModelo.opcion(m, estados[m.id] is EstadoModelo.Descargado) }
                .sortedBy { o -> if (o.grupo == grupoRapidos) 0 else 1 },
        a.modelo,
        modifier = Modifier.padding(vertical = 8.dp),
    ) { id -> vm.cambiar { c -> val m = vm.catalogo.firstOrNull { it.id == id }; if (m == null) c.copy(modelo = null) else c.copy(modelo = m.id, calidad = m.calidad) } }
    Deslizador(stringResource(R.string.opcion_haz), if (a.haz == 0) automatico else a.haz.toString(), a.haz.toFloat(), 0f..8f, 7) { v ->
        vm.cambiar { it.copy(haz = v.roundToInt()) }
    }
    Deslizador(stringResource(R.string.opcion_temperatura), "%.2f".format(a.temperatura), a.temperatura, 0f..1f, 9) { v ->
        vm.cambiar { it.copy(temperatura = (v * 10).roundToInt() / 10f) }
    }
    Deslizador(stringResource(R.string.opcion_umbral_no_voz), "%.2f".format(a.umbralNoVoz), a.umbralNoVoz, 0f..1f, 19) { v ->
        vm.cambiar { it.copy(umbralNoVoz = (v * 20).roundToInt() / 20f) }
    }
    Deslizador(stringResource(R.string.opcion_hilos), if (a.hilos == 0) automatico else a.hilos.toString(), a.hilos.toFloat(), 0f..8f, 7) { v ->
        vm.cambiar { it.copy(hilos = v.roundToInt()) }
    }
    Deslizador(stringResource(R.string.opcion_max_segmento), if (a.maxLongitudSegmento == 0) stringResource(R.string.sin_limite) else a.maxLongitudSegmento.toString(),
        a.maxLongitudSegmento.toFloat(), 0f..200f, 19) { v -> vm.cambiar { it.copy(maxLongitudSegmento = (v / 10).roundToInt() * 10) } }
    Text(stringResource(R.string.vad_pronto), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    OpcionesFusion(a, vm, estados)
}

/**
 * Corrección 16: transcripción fusionada. Se eligen hasta 3 modelos descargados más: el audio se transcribe con cada uno
 * y en cada palabra se queda la que dicen más modelos (las palabras en inglés se cambian por la de otro modelo).
 */
@Composable
private fun OpcionesFusion(a: AjustesTranscripcion, vm: TranscripcionViewModel, estados: Map<String, EstadoModelo>) {
    val base = vm.modeloBase(a)
    val candidatos = vm.catalogo.filter { estados[it.id] is EstadoModelo.Descargado && it.id != base }
    val elegidos = a.fusion.filter { id -> candidatos.any { it.id == id } }
    Titulo(stringResource(R.string.fusion_titulo))
    Text(stringResource(R.string.fusion_desc, com.vozclara.app.motores.asr.SelectorMotores.MAX_FUSION),
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (candidatos.isEmpty()) Text(stringResource(R.string.fusion_sin_modelos), style = MaterialTheme.typography.bodySmall)
    candidatos.forEach { m ->
        val marcado = m.id in elegidos
        val puede = marcado || elegidos.size < com.vozclara.app.motores.asr.SelectorMotores.MAX_FUSION
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(marcado, enabled = puede, role = Role.Checkbox) { si ->
                vm.cambiar { c -> c.copy(fusion = if (si) (c.fusion + m.id).distinct() else c.fusion - m.id) }
            },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            androidx.compose.material3.Checkbox(checked = marcado, onCheckedChange = null, enabled = puede)
            Column(Modifier.padding(start = 12.dp)) {
                Text(m.nombre, style = MaterialTheme.typography.bodyLarge)
                Text(com.vozclara.app.comun.TextosModelo.detalle(m), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    if (elegidos.isNotEmpty()) Text(pluralStringResource(R.plurals.fusion_aviso_tiempo, elegidos.size + 1, elegidos.size + 1),
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
}

@Composable
private fun Titulo(texto: String) {
    Text(texto, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.semantics { heading() })
}

@Composable
private fun FilaInterruptor(titulo: String, descripcion: String, valor: Boolean, alCambiar: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).toggleable(valor, role = Role.Switch, onValueChange = alCambiar),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(titulo, style = MaterialTheme.typography.bodyLarge)
            Text(descripcion, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = valor, onCheckedChange = null)
    }
}

@Composable
private fun Deslizador(titulo: String, valorTexto: String, valor: Float, rango: ClosedFloatingPointRange<Float>, pasos: Int, alCambiar: (Float) -> Unit) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(titulo, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            Text(valorTexto, style = MaterialTheme.typography.bodyMedium)
        }
        Slider(value = valor, onValueChange = alCambiar, valueRange = rango, steps = pasos,
            modifier = Modifier.semantics { contentDescription = titulo; stateDescription = valorTexto })
    }
}

/** Opciones de hablantes. Medio: número y preajuste. Avanzado: además sensibilidad, rango, turno mínimo, solapamiento. */
@Composable
private fun OpcionesDeHablantes(modo: ModoUso, h: AjustesHablantes, cambiar: ((AjustesHablantes) -> AjustesHablantes) -> Unit) {
    Titulo(stringResource(R.string.opciones_hablantes))
    val automatico = stringResource(R.string.motor_automatico)
    Deslizador(stringResource(R.string.opcion_num_hablantes), if (h.numero == 0) automatico else h.numero.toString(), h.numero.toFloat(), 0f..10f, 9) { v ->
        cambiar { it.copy(numero = v.roundToInt()) }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(
            PreajusteHablantes.REDUCIR to R.string.preajuste_reducir,
            PreajusteHablantes.EQUILIBRADO to R.string.preajuste_equilibrado,
            PreajusteHablantes.SEPARAR to R.string.preajuste_separar,
        ).forEach { (p, res) ->
            // Elegir un preajuste vuelve a sus valores (sensibilidad y turno mínimo).
            FilterChip(selected = h.preajuste == p, onClick = { cambiar { it.copy(preajuste = p, sensibilidad = null, turnoMinimoMs = null) } },
                label = { Text(stringResource(res)) }, modifier = Modifier.heightIn(min = 48.dp))
        }
    }
    Text(stringResource(when (h.preajuste) {
        PreajusteHablantes.REDUCIR -> R.string.preajuste_reducir_desc
        PreajusteHablantes.EQUILIBRADO -> R.string.preajuste_equilibrado_desc
        PreajusteHablantes.SEPARAR -> R.string.preajuste_separar_desc
    }), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (modo != ModoUso.AVANZADO) return
    val sens = h.sensibilidad ?: PreajustesHablantes.sensibilidad(h.preajuste)
    Deslizador(stringResource(R.string.opcion_sensibilidad), sens.toString(), sens.toFloat(), 0f..100f, 19) { v ->
        cambiar { it.copy(sensibilidad = (v / 5).roundToInt() * 5) }
    }
    if (h.numero == 0) {
        val textoRango = stringResource(R.string.opcion_rango_hablantes)
        val min = h.minimo.coerceIn(0, 10)
        val max = (if (h.maximo == 0) 10 else h.maximo).coerceIn(min, 10)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(textoRango, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            Text(stringResource(R.string.rango_hablantes, if (min == 0) 1 else min, max), style = MaterialTheme.typography.bodyMedium)
        }
        RangeSlider(
            value = min.toFloat()..max.toFloat(), valueRange = 0f..10f, steps = 9,
            onValueChange = { r -> cambiar { it.copy(minimo = r.start.roundToInt(), maximo = r.endInclusive.roundToInt().let { m -> if (m >= 10) 0 else m }) } },
            modifier = Modifier.padding(horizontal = 8.dp).semantics { contentDescription = textoRango },
        )
    }
    val turno = h.turnoMinimoMs ?: PreajustesHablantes.turnoMinimoMs(h.preajuste)
    Deslizador(stringResource(R.string.opcion_turno_minimo), stringResource(R.string.segundos_decimal, turno / 1000f), turno.toFloat(), 0f..3000f, 29) { v ->
        cambiar { it.copy(turnoMinimoMs = (v / 100).roundToInt() * 100L) }
    }
    Titulo(stringResource(R.string.opcion_solapamiento))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(Solapamiento.DOMINANTE to R.string.solapamiento_dominante, Solapamiento.VARIOS to R.string.solapamiento_varios).forEach { (s, res) ->
            FilterChip(selected = h.solapamiento == s, onClick = { cambiar { it.copy(solapamiento = s) } }, label = { Text(stringResource(res)) },
                modifier = Modifier.heightIn(min = 48.dp))
        }
    }
    FilaInterruptor(stringResource(R.string.opcion_voces_conocidas), stringResource(R.string.opcion_voces_conocidas_desc), h.reconocerConocidas) { v ->
        cambiar { it.copy(reconocerConocidas = v) }
    }
}

/** «unas 2 h 10 min» / «unos 25 min» para avisos de tiempo. */
@Composable
fun textoTiempo(segundos: Long): String {
    androidx.compose.ui.platform.LocalConfiguration.current // se recompone si cambia el idioma
    return com.vozclara.app.trabajos.textoDuracion(androidx.compose.ui.platform.LocalContext.current, segundos)
}
