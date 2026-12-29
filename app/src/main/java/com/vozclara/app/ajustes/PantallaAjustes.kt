package com.vozclara.app.ajustes

import androidx.compose.ui.semantics.selected
import androidx.compose.material3.ListItemDefaults
import android.os.Build
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vozclara.app.BuildConfig
import com.vozclara.app.R
import com.vozclara.app.comun.EstadoGlobal
import com.vozclara.app.comun.ModoUso
import com.vozclara.app.comun.TemaApp
import com.vozclara.app.comun.ui.EstadoVacio
import com.vozclara.app.comun.ui.descripcionRes
import com.vozclara.app.comun.ui.nombreRes
import com.vozclara.app.datos.ajustes.Ajustes
import com.vozclara.nativo.Nativo
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.launch

@HiltViewModel
class AjustesViewModel @Inject constructor(
    private val global: EstadoGlobal,
    private val audios: com.vozclara.app.datos.RepositorioAudios,
    private val audioDao: com.vozclara.app.datos.bd.AudioDao,
    private val medidor: com.vozclara.app.motores.asr.vivo.MedidorVivo,
) : ViewModel() {
    val ajustes = global.ajustes
    val versionNativo: String? = if (Nativo.disponible()) runCatching { Nativo.version() }.getOrNull() else null

    fun cambiarTema(t: TemaApp) = global.cambiarTema(t)
    fun cambiarColorDinamico(a: Boolean) = global.cambiarColorDinamico(a)
    fun cambiarModo(m: ModoUso) = global.cambiarModo(m)
    fun cambiarSimulacion(activa: Boolean, uri: String?) = global.cambiarSimulacion(activa, uri)
    fun cambiarAislarVoz(activa: Boolean) = global.cambiarAislarVoz(activa)
    fun cambiarApariencia(c: (com.vozclara.app.datos.ajustes.AjustesApariencia) -> com.vozclara.app.datos.ajustes.AjustesApariencia) = global.cambiarApariencia(c)
    fun cambiarProceso(c: (com.vozclara.app.datos.ajustes.AjustesProceso) -> com.vozclara.app.datos.ajustes.AjustesProceso) = global.cambiarProceso(c)
    fun cambiarRendimiento(c: (com.vozclara.app.datos.ajustes.AjustesRendimiento) -> com.vozclara.app.datos.ajustes.AjustesRendimiento) = global.cambiarRendimiento(c)
    fun cambiarGenerales(c: (com.vozclara.app.datos.ajustes.AjustesGenerales) -> com.vozclara.app.datos.ajustes.AjustesGenerales) = global.cambiarGenerales(c)
    fun cambiarGrabacion(c: (com.vozclara.app.captura.AjustesGrabacion) -> com.vozclara.app.captura.AjustesGrabacion) = global.cambiarGrabacion(c)
    fun cambiarHilos(h: Int) = global.cambiarTranscripcion { it.copy(hilos = h) }

    /** Laboratorio: audios de prueba con estados simulados para los filtros de Gestión. */
    fun crearDatosPrueba(alTerminar: (Boolean) -> Unit) {
        viewModelScope.launch { alTerminar(runCatching { audios.crearDatosPrueba() }.getOrDefault(false)) }
    }
    fun quitarSimulados() { viewModelScope.launch { audios.quitarEstadosSimulados() } }

    /** Laboratorio: mide whisper aislado sobre el audio activo (null = sin audio activo o sin modelo). */
    fun medirVivo(alTerminar: (String?) -> Unit) {
        viewModelScope.launch {
            val audio = global.ajustes.value?.audioActivoId?.let { audioDao.obtener(it) }
            alTerminar(audio?.let { runCatching { medidor.medir(it) }.getOrElse { e -> e.toString() } })
        }
    }
}

@Composable
fun PantallaAjustes(
    alAbrir: (SeccionAjustes) -> Unit,
    /** En dos paneles (PC): la sección abierta a la derecha, marcada en la lista. En el móvil, null. */
    seleccionada: SeccionAjustes? = null,
    vm: AjustesViewModel = hiltViewModel(),
) {
    val compacta = com.vozclara.app.comun.tema.LocalApariencia.current.compacta
    LazyColumn(Modifier.fillMaxSize()) {
        items(SeccionAjustes.entries) { s ->
            val marcada = s == seleccionada
            ListItem(
                leadingContent = { Icon(s.icono, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
                supportingContent = if (compacta) null else { { Text(stringResource(s.descripcion)) } },
                colors = if (marcada) ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.secondaryContainer) else ListItemDefaults.colors(),
                modifier = Modifier
                    .clickable(role = Role.Button) { alAbrir(s) }
                    // Solo en dos paneles (PC): en el móvil la lista no tiene selección y TalkBack no debe decir «no seleccionado».
                    .then(if (seleccionada != null) Modifier.semantics { selected = marcada } else Modifier),
            ) { Text(stringResource(s.titulo)) }
        }
        item {
            val nativo = vm.versionNativo?.let { stringResource(R.string.ajustes_nativo_ok, it) }
                ?: stringResource(R.string.ajustes_nativo_no)
            Text(
                stringResource(R.string.ajustes_version, BuildConfig.VERSION_NAME, nativo),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(16.dp),
            )
        }
    }
}

@Composable
fun PantallaSeccionAjustes(
    seccion: SeccionAjustes,
    alTrabajos: () -> Unit = {},
    alPapelera: () -> Unit = {},
    alSeccion: (SeccionAjustes) -> Unit = {},
    vm: AjustesViewModel = hiltViewModel(),
) {
    val ajustes by vm.ajustes.collectAsStateWithLifecycle()
    val a = ajustes ?: Ajustes()
    when (seccion) {
        SeccionAjustes.APARIENCIA -> SeccionApariencia(a, vm)
        SeccionAjustes.INFO_PROCESO -> SeccionInfoProceso(a, vm, alTrabajos)
        SeccionAjustes.GENERALES -> SeccionGenerales(a, vm, alPapelera)
        SeccionAjustes.MODELOS_VOZ -> SeccionModelosVoz()
        SeccionAjustes.MODELOS_HABLANTES -> SeccionModelosVoz(soloHablantes = true)
        SeccionAjustes.MODELOS_RESUMEN -> SeccionModelosResumen()
        SeccionAjustes.RENDIMIENTO_CONFIG -> SeccionRendimientoConfig(a, vm)
        SeccionAjustes.RENDIMIENTO_VOZ -> SeccionRendimientoVoz(a)
        SeccionAjustes.EVALUACION_MODELOS -> SeccionEvaluacionModelos()
        SeccionAjustes.LABORATORIO -> SeccionLaboratorio(a, vm::cambiarAislarVoz, vm::cambiarSimulacion, vm::crearDatosPrueba, vm::quitarSimulados, vm::medirVivo)
        SeccionAjustes.DIAGNOSTICO -> SeccionDiagnostico(alModelosVoz = { alSeccion(SeccionAjustes.MODELOS_VOZ) })
        SeccionAjustes.PRIVACIDAD -> SeccionPrivacidad(a)
        SeccionAjustes.ALMACENAMIENTO -> SeccionAlmacenamiento(a, alPapelera)
    }
}
