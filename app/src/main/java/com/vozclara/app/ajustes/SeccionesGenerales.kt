package com.vozclara.app.ajustes

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.History
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.vozclara.app.R
import com.vozclara.app.captura.CalidadGrabacion
import com.vozclara.app.captura.FormatoGrabacion
import com.vozclara.app.captura.grabacion.NombresAuto
import com.vozclara.app.comun.ModoUso
import com.vozclara.app.comun.TemaApp
import com.vozclara.app.comun.ui.descripcionRes
import com.vozclara.app.comun.ui.nombreRes
import com.vozclara.app.datos.ajustes.AccionTras
import com.vozclara.app.datos.ajustes.Aceleracion
import com.vozclara.app.datos.ajustes.Ajustes
import com.vozclara.app.datos.ajustes.AjustesApariencia
import com.vozclara.app.datos.ajustes.AjustesGenerales
import com.vozclara.app.motores.asr.Cpu

@Composable
internal fun SeccionApariencia(a: Ajustes, vm: AjustesViewModel) {
    val ap = a.apariencia
    Column(Modifier.verticalScroll(rememberScrollState())) {
        Cabecera(stringResource(R.string.ajustes_tema))
        GrupoRadio(
            listOf(TemaApp.SISTEMA to stringResource(R.string.tema_sistema), TemaApp.CLARO to stringResource(R.string.tema_claro), TemaApp.OSCURO to stringResource(R.string.tema_oscuro)),
            a.tema,
        ) { vm.cambiarTema(it) }
        val soportado = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
        FilaInterruptor(
            stringResource(R.string.ajustes_color_dinamico),
            stringResource(if (soportado) R.string.ajustes_color_dinamico_desc else R.string.ajustes_color_dinamico_no),
            a.colorDinamico && soportado, habilitado = soportado,
        ) { vm.cambiarColorDinamico(it) }
        val manual = !(a.colorDinamico && soportado)
        Cabecera(stringResource(R.string.ajustes_acento))
        Text(
            stringResource(if (manual) R.string.ajustes_acento_desc else R.string.ajustes_acento_dinamico),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        SelectorAcento(ap.acento, manual) { i -> vm.cambiarApariencia { it.copy(acento = i) } }
        Cabecera(stringResource(R.string.ajustes_tamano_texto))
        val nombresEscala = listOf(R.string.escala_pequeno, R.string.escala_normal, R.string.escala_grande, R.string.escala_muy_grande)
        GrupoRadio(AjustesApariencia.ESCALAS.mapIndexed { i, e -> e to stringResource(nombresEscala[i]) }, AjustesApariencia.ESCALAS.minBy { kotlin.math.abs(it - ap.escalaTexto) }) { e ->
            vm.cambiarApariencia { it.copy(escalaTexto = e) }
        }
        Cabecera(stringResource(R.string.ajustes_densidad))
        GrupoRadio(listOf(false to stringResource(R.string.densidad_comoda), true to stringResource(R.string.densidad_compacta)), ap.compacta) { c ->
            vm.cambiarApariencia { it.copy(compacta = c) }
        }
        Cabecera(stringResource(R.string.ajustes_accesibilidad))
        FilaInterruptor(stringResource(R.string.ajustes_reducir_animaciones), stringResource(R.string.ajustes_reducir_animaciones_desc), ap.reducirAnimaciones) { v ->
            vm.cambiarApariencia { it.copy(reducirAnimaciones = v) }
        }
        FilaInterruptor(stringResource(R.string.ajustes_alto_contraste), stringResource(R.string.ajustes_alto_contraste_desc), ap.altoContraste) { v ->
            vm.cambiarApariencia { it.copy(altoContraste = v) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SelectorAcento(elegido: Int, habilitado: Boolean, alElegir: (Int) -> Unit) {
    val nombres = listOf(R.string.acento_vozclara, R.string.acento_turquesa, R.string.acento_verde, R.string.acento_rojo,
        R.string.acento_naranja, R.string.acento_morado, R.string.acento_azul)
    FlowRow(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp).selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        AjustesApariencia.ACENTOS.forEachIndexed { i, c ->
            val nombre = stringResource(nombres.getOrElse(i) { R.string.acento_vozclara })
            Box(
                Modifier
                    .size(48.dp)
                    .selectable(selected = i == elegido, enabled = habilitado, role = Role.RadioButton) { alElegir(i) }
                    .semantics { contentDescription = nombre },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier.size(36.dp).background(Color(c.toInt()).copy(alpha = if (habilitado) 1f else 0.35f), CircleShape)
                        .border(if (i == elegido) 3.dp else 0.dp, MaterialTheme.colorScheme.onSurface, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    if (i == elegido) Icon(Icons.Rounded.Check, contentDescription = null, tint = Color.White)
                }
            }
        }
    }
}

@Composable
internal fun SeccionInfoProceso(a: Ajustes, vm: AjustesViewModel, alHistorial: () -> Unit) {
    val p = a.proceso
    Column(Modifier.verticalScroll(rememberScrollState())) {
        FilaInterruptor(stringResource(R.string.proceso_resumen_tecnico), stringResource(R.string.proceso_resumen_tecnico_desc), p.resumenTecnico) { v ->
            vm.cambiarProceso { it.copy(resumenTecnico = v) }
        }
        // En el PC no hay notificación de progreso (se ve en la app) ni vibración.
        if (!com.vozclara.app.comun.Plataforma.PC) FilaInterruptor(stringResource(R.string.proceso_notif_progreso), stringResource(R.string.proceso_notif_progreso_desc), p.notifProgreso) { v ->
            vm.cambiarProceso { it.copy(notifProgreso = v) }
        }
        Cabecera(stringResource(R.string.proceso_al_terminar))
        FilaInterruptor(stringResource(R.string.proceso_sonido), null, p.sonidoAlTerminar) { v -> vm.cambiarProceso { it.copy(sonidoAlTerminar = v) } }
        if (!com.vozclara.app.comun.Plataforma.PC) FilaInterruptor(stringResource(R.string.proceso_vibrar), null, p.vibrarAlTerminar) { v -> vm.cambiarProceso { it.copy(vibrarAlTerminar = v) } }
        FilaAccion(stringResource(R.string.proceso_historial), stringResource(R.string.proceso_historial_desc), Icons.Rounded.History, alTocar = alHistorial)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SeccionRendimientoConfig(a: Ajustes, vm: AjustesViewModel) {
    val r = a.rendimiento
    Column(Modifier.verticalScroll(rememberScrollState())) {
        Cabecera(stringResource(R.string.rend_hilos))
        Text(
            stringResource(R.string.rend_hilos_desc, Cpu.nucleosGrandes()),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        val nucleos = Runtime.getRuntime().availableProcessors()
        FlowRow(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            (listOf(0) + listOf(1, 2, 4, 6, 8).filter { it <= nucleos }).forEach { h ->
                FilterChip(
                    selected = a.transcripcion.hilos == h,
                    onClick = { vm.cambiarHilos(h) },
                    label = { Text(if (h == 0) stringResource(R.string.rend_auto) else h.toString()) },
                )
            }
        }
        Cabecera(stringResource(R.string.rend_aceleracion))
        GrupoRadio(
            listOf(Aceleracion.AUTO to stringResource(R.string.rend_acel_auto), Aceleracion.GPU to stringResource(R.string.rend_acel_gpu), Aceleracion.CPU to stringResource(R.string.rend_acel_cpu)),
            r.aceleracion,
        ) { v -> vm.cambiarRendimiento { it.copy(aceleracion = v) } }
        FilaInterruptor(stringResource(R.string.rend_mtp), stringResource(R.string.rend_mtp_desc), r.mtp) { v -> vm.cambiarRendimiento { it.copy(mtp = v) } }
        // Solo en el móvil: KleidiAI (ARM), batería, pantalla, carga, calor y Wi‑Fi (el PC no los tiene o no los vigila).
        if (!com.vozclara.app.comun.Plataforma.PC) {
        FilaInterruptor(stringResource(R.string.rend_kleidiai), stringResource(R.string.rend_kleidiai_desc), r.kleidiai) { v -> vm.cambiarRendimiento { it.copy(kleidiai = v) } }
        Cabecera(stringResource(R.string.rend_largos))
        Text(
            stringResource(R.string.rend_largos_desc),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        FilaBateria()
        FilaInterruptor(stringResource(R.string.rend_pantalla), stringResource(R.string.rend_pantalla_desc), r.pantallaEncendida) { v ->
            vm.cambiarRendimiento { it.copy(pantallaEncendida = v) }
        }
        Cabecera(stringResource(R.string.rend_cuando))
        FilaInterruptor(stringResource(R.string.rend_solo_cargando), stringResource(R.string.rend_solo_cargando_desc), r.soloCargando) { v -> vm.cambiarRendimiento { it.copy(soloCargando = v) } }
        FilaInterruptor(stringResource(R.string.rend_ahorro), stringResource(R.string.rend_ahorro_desc), r.ahorroBateria) { v -> vm.cambiarRendimiento { it.copy(ahorroBateria = v) } }
        FilaInterruptor(stringResource(R.string.rend_calor), stringResource(R.string.rend_calor_desc), r.pausarCalor) { v -> vm.cambiarRendimiento { it.copy(pausarCalor = v) } }
        Cabecera(stringResource(R.string.rend_red))
        FilaInterruptor(stringResource(R.string.rend_nube_wifi), stringResource(R.string.rend_nube_wifi_desc), r.nubeSoloWifi) { v -> vm.cambiarRendimiento { it.copy(nubeSoloWifi = v) } }
        FilaInterruptor(stringResource(R.string.rend_descargas_wifi), stringResource(R.string.rend_descargas_wifi_desc), r.descargasSoloWifi) { v -> vm.cambiarRendimiento { it.copy(descargasSoloWifi = v) } }
        }
        Cabecera(stringResource(R.string.rend_simultaneos))
        Text(
            stringResource(R.string.rend_simultaneos_desc),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        FlowRow(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            (1..4).forEach { n ->
                FilterChip(selected = r.maxSimultaneos == n, onClick = { vm.cambiarRendimiento { it.copy(maxSimultaneos = n) } }, label = { Text(n.toString()) })
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SeccionGenerales(a: Ajustes, vm: AjustesViewModel, alPapelera: () -> Unit) {
    val g = a.generales
    Column(Modifier.verticalScroll(rememberScrollState())) {
        Cabecera(stringResource(R.string.ajustes_modo_defecto))
        GrupoRadio(
            ModoUso.entries.map { it to stringResource(it.nombreRes()) }, a.modoUso,
            ModoUso.entries.associateWith { stringResource(it.descripcionRes()) },
        ) { vm.cambiarModo(it) }

        Cabecera(stringResource(R.string.generales_grabacion))
        Text(stringResource(R.string.generales_calidad), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 16.dp))
        FlowRow(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(CalidadGrabacion.VOZ to R.string.calidad_voz, CalidadGrabacion.ALTA to R.string.calidad_alta, CalidadGrabacion.MAXIMA to R.string.calidad_maxima).forEach { (c, res) ->
                FilterChip(selected = a.grabacion.calidad == c, onClick = { vm.cambiarGrabacion { it.copy(calidad = c) } }, label = { Text(stringResource(res)) })
            }
        }
        Text(stringResource(R.string.generales_formato), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 16.dp))
        FlowRow(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FormatoGrabacion.entries.forEach { f ->
                FilterChip(selected = a.grabacion.formato == f, onClick = { vm.cambiarGrabacion { it.copy(formato = f) } }, label = { Text(f.etiqueta) })
            }
        }
        Text(
            stringResource(R.string.generales_formato_nota),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp),
        )

        Cabecera(stringResource(R.string.generales_nombres))
        var plantilla by remember { mutableStateOf(g.plantillaNombre) }
        val defecto = stringResource(R.string.grabacion_plantilla_defecto)
        OutlinedTextField(
            value = plantilla,
            onValueChange = { v -> plantilla = v.take(NombresAuto.MAX); vm.cambiarGenerales { it.copy(plantillaNombre = plantilla) } },
            label = { Text(stringResource(R.string.generales_plantilla)) },
            placeholder = { Text(defecto) },
            supportingText = {
                Text(stringResource(R.string.generales_plantilla_ayuda, NombresAuto.aplicar(plantilla.ifBlank { defecto }, System.currentTimeMillis(), 1)))
            },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        )

        Cabecera(stringResource(R.string.generales_accion_tras))
        GrupoRadio(
            listOf(
                AccionTras.NADA to stringResource(R.string.accion_tras_nada),
                AccionTras.MEJORAR to stringResource(R.string.accion_tras_mejorar),
                AccionTras.TRANSCRIBIR to stringResource(R.string.accion_tras_transcribir),
                AccionTras.TODO to stringResource(R.string.accion_tras_todo),
            ),
            g.accionTras,
        ) { v -> vm.cambiarGenerales { it.copy(accionTras = v) } }

        Cabecera(stringResource(R.string.generales_pasos_todo))
        PasosTodo(g) { c -> vm.cambiarGenerales(c) }

        Cabecera(stringResource(R.string.generales_borrado))
        FilaInterruptor(stringResource(R.string.generales_confirmar_borrar), stringResource(R.string.generales_confirmar_borrar_desc), g.confirmarBorrar) { v ->
            vm.cambiarGenerales { it.copy(confirmarBorrar = v) }
        }
        // Se cambia en la Papelera, que avisa de cuántos audios se borrarían al acortar el plazo.
        FilaAccion(
            stringResource(R.string.generales_dias_papelera),
            androidx.compose.ui.res.pluralStringResource(R.plurals.generales_dias_valor, a.diasPapelera, a.diasPapelera),
            Icons.Rounded.History, alTocar = alPapelera,
        )
    }
}

@Composable
private fun PasosTodo(g: AjustesGenerales, alCambiar: ((AjustesGenerales) -> AjustesGenerales) -> Unit) {
    val n = listOf(g.todoMejorar, g.todoTranscribir, g.todoResumir).count { it }
    // Al menos un paso: el último marcado no se puede quitar.
    FilaInterruptor(stringResource(R.string.paso_mejorar), null, g.todoMejorar, habilitado = !(g.todoMejorar && n == 1)) { v -> alCambiar { it.copy(todoMejorar = v) } }
    FilaInterruptor(stringResource(R.string.paso_transcribir), null, g.todoTranscribir, habilitado = !(g.todoTranscribir && n == 1)) { v -> alCambiar { it.copy(todoTranscribir = v) } }
    FilaInterruptor(stringResource(R.string.paso_resumir), stringResource(R.string.paso_resumir_desc), g.todoResumir, habilitado = !(g.todoResumir && n == 1)) { v ->
        alCambiar { it.copy(todoResumir = v) }
    }
}

/**
 * Corrección 8: estado de la optimización de batería de Android para la app y acceso a quitarla. Con ella (lo normal),
 * algunos fabricantes (Xiaomi/HyperOS) frenan o congelan a ratos la app con la pantalla apagada aunque tenga un trabajo
 * en primer plano. Se vuelve a leer al volver a la pantalla.
 */
@Composable
private fun FilaBateria() {
    val contexto = androidx.compose.ui.platform.LocalContext.current
    val pm = remember { contexto.getSystemService(android.os.PowerManager::class.java) }
    var sinRestriccion by remember { mutableStateOf(pm?.isIgnoringBatteryOptimizations(contexto.packageName) == true) }
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
        sinRestriccion = pm?.isIgnoringBatteryOptimizations(contexto.packageName) == true
        onPauseOrDispose {}
    }
    FilaAccion(
        stringResource(R.string.rend_bateria),
        stringResource(if (sinRestriccion) R.string.rend_bateria_si else R.string.rend_bateria_no),
        Icons.Rounded.BatteryChargingFull,
    ) {
        val paquete = android.net.Uri.parse("package:" + contexto.packageName)
        val pedir = android.content.Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, paquete)
        // Ya sin restricción de Android: la ficha de la app (en Xiaomi, «Ahorro de batería › Sin restricciones»).
        val ficha = android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, paquete)
        runCatching { contexto.startActivity(if (sinRestriccion) ficha else pedir) }
            .onFailure { runCatching { contexto.startActivity(ficha) } }
    }
}
