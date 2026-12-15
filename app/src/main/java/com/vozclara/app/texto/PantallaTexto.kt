package com.vozclara.app.texto

import android.content.ClipData
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardCapitalization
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
import com.vozclara.app.datos.bd.AudioDao
import com.vozclara.app.datos.bd.Hablante
import com.vozclara.app.datos.bd.HablanteDao
import com.vozclara.app.datos.bd.VozConocida
import com.vozclara.app.datos.archivos.ArchivosAudio
import com.vozclara.app.motores.hablantes.MotorHablantesLocal
import com.vozclara.app.motores.hablantes.VocesConocidas
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import java.io.File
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

/** Turno de un hablante: segmentos seguidos del mismo hablante. */
data class Bloque(val hablante: Hablante?, val inicioMs: Long, val texto: String)

/**
 * Texto agrupado en párrafos (sin hablantes) y en turnos (con hablantes) para mostrarlo
 * (fase 05: texto plano; fase 08: turnos; la pantalla completa llega en la fase 09).
 */
data class TextoMostrado(
    val transcripcion: Transcripcion, val parrafos: List<String>,
    val bloques: List<Bloque> = emptyList(), val hablantes: List<Hablante> = emptyList(),
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class TextoViewModel @Inject constructor(
    global: EstadoGlobal,
    private val dao: TranscripcionDao,
    private val hablanteDao: HablanteDao,
    private val hablantes: MotorHablantesLocal,
    private val audios: AudioDao,
    private val archivos: ArchivosAudio,
    private val modelos: com.vozclara.app.motores.modelos.GestorModelos,
    private val nube: com.vozclara.app.motores.nube.GestorNube,
) : ViewModel() {
    /** «Whisper Large v3 Turbo (q5_0)» en local; «Groq · whisper-large-v3-turbo» en la nube. */
    fun nombreModelo(t: Transcripcion): String =
        nube.proveedor(t.motor)?.let { "${it.nombre} · ${t.modelo}" } ?: modelos.modelo(t.modelo)?.nombre ?: t.modelo

    val texto: StateFlow<TextoMostrado?> = global.ajustes.map { it?.audioActivoId }.distinctUntilChanged()
        .flatMapLatest { id -> if (id == null) flowOf(null) else dao.observarActiva(id) }
        .flatMapLatest { t ->
            if (t == null) flowOf(null)
            else combine(dao.observarSegmentos(t.id), hablanteDao.observar(t.id)) { segs, hs ->
                TextoMostrado(t, Parrafos.agrupar(segs), if (t.conHablantes) Parrafos.turnos(segs, hs) else emptyList(), hs)
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Mensajes del registro de voces (para el aviso inferior). */
    private val _mensaje = MutableStateFlow<Int?>(null)
    val mensaje: StateFlow<Int?> = _mensaje.asStateFlow()
    fun mensajeVisto() { _mensaje.value = null }

    fun renombrar(h: Hablante, nombre: String) {
        val limpio = nombre.trim().take(60)
        if (limpio.isEmpty()) return
        viewModelScope.launch { hablanteDao.renombrar(h.id, limpio) }
    }

    /** true si la huella de voz está descargada (hace falta para guardar voces conocidas). */
    fun puedeRegistrar(): Boolean = hablantes.disponible()

    /**
     * Guarda la voz de [h] como voz conocida con [nombre]: junta hasta 30 s de sus turnos más largos (hacen falta 10 s)
     * y calcula su huella. El hablante pasa a llamarse así.
     */
    fun guardarVoz(t: Transcripcion, h: Hablante, nombre: String) {
        val limpio = nombre.trim().take(60)
        if (limpio.isEmpty()) return
        viewModelScope.launch {
            val segs = dao.segmentos(t.id).filter { it.hablanteId == h.id }
            val voz = segs.sumOf { it.finMs - it.inicioMs }
            if (voz < VOZ_MINIMA_MS) { _mensaje.value = R.string.voz_muestra_corta; return@launch }
            val audio = audios.obtener(t.audioId) ?: return@launch
            val wav = File(archivos.carpeta(audio.id), ArchivosAudio.NOMBRE_PCM16K)
            if (!wav.isFile) { _mensaje.value = R.string.voz_sin_audio; return@launch }
            val r = runCatching {
                val tramos = segs.sortedByDescending { it.finMs - it.inicioMs }.map { it.inicioMs to it.finMs }
                val huella = hablantes.huellaDeTramos(wav, tramos)
                val vozId = hablanteDao.insertarVoz(
                    VozConocida(
                        nombre = limpio, huella = VocesConocidas.codificar(huella),
                        modelo = modelos.huella?.id.orEmpty(), muestraRuta = audio.nombre, muestraMs = minOf(voz, 30_000),
                    ),
                )
                hablanteDao.asociarVoz(h.id, vozId, limpio)
            }
            _mensaje.value = if (r.isSuccess) R.string.voz_guardada else R.string.voz_error
        }
    }

    companion object { const val VOZ_MINIMA_MS = 10_000L }
}

object Parrafos {
    /** Turnos: segmentos seguidos del mismo hablante (un turno muy largo se parte en una pausa ≥ 1,5 s). */
    fun turnos(segmentos: List<Segmento>, hablantes: List<Hablante>): List<Bloque> {
        val porId = hablantes.associateBy { it.id }
        val res = ArrayList<Bloque>()
        var actual: Bloque? = null
        var finAnterior = -1L
        for (s in segmentos) {
            val h = s.hablanteId?.let { porId[it] }
            val a = actual
            val largo = a != null && a.texto.length > 900 && finAnterior >= 0 && s.inicioMs - finAnterior >= 1500
            if (a != null && a.hablante?.id == h?.id && !largo) {
                actual = a.copy(texto = a.texto + " " + s.texto.trim())
            } else {
                a?.let { res += it }
                actual = Bloque(h, s.inicioMs, s.texto.trim())
            }
            finAnterior = s.finMs
        }
        actual?.let { res += it }
        return res
    }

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
    val conHablantes = t.bloques.isNotEmpty()
    var verHablantes by rememberSaveable { mutableStateOf(true) }
    val mostrarTurnos = conHablantes && verHablantes
    val completo = if (mostrarTurnos) t.bloques.joinToString("\n\n") { b -> (b.hablante?.nombre?.let { "$it: " } ?: "") + b.texto }
        else t.parrafos.joinToString("\n\n")
    var editando by remember { mutableStateOf<Hablante?>(null) }
    val mensaje by vm.mensaje.collectAsStateWithLifecycle()
    mensaje?.let { m -> LaunchedEffect(m) { avisos.mostrar(recursos.getString(m)); vm.mensajeVisto() } }
    editando?.let { h ->
        DialogoHablante(h, puedeRegistrar = vm.puedeRegistrar(),
            alRenombrar = { vm.renombrar(h, it); editando = null },
            alGuardarVoz = { vm.guardarVoz(t.transcripcion, h, it); editando = null },
            alCerrar = { editando = null })
    }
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
                    if (conHablantes) {
                        FilterChip(selected = verHablantes, onClick = { verHablantes = !verHablantes },
                            label = { Text(stringResource(R.string.texto_ver_hablantes)) },
                            leadingIcon = { Icon(Icons.Rounded.Groups, contentDescription = null) },
                            modifier = Modifier.heightIn(min = 48.dp))
                    }
                }
            }
        }
        if (t.parrafos.isEmpty()) item { Text(stringResource(R.string.texto_vacio_resultado), style = MaterialTheme.typography.bodyLarge) }
        if (mostrarTurnos) items(t.bloques) { b -> TurnoDeHablante(b) { b.hablante?.takeIf { h -> !h.varios }?.let { editando = it } } }
        else items(t.parrafos) { p -> SelectionContainer { Text(p, style = MaterialTheme.typography.bodyLarge) } }
    }
}

/** Turno con el nombre (en su color, tocable para renombrar o guardar la voz) y una marca lateral del mismo color. */
@Composable
private fun TurnoDeHablante(b: Bloque, alTocarNombre: () -> Unit) {
    val color = b.hablante?.let { Color(it.colorArgb) } ?: MaterialTheme.colorScheme.outline
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
        Box(Modifier.width(4.dp).fillMaxHeight().background(color, RoundedCornerShape(2.dp)))
        Column(Modifier.padding(start = 12.dp).weight(1f)) {
            val nombre = b.hablante?.nombre ?: stringResource(R.string.hablante_desconocido)
            val accion = stringResource(R.string.hablante_editar)
            Row(
                Modifier.heightIn(min = 48.dp).clickable(enabled = b.hablante?.varios == false, onClickLabel = accion, onClick = alTocarNombre),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // El color del hablante va en la barra y en el punto; el nombre, en el color de texto (contraste AA).
                Box(Modifier.size(10.dp).background(color, CircleShape))
                Text(nombre, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(start = 8.dp, end = 8.dp))
                Text(Formato.duracion(b.inicioMs), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            SelectionContainer { Text(b.texto, style = MaterialTheme.typography.bodyLarge) }
        }
    }
}

/** Renombrar un hablante o guardar su voz como voz conocida (para reconocerla en otros audios). */
@Composable
private fun DialogoHablante(h: Hablante, puedeRegistrar: Boolean, alRenombrar: (String) -> Unit, alGuardarVoz: (String) -> Unit, alCerrar: () -> Unit) {
    var nombre by rememberSaveable(h.id) { mutableStateOf(h.nombre) }
    AlertDialog(
        onDismissRequest = alCerrar,
        title = { Text(stringResource(R.string.hablante_dialogo_titulo)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = nombre, onValueChange = { nombre = it.take(60) }, singleLine = true,
                    label = { Text(stringResource(R.string.hablante_nombre)) },
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words), modifier = Modifier.fillMaxWidth())
                if (h.vozConocidaId == null) {
                    Text(stringResource(if (puedeRegistrar) R.string.hablante_guardar_voz_desc else R.string.hablante_guardar_voz_sin_huella),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (puedeRegistrar && h.vozConocidaId == null) {
                    OutlinedButton(onClick = { alGuardarVoz(nombre) }, enabled = nombre.isNotBlank(), modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.hablante_guardar_voz))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { alRenombrar(nombre) }, enabled = nombre.isNotBlank()) { Text(stringResource(R.string.renombrar)) } },
        dismissButton = { TextButton(onClick = alCerrar) { Text(stringResource(R.string.cancelar)) } },
    )
}
