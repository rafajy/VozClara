package com.vozclara.app.ajustes

import android.app.ActivityManager
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vozclara.app.R
import com.vozclara.app.comun.Formato
import com.vozclara.app.comun.ModoUso
import com.vozclara.app.comun.alMenos
import com.vozclara.app.motores.modelos.EstadoModelo
import com.vozclara.app.motores.modelos.ModeloWhisper

/**
 * Ajustes › Modelos de resumen: Gemma para resumir en el móvil (descarga, predeterminado, borrar) y los servicios de
 * nube de resumen y chat con sus claves, modelos y cupos (05_MODELOS_IA.md §3 y §4.2).
 */
@Composable
fun SeccionModelosResumen(vm: ModelosVozViewModel = hiltViewModel(), nubeVm: NubeViewModel = hiltViewModel()) {
    val nube by nubeVm.ajustes.collectAsStateWithLifecycle()
    val configurados by nubeVm.configurados.collectAsStateWithLifecycle()
    val usos by nubeVm.usos.collectAsStateWithLifecycle()
    val estados by vm.estados.collectAsStateWithLifecycle()
    val ajustes by vm.ajustes.collectAsStateWithLifecycle()
    val modo by vm.modoUso.collectAsStateWithLifecycle()
    var asistente by rememberSaveable { mutableStateOf(false) }
    var borrar by remember { mutableStateOf<ModeloWhisper?>(null) }
    val contexto = LocalContext.current
    val ramGb = remember {
        val info = ActivityManager.MemoryInfo()
        contexto.getSystemService(ActivityManager::class.java).getMemoryInfo(info)
        info.totalMem / 1_000_000_000.0
    }
    val predeterminado = vm.llmPredeterminadoDe(ajustes?.resumen?.modeloLocal)
    // Los que piden ≥ 2,5 GB de RAM (E4B, Qwen3 4B…) solo con ≥ 12 GB de RAM (05_MODELOS_IA.md §3), salvo en Avanzado o
    // si ya están descargados.
    val modelos = vm.llm.filter {
        it.predeterminado || it.ramMb < 2_500 || ramGb >= 11.0 || modo.alMenos(ModoUso.AVANZADO) || estados[it.id] is EstadoModelo.Descargado
    }

    LazyColumn(Modifier.fillMaxWidth()) {
        item {
            Text(
                stringResource(R.string.modelos_resumen_local_titulo), style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp).semantics { heading() },
            )
            Text(
                stringResource(R.string.modelos_resumen_local_desc), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }
        items(modelos, key = { "llm_" + it.id }) { m ->
            TarjetaModelo(
                m = m, estado = estados[m.id] ?: EstadoModelo.NoDescargado, esPredeterminado = m.id == predeterminado,
                alDescargar = { vm.descargar(m.id) }, alCancelar = { vm.cancelar(m.id) }, alBorrar = { borrar = m },
                alPredeterminado = { vm.hacerLlmPredeterminado(m) },
                detalle = when {
                    m.predeterminado -> stringResource(R.string.modelo_llm_detalle, Formato.tamano(contexto, m.bytes), "%.0f".format(ramGb))
                    m.ramMb >= 2_500 && m.precision >= 3 -> stringResource(R.string.modelo_llm_detalle_grande, Formato.tamano(contexto, m.bytes), "%.0f".format(ramGb))
                    else -> com.vozclara.app.comun.TextosModelo.detalle(m)
                },
                // Corrección 14: con varios modelos, fichas plegables con sus avisos (contexto corto, licencia…).
                plegable = true, notas = com.vozclara.app.comun.TextosModelo.notas(m),
            )
        }
        ListaNube(nubeVm, nube, modo, configurados, usos, resumen = true) { asistente = true }
    }
    if (asistente) AsistenteConectarGratis(nubeVm, alCerrar = { asistente = false })
    borrar?.let { m ->
        AlertDialog(
            onDismissRequest = { borrar = null },
            title = { Text(stringResource(R.string.modelo_borrar_titulo, m.nombre)) },
            text = { Text(stringResource(R.string.modelo_borrar_texto, Formato.tamano(contexto, m.bytes))) },
            confirmButton = { TextButton(onClick = { vm.borrar(m.id); borrar = null }) { Text(stringResource(R.string.borrar)) } },
            dismissButton = { TextButton(onClick = { borrar = null }) { Text(stringResource(R.string.cancelar)) } },
        )
    }
}
