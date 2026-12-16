package com.vozclara.app.ajustes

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
fun PantallaAjustes(alAbrir: (SeccionAjustes) -> Unit, vm: AjustesViewModel = hiltViewModel()) {
    LazyColumn(Modifier.fillMaxSize()) {
        items(SeccionAjustes.entries) { s ->
            ListItem(
                leadingContent = { Icon(s.icono, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
                supportingContent = { Text(stringResource(s.descripcion)) },
                modifier = Modifier.clickable(role = Role.Button) { alAbrir(s) },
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
fun PantallaSeccionAjustes(seccion: SeccionAjustes, vm: AjustesViewModel = hiltViewModel()) {
    val ajustes by vm.ajustes.collectAsStateWithLifecycle()
    val a = ajustes ?: Ajustes()
    when (seccion) {
        SeccionAjustes.APARIENCIA -> Column(Modifier.verticalScroll(rememberScrollState())) {
            Cabecera(stringResource(R.string.ajustes_tema))
            Column(Modifier.selectableGroup()) {
                listOf(
                    TemaApp.SISTEMA to R.string.tema_sistema,
                    TemaApp.CLARO to R.string.tema_claro,
                    TemaApp.OSCURO to R.string.tema_oscuro,
                ).forEach { (t, res) ->
                    OpcionRadio(stringResource(res), null, a.tema == t) { vm.cambiarTema(t) }
                }
            }
            val soportado = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
            ListItem(
                supportingContent = {
                    Text(stringResource(if (soportado) R.string.ajustes_color_dinamico_desc else R.string.ajustes_color_dinamico_no))
                },
                trailingContent = { Switch(checked = a.colorDinamico && soportado, onCheckedChange = null, enabled = soportado) },
                modifier = Modifier.toggleable(
                    value = a.colorDinamico && soportado,
                    enabled = soportado,
                    role = Role.Switch,
                    onValueChange = { vm.cambiarColorDinamico(it) },
                )) { Text(stringResource(R.string.ajustes_color_dinamico)) }
        }
        SeccionAjustes.GENERALES -> Column(Modifier.verticalScroll(rememberScrollState())) {
            Cabecera(stringResource(R.string.ajustes_modo_defecto))
            Column(Modifier.selectableGroup()) {
                ModoUso.entries.forEach { m ->
                    OpcionRadio(stringResource(m.nombreRes()), stringResource(m.descripcionRes()), a.modoUso == m) { vm.cambiarModo(m) }
                }
            }
        }
        SeccionAjustes.MODELOS_VOZ -> SeccionModelosVoz()
        SeccionAjustes.MODELOS_HABLANTES -> SeccionModelosVoz(soloHablantes = true)
        SeccionAjustes.MODELOS_RESUMEN -> SeccionModelosResumen()
        SeccionAjustes.LABORATORIO -> SeccionLaboratorio(a, vm::cambiarAislarVoz, vm::cambiarSimulacion, vm::crearDatosPrueba, vm::quitarSimulados, vm::medirVivo)
        else -> EstadoVacio(
            icono = seccion.icono,
            titulo = stringResource(seccion.titulo),
            texto = stringResource(R.string.ajustes_seccion_vacia),
        )
    }
}

@Composable
private fun Cabecera(texto: String) {
    Text(
        texto,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier
            .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp)
            .semantics { heading() },
    )
}

@Composable
private fun OpcionRadio(titulo: String, descripcion: String?, seleccionado: Boolean, alElegir: () -> Unit) {
    ListItem(
        leadingContent = { RadioButton(selected = seleccionado, onClick = null) },
        supportingContent = descripcion?.let { { Text(it) } },
        modifier = Modifier.selectable(selected = seleccionado, role = Role.RadioButton, onClick = alElegir)) { Text(titulo) }
}
