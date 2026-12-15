package com.vozclara.app.gestion

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material.icons.rounded.RestoreFromTrash
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.vozclara.app.R
import com.vozclara.app.comun.EstadoGlobal
import com.vozclara.app.comun.Formato
import com.vozclara.app.comun.ui.EstadoVacio
import com.vozclara.app.comun.ui.LocalAvisos
import com.vozclara.app.datos.RepositorioAudios
import com.vozclara.app.datos.ajustes.Ajustes
import com.vozclara.app.datos.bd.Audio
import com.vozclara.app.datos.bd.GestionDao
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit
import javax.inject.Inject

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class PapeleraViewModel @Inject constructor(
    gestion: GestionDao,
    private val repositorio: RepositorioAudios,
    private val global: EstadoGlobal,
) : ViewModel() {
    val audios: StateFlow<List<Audio>?> = gestion.observarPapelera().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val dias: StateFlow<Int> = global.ajustes.map { it?.diasPapelera ?: Ajustes.DIAS_PAPELERA_DEFECTO }
        .stateIn(viewModelScope, SharingStarted.Eagerly, Ajustes.DIAS_PAPELERA_DEFECTO)
    val ocupa: StateFlow<Long?> = gestion.observarPapelera()
        .mapLatest { l -> repositorio.espacio(l.map { it.id }).papeleraBytes }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun restaurar(id: Long) = viewModelScope.launch { repositorio.restaurar(listOf(id)) }
    fun borrar(id: Long) = viewModelScope.launch { repositorio.borrarDefinitivo(listOf(id)) }
    fun vaciar() = viewModelScope.launch { repositorio.vaciarPapelera() }
    fun cambiarDias(d: Int) {
        global.cambiarDiasPapelera(d)
        viewModelScope.launch { repositorio.purgarPapelera(d) }
    }
}

/** Días completos que lleva un audio en la papelera. */
fun diasTranscurridos(borradoEn: Long?, ahora: Long = System.currentTimeMillis()): Long =
    ((ahora - (borradoEn ?: ahora)).coerceAtLeast(0)) / TimeUnit.DAYS.toMillis(1)

/** Días que le quedan a un audio en la papelera (0 = se borra hoy). */
fun diasRestantes(borradoEn: Long?, dias: Int, ahora: Long = System.currentTimeMillis()): Int {
    val caduca = (borradoEn ?: ahora) + TimeUnit.DAYS.toMillis(dias.toLong())
    // Redondeo hacia arriba: recién borrado = «30 días»; en el último día = «hoy».
    val dia = TimeUnit.DAYS.toMillis(1)
    val resto = (caduca - ahora).coerceAtLeast(0)
    return ((resto + dia - 1) / dia).toInt().let { if (it <= 1 && resto < dia) 0 else it }
}

/** Papelera: restaurar, borrar para siempre, vaciar, días de conservación y espacio que ocupa. */
@Composable
fun PantallaPapelera(vm: PapeleraViewModel = hiltViewModel()) {
    val audios by vm.audios.collectAsStateWithLifecycle()
    val dias by vm.dias.collectAsStateWithLifecycle()
    val ocupa by vm.ocupa.collectAsStateWithLifecycle()
    val lista = audios ?: return
    val contexto = LocalContext.current
    val recursos = LocalResources.current
    val avisos = LocalAvisos.current
    var confirmarVaciar by remember { mutableStateOf(false) }
    var confirmarBorrar by remember { mutableStateOf<Audio?>(null) }
    var confirmarDias by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    // Acortar el plazo borraría para siempre los que ya lo superan: se pide confirmación diciendo cuántos.
    val elegirDias = { d: Int ->
        val afectados = lista.count { diasTranscurridos(it.borradoEn) >= d }
        if (afectados > 0) confirmarDias = d to afectados else vm.cambiarDias(d)
    }

    Column(Modifier.fillMaxSize()) {
        FlowRow(
            verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
            itemVerticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        ) {
            MenuDias(dias, elegirDias)
            if (lista.isNotEmpty()) {
                OutlinedButton(onClick = { confirmarVaciar = true }, modifier = Modifier.heightIn(min = 48.dp).padding(start = 8.dp)) {
                    Icon(Icons.Rounded.DeleteForever, contentDescription = null)
                    Text(stringResource(R.string.papelera_vaciar), modifier = Modifier.padding(start = 6.dp))
                }
            }
        }
        if (lista.isNotEmpty()) {
            Text(
                stringResource(R.string.papelera_ocupa, ocupa?.let { Formato.tamano(contexto, it) } ?: "…"),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }
        if (lista.isEmpty()) {
            EstadoVacio(
                icono = Icons.Rounded.Delete,
                titulo = stringResource(R.string.papelera_vacia_titulo),
                texto = stringResource(R.string.papelera_vacia_desc),
                modifier = Modifier.weight(1f),
            )
            return@Column
        }
        LazyColumn(Modifier.weight(1f)) {
            items(lista, key = { it.id }) { a ->
                val quedan = diasRestantes(a.borradoEn, dias)
                ListItem(
                    headlineContent = { Text(a.nombre, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                    supportingContent = {
                        Text(
                            stringResource(
                                R.string.papelera_detalle,
                                Formato.duracion(a.duracionMs),
                                Formato.tamano(contexto, a.tamanoBytes),
                                if (quedan == 0) stringResource(R.string.papelera_quedan_hoy) else pluralStringResource(R.plurals.papelera_quedan, quedan, quedan),
                            ),
                        )
                    },
                    trailingContent = {
                        Row {
                            IconButton(onClick = {
                                vm.restaurar(a.id)
                                avisos.mostrar(recursos.getString(R.string.aviso_restaurado, a.nombre))
                            }) { Icon(Icons.Rounded.RestoreFromTrash, contentDescription = stringResource(R.string.cd_restaurar_audio, a.nombre)) }
                            IconButton(onClick = { confirmarBorrar = a }) {
                                Icon(Icons.Rounded.DeleteForever, contentDescription = stringResource(R.string.cd_borrar_audio, a.nombre))
                            }
                        }
                    },
                )
                HorizontalDivider()
            }
        }
    }

    if (confirmarVaciar) {
        AlertDialog(
            onDismissRequest = { confirmarVaciar = false },
            title = { Text(stringResource(R.string.papelera_vaciar_titulo)) },
            text = { Text(stringResource(R.string.papelera_vaciar_desc)) },
            confirmButton = { TextButton(onClick = { vm.vaciar(); confirmarVaciar = false }) { Text(stringResource(R.string.papelera_vaciar)) } },
            dismissButton = { TextButton(onClick = { confirmarVaciar = false }) { Text(stringResource(R.string.accion_cancelar)) } },
        )
    }
    confirmarDias?.let { (d, n) ->
        AlertDialog(
            onDismissRequest = { confirmarDias = null },
            title = { Text(stringResource(R.string.papelera_cambiar_dias_titulo, d)) },
            text = { Text(pluralStringResource(R.plurals.papelera_cambiar_dias_desc, n, n)) },
            confirmButton = { TextButton(onClick = { vm.cambiarDias(d); confirmarDias = null }) { Text(stringResource(R.string.accion_aceptar)) } },
            dismissButton = { TextButton(onClick = { confirmarDias = null }) { Text(stringResource(R.string.accion_cancelar)) } },
        )
    }
    confirmarBorrar?.let { a ->
        AlertDialog(
            onDismissRequest = { confirmarBorrar = null },
            title = { Text(stringResource(R.string.papelera_borrar_titulo, a.nombre)) },
            text = { Text(stringResource(R.string.papelera_vaciar_desc)) },
            confirmButton = { TextButton(onClick = { vm.borrar(a.id); confirmarBorrar = null }) { Text(stringResource(R.string.papelera_borrar)) } },
            dismissButton = { TextButton(onClick = { confirmarBorrar = null }) { Text(stringResource(R.string.accion_cancelar)) } },
        )
    }
}

@Composable
private fun MenuDias(dias: Int, alElegir: (Int) -> Unit) {
    var abierto by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { abierto = true }, modifier = Modifier.heightIn(min = 48.dp)) {
            Text(stringResource(R.string.papelera_dias, dias))
        }
        DropdownMenu(expanded = abierto, onDismissRequest = { abierto = false }) {
            Ajustes.DIAS_PAPELERA_OPCIONES.forEach { d ->
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.papelera_dias_opcion, d)) },
                    leadingIcon = { RadioButton(selected = d == dias, onClick = null) },
                    onClick = { alElegir(d); abierto = false },
                )
            }
        }
    }
}
