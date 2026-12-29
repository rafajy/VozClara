package com.vozclara.app.captura

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import com.vozclara.app.R
import com.vozclara.app.comun.ModoUso
import kotlin.math.roundToInt

/** Opciones de grabación según el modo de uso (tabla de §3 «Grabar»). En Simple todo es automático. */
@Composable
fun OpcionesGrabacion(
    modo: ModoUso,
    ajustes: AjustesGrabacion,
    habilitadas: Boolean,
    alCambiar: ((AjustesGrabacion) -> AjustesGrabacion) -> Unit,
) {
    var abiertas by rememberSaveable { mutableStateOf(false) }
    Card {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
            val estadoTexto = stringResource(if (abiertas) R.string.estado_desplegado else R.string.estado_plegado)
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clickable(enabled = modo != ModoUso.SIMPLE) { abiertas = !abiertas }
                    .semantics(mergeDescendants = true) { heading(); if (modo != ModoUso.SIMPLE) stateDescription = estadoTexto },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.Tune, contentDescription = null)
                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                    Text(stringResource(R.string.opciones_grabacion), style = MaterialTheme.typography.titleMedium)
                    Text(resumen(modo, ajustes), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (modo != ModoUso.SIMPLE) Icon(if (abiertas) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, contentDescription = null)
            }
            if (abiertas && modo != ModoUso.SIMPLE) {
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                if (!habilitadas) {
                    Text(stringResource(R.string.opciones_bloqueadas), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (modo == ModoUso.MEDIO) OpcionesMedio(ajustes, habilitadas, alCambiar) else OpcionesAvanzado(ajustes, habilitadas, alCambiar)
            }
        }
    }
}

@Composable
private fun resumen(modo: ModoUso, a: AjustesGrabacion): String {
    val c = a.efectiva(modo)
    return when (modo) {
        ModoUso.SIMPLE -> stringResource(R.string.opciones_resumen_simple)
        else -> stringResource(
            R.string.opciones_resumen,
            c.formato.etiqueta,
            khz(c.frecuencia),
            stringResource(if (c.canales == 2) R.string.canales_estereo else R.string.canales_mono),
        )
    }
}

@Composable
private fun OpcionesMedio(a: AjustesGrabacion, h: Boolean, cambiar: ((AjustesGrabacion) -> AjustesGrabacion) -> Unit) {
    FilaChips(
        stringResource(R.string.opcion_calidad),
        listOf(
            CalidadGrabacion.VOZ to stringResource(R.string.calidad_voz),
            CalidadGrabacion.ALTA to stringResource(R.string.calidad_alta),
            CalidadGrabacion.MAXIMA to stringResource(R.string.calidad_maxima),
        ),
        a.calidad, h,
    ) { v -> cambiar { it.copy(calidad = v) } }
    FilaChips(
        stringResource(R.string.opcion_microfono),
        listOf(false to stringResource(R.string.valor_auto), true to stringResource(R.string.micro_externo)),
        a.microExterno, h,
    ) { v -> cambiar { it.copy(microExterno = v) } }
    FilaChips(
        stringResource(R.string.opcion_ganancia),
        listOf(false to stringResource(R.string.valor_auto), true to stringResource(R.string.ganancia_manual)),
        a.gananciaManual, h,
    ) { v -> cambiar { it.copy(gananciaManual = v) } }
    if (a.gananciaManual) FilaGanancia(a, h, cambiar)
    FilaInterruptor(stringResource(R.string.opcion_parar_silencio), a.pararPorSilencio, h) { v -> cambiar { it.copy(pararPorSilencio = v) } }
}

@Composable
private fun OpcionesAvanzado(a: AjustesGrabacion, h: Boolean, cambiar: ((AjustesGrabacion) -> AjustesGrabacion) -> Unit) {
    FilaChips(stringResource(R.string.opcion_formato), FormatoGrabacion.entries.map { it to it.etiqueta }, a.formato, h) { v -> cambiar { it.copy(formato = v) } }
    FilaChips(
        stringResource(R.string.opcion_frecuencia),
        AjustesGrabacion.FRECUENCIAS.map { it to stringResource(R.string.valor_khz, khz(it)) },
        a.frecuencia, h,
    ) { v -> cambiar { it.copy(frecuencia = v) } }
    if (a.formato == FormatoGrabacion.WAV) {
        FilaChips(stringResource(R.string.opcion_bits), listOf(16 to "16", 24 to "24"), a.bits, h) { v -> cambiar { it.copy(bits = v) } }
    }
    FilaChips(
        stringResource(R.string.opcion_canales),
        listOf(1 to stringResource(R.string.canales_mono), 2 to stringResource(R.string.canales_estereo)),
        a.canales, h,
    ) { v -> cambiar { it.copy(canales = v) } }
    FilaChips(stringResource(R.string.opcion_fuente), FuenteMicrofono.entries.map { it to stringResource(it.etiqueta) }, a.fuente, h) { v -> cambiar { it.copy(fuente = v) } }
    FilaGanancia(a, h, cambiar)
    FilaInterruptor(stringResource(R.string.opcion_agc), a.agc, h) { v -> cambiar { it.copy(agc = v) } }
    FilaInterruptor(stringResource(R.string.opcion_supresion), a.supresionRuido, h) { v -> cambiar { it.copy(supresionRuido = v) } }
    FilaInterruptor(stringResource(R.string.opcion_parar_silencio), a.pararPorSilencio, h) { v -> cambiar { it.copy(pararPorSilencio = v) } }
    if (a.pararPorSilencio) {
        FilaDeslizador(
            stringResource(R.string.opcion_umbral_silencio, a.umbralSilencioDb.roundToInt().toString()),
            a.umbralSilencioDb, -70f..-20f, 49, h,
        ) { v -> cambiar { it.copy(umbralSilencioDb = v.roundToInt().toFloat()) } }
        FilaDeslizador(
            stringResource(R.string.opcion_minutos_silencio, a.minutosSilencio),
            a.minutosSilencio.toFloat(), 1f..30f, 28, h,
        ) { v -> cambiar { it.copy(minutosSilencio = v.roundToInt()) } }
    }
}

@Composable
private fun FilaGanancia(a: AjustesGrabacion, h: Boolean, cambiar: ((AjustesGrabacion) -> AjustesGrabacion) -> Unit) {
    val db = a.gananciaDb.roundToInt()
    FilaDeslizador(
        stringResource(R.string.opcion_ganancia_db, (if (db > 0) "+" else "") + db),
        a.gananciaDb, -12f..24f, 35, h,
    ) { v -> cambiar { it.copy(gananciaDb = v.roundToInt().toFloat()) } }
}

@Composable
internal fun <T> FilaChips(titulo: String, opciones: List<Pair<T, String>>, seleccion: T, habilitada: Boolean, alElegir: (T) -> Unit) {
    Column(Modifier.padding(vertical = 4.dp)) {
        Text(titulo, style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            opciones.forEach { (valor, texto) ->
                FilterChip(
                    selected = valor == seleccion,
                    onClick = { alElegir(valor) },
                    label = { Text(texto) },
                    enabled = habilitada,
                    modifier = Modifier.heightIn(min = 48.dp),
                )
            }
        }
    }
}

@Composable
private fun FilaDeslizador(texto: String, valor: Float, rango: ClosedFloatingPointRange<Float>, pasos: Int, habilitada: Boolean, alCambiar: (Float) -> Unit) {
    Column(Modifier.padding(vertical = 4.dp)) {
        Text(texto, style = MaterialTheme.typography.bodyLarge)
        Slider(
            value = valor.coerceIn(rango), onValueChange = alCambiar, valueRange = rango, steps = pasos, enabled = habilitada,
            modifier = Modifier.semantics { contentDescription = texto },
        )
    }
}

/** «48», «44,1» o «16» (kHz, con coma decimal como en español). */
internal fun khz(frecuencia: Int): String {
    val decimas = (frecuencia % 1000) / 100
    return if (decimas == 0) "${frecuencia / 1000}" else "${frecuencia / 1000},$decimas"
}

/** Fila con un texto y un interruptor (objetivo táctil de 48 dp; se lee como un único control). */
@Composable
fun FilaInterruptor(texto: String, valor: Boolean, habilitada: Boolean = true, alCambiar: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .semantics(mergeDescendants = true) { toggleableState = ToggleableState(valor) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(texto, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Switch(checked = valor, onCheckedChange = alCambiar, enabled = habilitada)
    }
}
