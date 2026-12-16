package com.vozclara.app.ajustes

import android.content.Intent
import androidx.core.net.toUri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.vozclara.app.R
import com.vozclara.app.comun.EstadoGlobal
import com.vozclara.app.comun.Formato
import com.vozclara.app.comun.ModoUso
import com.vozclara.app.comun.alMenos
import com.vozclara.app.motores.asr.SelectorMotores
import com.vozclara.app.motores.nube.AjustesNube
import com.vozclara.app.motores.nube.AlmacenClaves
import com.vozclara.app.motores.nube.Credenciales
import com.vozclara.app.motores.nube.EstadoUso
import com.vozclara.app.motores.nube.GestorNube
import com.vozclara.app.motores.nube.HttpNube
import com.vozclara.app.motores.nube.LogicaCupos
import com.vozclara.app.motores.nube.Proveedor
import com.vozclara.app.motores.nube.TipoErrorNube
import com.vozclara.app.motores.nube.TipoProveedor
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

/** Resultado de «Probar conexión». */
sealed interface Prueba {
    data object Probando : Prueba
    data object Ok : Prueba
    data class Fallo(val tipo: TipoErrorNube, val codigo: Int, val detalle: String) : Prueba
    /** La clave escrita tiene caracteres que no pueden ir en una cabecera HTTP: no se guarda. */
    data object ClaveNoValida : Prueba
}

@HiltViewModel
class NubeViewModel @Inject constructor(
    private val gestor: GestorNube,
    private val global: EstadoGlobal,
) : ViewModel() {
    val modo = global.modoUso
    val ajustes: StateFlow<AjustesNube> = global.ajustes.map { it?.nube ?: AjustesNube() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AjustesNube())
    val configurados: StateFlow<Set<String>> = gestor.claves.guardadas.map { gestor.configurados(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), gestor.configurados(gestor.claves.guardadas.value))
    val usos: StateFlow<Map<String, EstadoUso>> = gestor.usos().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())
    val pruebas = mutableStateMapOf<String, Prueba>()

    fun ordenados(a: AjustesNube): List<Proveedor> = SelectorMotores.ordenar(gestor.catalogo, a.copy(soloGratis = false))
    fun ordenadosResumen(a: AjustesNube): List<Proveedor> = com.vozclara.app.resumen.SelectorResumen.ordenar(gestor.catalogo, a.copy(soloGratis = false))
    fun proveedor(id: String) = gestor.proveedor(id)
    fun cambiar(cambio: (AjustesNube) -> AjustesNube) = global.cambiarNube(cambio)
    fun modelo(p: Proveedor, a: AjustesNube) = gestor.modelo(p, a)
    fun cuentaGuardada(p: Proveedor): String = gestor.claves.leer(AlmacenClaves.nombreCuenta(p.id)).orEmpty()

    /** Guarda lo escrito (lo vacío no cambia lo guardado) y prueba la conexión. */
    fun guardarYProbar(p: Proveedor, clave: String, cuenta: String?) {
        if ((clave.isNotEmpty() && !HttpNube.claveValida(clave)) || (!cuenta.isNullOrEmpty() && !HttpNube.claveValida(cuenta))) {
            pruebas[p.id] = Prueba.ClaveNoValida
            return
        }
        pruebas[p.id] = Prueba.Probando
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                if (clave.isNotBlank()) gestor.claves.guardar(p.id, clave)
                if (p.necesitaCuenta && cuenta != null) gestor.claves.guardar(AlmacenClaves.nombreCuenta(p.id), cuenta)
            }
            val c = withContext(Dispatchers.IO) { gestor.claves.leer(p.id) }
            if (c.isNullOrBlank()) { pruebas.remove(p.id); return@launch }
            val credenciales = Credenciales(c, if (p.necesitaCuenta) withContext(Dispatchers.IO) { cuentaGuardada(p) } else null)
            // Modo solo local: ninguna petición, ni siquiera de prueba.
            if (ajustes.value.soloLocal) { pruebas[p.id] = Prueba.Fallo(TipoErrorNube.SOLO_LOCAL, 0, ""); return@launch }
            val e = withContext(Dispatchers.IO) { gestor.probar(p, credenciales) }
            pruebas[p.id] = if (e == null) Prueba.Ok else Prueba.Fallo(e.tipo, e.codigo, e.detalle)
        }
    }

    fun borrarClave(p: Proveedor) {
        gestor.claves.borrar(p.id)
        if (p.necesitaCuenta) gestor.claves.borrar(AlmacenClaves.nombreCuenta(p.id))
        pruebas.remove(p.id)
    }

    /** Sube (−1) o baja (+1) un proveedor dentro de su tipo. */
    fun mover(p: Proveedor, delta: Int) = cambiar { a ->
        val lista = (ordenados(a) + ordenadosResumen(a)).distinctBy { it.id }.filter { it.tipo == p.tipo }.map { it.id }.toMutableList()
        val i = lista.indexOf(p.id)
        val j = i + delta
        if (i < 0 || j !in lista.indices) return@cambiar a
        lista[i] = lista[j].also { lista[j] = lista[i] }
        val resto = a.orden.filter { it !in lista }
        a.copy(orden = resto + lista)
    }
}

/** Interruptores y lista de proveedores de Ajustes › Modelos de voz. */
fun LazyListScope.ListaNube(
    vm: NubeViewModel, a: AjustesNube, modo: ModoUso, configurados: Set<String>, usos: Map<String, EstadoUso>,
    resumen: Boolean = false, alAsistente: () -> Unit,
) {
    item {
        Column(Modifier.padding(horizontal = 16.dp).padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(if (resumen) R.string.modelos_resumen_nube_titulo else R.string.modelos_nube_titulo), style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary, modifier = Modifier.semantics { heading() })
            Text(stringResource(if (resumen) R.string.modelos_resumen_nube_desc else R.string.nube_titulo_desc), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FilaInterruptorNube(stringResource(R.string.nube_solo_gratis), stringResource(R.string.nube_solo_gratis_desc), a.soloGratis) { v ->
                vm.cambiar { it.copy(soloGratis = v) }
            }
            FilaInterruptorNube(stringResource(R.string.nube_modo_local), stringResource(R.string.nube_modo_local_desc), a.soloLocal) { v ->
                vm.cambiar { it.copy(soloLocal = v) }
            }
            FilledTonalButton(onClick = alAsistente, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.nube_asistente)) }
            if (modo.alMenos(ModoUso.AVANZADO)) {
                Text(stringResource(R.string.nube_orden_desc), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    items(if (resumen) vm.ordenadosResumen(a) else vm.ordenados(a), key = { "nube_" + it.id }) { p ->
        TarjetaProveedor(vm, p, a, modo, p.id in configurados, usos[if (resumen) com.vozclara.app.resumen.SelectorResumen.clave(p.id) else p.id] ?: EstadoUso(), inicialAbierta = false, resumen = resumen)
    }
}

@Composable
fun TarjetaProveedor(
    vm: NubeViewModel, p: Proveedor, a: AjustesNube, modo: ModoUso, conectado: Boolean, uso: EstadoUso, inicialAbierta: Boolean,
    resumen: Boolean = false,
) {
    var abierta by rememberSaveable(p.id) { mutableStateOf(inicialAbierta) }
    val desactivado = a.soloGratis && p.tipo == TipoProveedor.PAGO
    val contexto = LocalContext.current
    Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val descAbrir = stringResource(if (abierta) R.string.nube_cerrar_detalle else R.string.nube_abrir, p.nombre)
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(onClickLabel = descAbrir) { abierta = !abierta },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f).alpha(if (desactivado) 0.6f else 1f)) {
                    Text(p.nombre, style = MaterialTheme.typography.titleMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        EtiquetaTipo(p.tipo)
                        Text(
                            stringResource(if (conectado) R.string.nube_conectado else R.string.nube_sin_clave),
                            style = MaterialTheme.typography.labelLarge,
                            color = if (conectado) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (p.hablantes) Text(stringResource(R.string.nube_hablantes), style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (modo.alMenos(ModoUso.AVANZADO)) {
                    IconButton(onClick = { vm.mover(p, -1) }) { Icon(Icons.Rounded.ArrowUpward, stringResource(R.string.nube_subir, p.nombre)) }
                    IconButton(onClick = { vm.mover(p, +1) }) { Icon(Icons.Rounded.ArrowDownward, stringResource(R.string.nube_bajar, p.nombre)) }
                }
                Icon(if (abierta) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, contentDescription = null)
            }
            if (desactivado) Text(stringResource(R.string.nube_pago_desactivado), style = MaterialTheme.typography.bodySmall)
            if (p.entrenaConDatos) Text(stringResource(R.string.nube_entrena), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            if (conectado) UsoProveedor(p, uso, resumen)
            if (abierta) {
                Text(stringResource(R.string.nube_como_clave), style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
                Text(stringResource(guia(p.id)), style = MaterialTheme.typography.bodyMedium)
                OutlinedButton(
                    onClick = { runCatching { contexto.startActivity(Intent(Intent.ACTION_VIEW, p.consola.toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text(stringResource(R.string.nube_abrir_consola)) }
                EditorClave(vm, p, conectado)
                if (modo.alMenos(ModoUso.MEDIO)) SelectorModelo(vm, p, a, modo, resumen)
            }
        }
    }
}

@Composable
fun EtiquetaTipo(t: TipoProveedor) {
    val (texto, fondo) = when (t) {
        TipoProveedor.GRATIS -> R.string.nube_tipo_gratis to MaterialTheme.colorScheme.primaryContainer
        TipoProveedor.CREDITO -> R.string.nube_tipo_credito to MaterialTheme.colorScheme.tertiaryContainer
        TipoProveedor.PAGO -> R.string.nube_tipo_pago to MaterialTheme.colorScheme.errorContainer
    }
    Surface(color = fondo, shape = MaterialTheme.shapes.small) {
        Text(stringResource(texto), style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
    }
}

@Composable
private fun UsoProveedor(p: Proveedor, uso: EstadoUso, resumen: Boolean = false) {
    val idioma = LocalConfiguration.current.locales[0]
    if (resumen) Text(stringResource(R.string.nube_uso_hoy_tokens, uso.dia.peticiones, Formato.miles(uso.dia.tokens)), style = MaterialTheme.typography.bodySmall)
    else Text(stringResource(R.string.nube_uso_hoy, uso.dia.peticiones, Formato.duracion(uso.dia.audioMs)), style = MaterialTheme.typography.bodySmall)
    if (p.limites.audioSegMes != null) Text(stringResource(R.string.nube_uso_mes, Formato.duracion(uso.mes.audioMs)), style = MaterialTheme.typography.bodySmall)
    LogicaCupos.fraccionUsada(p, uso)?.let { f ->
        LinearProgressIndicator(progress = { f }, modifier = Modifier.fillMaxWidth())
        Text(stringResource(R.string.nube_uso_cupo, (f * 100).toInt()), style = MaterialTheme.typography.bodySmall)
    }
    LogicaCupos.audioRestanteS(p, uso)?.let { Text(stringResource(R.string.nube_uso_queda, Formato.duracion(it * 1000)), style = MaterialTheme.typography.bodySmall) }
    LogicaCupos.saldo(p, uso)?.let { s ->
        Text(stringResource(R.string.nube_saldo, "%.2f %s".format(idioma, s, p.limites.moneda.orEmpty())),
            style = MaterialTheme.typography.bodySmall)
    }
    if (LogicaCupos.agotado(p, uso)) Text(stringResource(R.string.nube_agotado_hoy), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
}

@Composable
private fun EditorClave(vm: NubeViewModel, p: Proveedor, conectado: Boolean) {
    var clave by rememberSaveable(p.id + "_clave") { mutableStateOf("") }
    var cuenta by rememberSaveable(p.id + "_cuenta") { mutableStateOf(if (p.necesitaCuenta) vm.cuentaGuardada(p) else "") }
    var visible by rememberSaveable(p.id + "_ver") { mutableStateOf(false) }
    if (p.necesitaCuenta) {
        OutlinedTextField(
            value = cuenta, onValueChange = { cuenta = it.trim() }, singleLine = true,
            label = { Text(stringResource(R.string.nube_cuenta)) }, modifier = Modifier.fillMaxWidth(),
        )
    }
    OutlinedTextField(
        // Se quitan espacios e invisibles de los extremos (al copiar suelen colarse); los del medio se rechazan al guardar.
        value = clave, onValueChange = { clave = it.trim { c -> c.isWhitespace() || c.code == 0x200B || c.code == 0xFEFF } }, singleLine = true,
        label = { Text(stringResource(R.string.nube_clave)) },
        supportingText = if (conectado) { { Text(stringResource(R.string.nube_clave_guardada)) } } else null,
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
        trailingIcon = {
            IconButton(onClick = { visible = !visible }) {
                Icon(if (visible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                    stringResource(if (visible) R.string.nube_ocultar_clave else R.string.nube_mostrar_clave))
            }
        },
        modifier = Modifier.fillMaxWidth(),
    )
    val prueba = vm.pruebas[p.id]
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Button(
            onClick = { vm.guardarYProbar(p, clave, if (p.necesitaCuenta) cuenta else null); clave = "" },
            enabled = (clave.isNotBlank() || conectado) && prueba != Prueba.Probando,
            modifier = Modifier.heightIn(min = 48.dp),
        ) { Text(stringResource(if (clave.isNotBlank()) R.string.nube_guardar_probar else R.string.nube_probar)) }
        if (conectado) OutlinedButton(onClick = { vm.borrarClave(p) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.nube_borrar_clave)) }
    }
    prueba?.let { ResultadoPrueba(it) }
}

@Composable
private fun ResultadoPrueba(r: Prueba) {
    val (texto, error) = when (r) {
        Prueba.Probando -> stringResource(R.string.nube_probando) to false
        Prueba.Ok -> stringResource(R.string.nube_prueba_ok) to false
        Prueba.ClaveNoValida -> stringResource(R.string.nube_clave_no_valida) to true
        is Prueba.Fallo -> when (r.tipo) {
            TipoErrorNube.CLAVE -> when (r.detalle) {
                "cuenta" -> stringResource(R.string.nube_prueba_cuenta)
                "formato" -> stringResource(R.string.nube_clave_no_valida)
                else -> stringResource(R.string.nube_prueba_clave, r.codigo)
            } to true
            TipoErrorNube.RED -> stringResource(R.string.nube_prueba_red) to true
            TipoErrorNube.LIMITE, TipoErrorNube.CUPO -> stringResource(R.string.nube_prueba_cupo) to true
            TipoErrorNube.SOLO_LOCAL -> stringResource(R.string.nube_probar_solo_local) to true
            else -> stringResource(R.string.nube_prueba_otro, r.codigo, r.detalle) to true
        }
    }
    Text(
        texto,
        style = MaterialTheme.typography.bodyMedium,
        color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
}

@Composable
private fun SelectorModelo(vm: NubeViewModel, p: Proveedor, a: AjustesNube, modo: ModoUso, resumen: Boolean = false) {
    // Los modelos de resumen se guardan con otra clave para no pisar el de transcripción del mismo proveedor.
    val clave = if (resumen) com.vozclara.app.resumen.SelectorResumen.clave(p.id) else p.id
    val actual = a.modelos[clave]?.takeIf { it.isNotBlank() } ?: p.modelos.first()
    Text(stringResource(R.string.nube_modelo), style = MaterialTheme.typography.titleSmall)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        p.modelos.forEach { m ->
            FilterChip(selected = actual == m, onClick = { vm.cambiar { it.copy(modelos = it.modelos + (clave to m)) } },
                label = { Text(m) }, modifier = Modifier.heightIn(min = 48.dp))
        }
    }
    if (modo.alMenos(ModoUso.AVANZADO)) {
        var otro by rememberSaveable(clave + "_otro") { mutableStateOf(actual.takeIf { it !in p.modelos }.orEmpty()) }
        OutlinedTextField(
            value = otro,
            onValueChange = { v ->
                otro = v.trim()
                vm.cambiar { it.copy(modelos = if (otro.isBlank()) it.modelos - clave else it.modelos + (clave to otro)) }
            },
            singleLine = true, label = { Text(stringResource(R.string.nube_modelo_otro)) }, modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun FilaInterruptorNube(titulo: String, descripcion: String, valor: Boolean, alCambiar: (Boolean) -> Unit) {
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

/** Asistente «Conectar servicios gratuitos»: Groq para transcribir y Gemini para resumir, con su guía y prueba. */
@Composable
fun AsistenteConectarGratis(vm: NubeViewModel, alCerrar: () -> Unit, alVerTodos: (() -> Unit)? = null) {
    val a by vm.ajustes.collectAsStateWithLifecycle()
    val modo by vm.modo.collectAsStateWithLifecycle()
    val configurados by vm.configurados.collectAsStateWithLifecycle()
    val usos by vm.usos.collectAsStateWithLifecycle()
    Dialog(onDismissRequest = alCerrar, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.asistente_titulo), style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.padding(horizontal = 16.dp).semantics { heading() })
                Text(stringResource(R.string.asistente_intro), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(horizontal = 16.dp))
                listOf("groq" to R.string.asistente_para_transcribir, "gemini" to R.string.asistente_para_resumir).forEach { (id, para) ->
                    val p = vm.proveedor(id) ?: return@forEach
                    Text(stringResource(para), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 16.dp).padding(top = 8.dp).semantics { heading() })
                    TarjetaProveedor(vm, p, a, modo, p.id in configurados, usos[if (id == "gemini") com.vozclara.app.resumen.SelectorResumen.clave(p.id) else p.id] ?: EstadoUso(), inicialAbierta = true, resumen = id == "gemini")
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.End) {
                    if (alVerTodos != null) TextButton(onClick = { alCerrar(); alVerTodos() }, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.asistente_mas))
                    }
                    Button(onClick = alCerrar, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.asistente_listo)) }
                }
            }
        }
    }
}

/** Texto «Cómo conseguir la clave» de cada proveedor. */
fun guia(id: String): Int = when (id) {
    "groq" -> R.string.guia_groq
    "gemini" -> R.string.guia_gemini
    "mistral" -> R.string.guia_mistral
    "cloudflare" -> R.string.guia_cloudflare
    "elevenlabs" -> R.string.guia_elevenlabs
    "deepgram" -> R.string.guia_deepgram
    "assemblyai" -> R.string.guia_assemblyai
    "speechmatics" -> R.string.guia_speechmatics
    "gladia" -> R.string.guia_gladia
    "openai" -> R.string.guia_openai
    "openrouter" -> R.string.guia_openrouter
    "anthropic" -> R.string.guia_anthropic
    else -> R.string.guia_generica
}
