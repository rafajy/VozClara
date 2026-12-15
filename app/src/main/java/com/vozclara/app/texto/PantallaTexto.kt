package com.vozclara.app.texto

import android.content.ClipData
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Article
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.vozclara.app.R
import com.vozclara.app.comun.EstadoGlobal
import com.vozclara.app.comun.Formato
import com.vozclara.app.comun.ui.EstadoVacio
import com.vozclara.app.comun.ui.AccionVacio
import com.vozclara.app.comun.ui.LocalAvisos
import com.vozclara.app.comun.ui.PantallaSinAudioActivo
import com.vozclara.app.datos.bd.Segmento
import com.vozclara.app.datos.bd.Transcripcion
import com.vozclara.app.datos.bd.TranscripcionDao
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Texto agrupado en párrafos para mostrarlo (fase 05: texto plano; la pantalla completa llega en la fase 09). */
data class TextoMostrado(val transcripcion: Transcripcion, val parrafos: List<String>)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class TextoViewModel @Inject constructor(
    global: EstadoGlobal,
    dao: TranscripcionDao,
    private val modelos: com.vozclara.app.motores.modelos.GestorModelos,
    private val nube: com.vozclara.app.motores.nube.GestorNube,
) : ViewModel() {
    /** «Whisper Large v3 Turbo (q5_0)» en local; «Groq · whisper-large-v3-turbo» en la nube. */
    fun nombreModelo(t: Transcripcion): String =
        nube.proveedor(t.motor)?.let { "${it.nombre} · ${t.modelo}" } ?: modelos.modelo(t.modelo)?.nombre ?: t.modelo

    val texto: StateFlow<TextoMostrado?> = global.ajustes.map { it?.audioActivoId }.distinctUntilChanged()
        .flatMapLatest { id -> if (id == null) flowOf(null) else dao.observarActiva(id) }
        .flatMapLatest { t -> if (t == null) flowOf(null) else dao.observarSegmentos(t.id).map { TextoMostrado(t, Parrafos.agrupar(it)) } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
}

object Parrafos {
    /** Nuevo párrafo tras una pausa ≥ 1,5 s o cuando el párrafo pasa de ~600 caracteres y acaba en punto. */
    fun agrupar(segmentos: List<Segmento>): List<String> {
        val res = ArrayList<String>()
        val actual = StringBuilder()
        var finAnterior = -1L
        for (s in segmentos) {
            val pausa = finAnterior >= 0 && s.inicioMs - finAnterior >= 1500
            val largo = actual.length > 600 && actual.trimEnd().lastOrNull() in listOf('.', '?', '!')
            if (actual.isNotEmpty() && (pausa || largo)) { res += actual.toString().trim(); actual.clear() }
            if (actual.isNotEmpty()) actual.append(' ')
            actual.append(s.texto.trim())
            finAnterior = s.finMs
        }
        if (actual.isNotBlank()) res += actual.toString().trim()
        return res
    }
}

@Composable
fun PantallaTexto(alElegirAudio: () -> Unit, alGrabarImportar: () -> Unit, alTranscribir: () -> Unit = {}, vm: TextoViewModel = hiltViewModel()) {
    PantallaSinAudioActivo(
        icono = Icons.AutoMirrored.Rounded.Article,
        texto = stringResource(R.string.vacio_texto),
        alElegirAudio = alElegirAudio,
        alGrabarImportar = alGrabarImportar,
    ) { _ -> ContenidoTexto(vm, alTranscribir) }
}

@Composable
private fun ColumnScope.ContenidoTexto(vm: TextoViewModel, alTranscribir: () -> Unit) {
    val texto by vm.texto.collectAsStateWithLifecycle()
    val t = texto
    if (t == null) {
        EstadoVacio(
            icono = Icons.AutoMirrored.Rounded.Article,
            titulo = stringResource(R.string.texto_sin_transcripcion),
            texto = stringResource(R.string.texto_sin_transcripcion_desc),
            modifier = Modifier.weight(1f),
            acciones = listOf(AccionVacio(stringResource(R.string.accion_transcribir), alTranscribir)),
        )
        return
    }
    val contexto = LocalContext.current
    val portapapeles = LocalClipboard.current
    val alcance = rememberCoroutineScope()
    val avisos = LocalAvisos.current
    val recursos = LocalResources.current
    val completo = t.parrafos.joinToString("\n\n")
    LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(R.string.texto_origen, vm.nombreModelo(t.transcripcion), Formato.fecha(t.transcripcion.creadaEn)).let { origen ->
                        if (t.transcripcion.tipo == Transcripcion.TIPO_VIVO) stringResource(R.string.texto_origen_con_tipo, origen, stringResource(R.string.transcripcion_tipo_vivo)) else origen
                    },
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(onClick = {
                        alcance.launch {
                            portapapeles.setClipEntry(ClipEntry(ClipData.newPlainText(recursos.getString(R.string.app_name), completo)))
                            avisos.mostrar(recursos.getString(R.string.texto_copiado))
                        }
                    }, modifier = Modifier.heightIn(min = 48.dp)) {
                        Icon(Icons.Rounded.ContentCopy, contentDescription = null)
                        Text(stringResource(R.string.copiar), Modifier.padding(start = 8.dp))
                    }
                    OutlinedButton(onClick = {
                        val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, completo)
                        contexto.startActivity(Intent.createChooser(i, null))
                    }, modifier = Modifier.heightIn(min = 48.dp)) {
                        Icon(Icons.Rounded.Share, contentDescription = null)
                        Text(stringResource(R.string.compartir), Modifier.padding(start = 8.dp))
                    }
                }
            }
        }
        if (t.parrafos.isEmpty()) item { Text(stringResource(R.string.texto_vacio_resultado), style = MaterialTheme.typography.bodyLarge) }
        items(t.parrafos) { p -> SelectionContainer { Text(p, style = MaterialTheme.typography.bodyLarge) } }
    }
}
