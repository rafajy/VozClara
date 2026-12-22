package com.vozclara.app.captura

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ClosedCaption
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.vozclara.app.R
import com.vozclara.app.captura.grabacion.EstadoVivo
import com.vozclara.app.captura.grabacion.ServicioGrabacion
import com.vozclara.app.comun.ModoUso
import com.vozclara.app.motores.asr.MotorElegido
import com.vozclara.app.motores.asr.MotorWhisperLocal
import com.vozclara.app.motores.asr.vivo.EleccionVivo
import com.vozclara.app.motores.asr.vivo.LatenciaVivo
import com.vozclara.app.motores.asr.vivo.MotivoSinVivo
import com.vozclara.app.motores.asr.vivo.MotorVivoLocal
import com.vozclara.app.motores.modelos.ModeloWhisper
import com.vozclara.app.motores.nube.Proveedor
import com.vozclara.app.motores.nube.TipoErrorNube

/**
 * «Transcribir mientras grabo» (docs/01_ESPECIFICACION.md §3): interruptor en todos los modos; Medio añade
 * local/nube; Avanzado, modelo, latencia y proveedor de streaming.
 */
@Composable
fun OpcionesVivo(
    modo: ModoUso,
    a: AjustesGrabacion,
    eleccion: EleccionVivo?,
    etiqueta: String,
    proveedores: List<Proveedor>,
    modelos: List<ModeloWhisper>,
    habilitadas: Boolean,
    alCambiar: ((AjustesGrabacion) -> AjustesGrabacion) -> Unit,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
            Row(
                // Toda la fila activa el interruptor (en la prueba, tocar el texto no hacía nada).
                Modifier.fillMaxWidth().heightIn(min = 56.dp)
                    .toggleable(value = a.vivo, enabled = habilitadas, role = Role.Switch) { v -> alCambiar { it.copy(vivo = v) } },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.ClosedCaption, contentDescription = null)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.vivo_interruptor), style = MaterialTheme.typography.titleMedium)
                    val detalle = when (eleccion) {
                        null -> ""
                        is EleccionVivo.NoDisponible -> stringResource(
                            when (eleccion.motivo) {
                                MotivoSinVivo.SIN_MODELO -> R.string.vivo_sin_modelo
                                MotivoSinVivo.SIN_NUBE -> R.string.vivo_sin_nube
                                MotivoSinVivo.SIN_NADA -> R.string.vivo_sin_nada
                            },
                        )
                        else -> stringResource(R.string.vivo_usara, etiqueta)
                    }
                    Text(
                        if (a.vivo) detalle else stringResource(R.string.vivo_explicacion),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (a.vivo && eleccion is EleccionVivo.NoDisponible) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = a.vivo, onCheckedChange = null, enabled = habilitadas)
            }
            if (a.vivo && modo != ModoUso.SIMPLE) {
                HorizontalDivider(Modifier.padding(vertical = 4.dp))
                FilaChips(
                    stringResource(R.string.vivo_motor),
                    listOf(
                        MotorElegido.AUTOMATICO to stringResource(R.string.motor_automatico),
                        MotorElegido.LOCAL to stringResource(R.string.motor_local),
                        MotorElegido.NUBE to stringResource(R.string.motor_nube),
                    ),
                    a.vivoMotor, habilitadas,
                ) { m -> alCambiar { it.copy(vivoMotor = m) } }
            }
            if (a.vivo && modo == ModoUso.AVANZADO) {
                if (a.vivoMotor != MotorElegido.NUBE && modelos.isNotEmpty()) {
                    // Corrección 11: campo con hoja en vez de una fila de chips (hay muchos modelos en vivo).
                    com.vozclara.app.comun.CampoSelectorModelo(
                        stringResource(R.string.vivo_modelo),
                        listOf(com.vozclara.app.comun.OpcionModelo(null, stringResource(R.string.vivo_modelo_auto))) +
                            modelos.map { com.vozclara.app.comun.TextosModelo.opcion(it, true) },
                        a.vivoModelo?.takeIf { id -> modelos.any { it.id == id } },
                        modifier = Modifier.padding(vertical = 4.dp), habilitado = habilitadas,
                    ) { m -> alCambiar { it.copy(vivoModelo = m) } }
                    if (modelos.any { it.esVivo }) {
                        FilaInterruptor(stringResource(R.string.vivo_repaso), a.vivoRepaso, habilitadas) { v -> alCambiar { it.copy(vivoRepaso = v) } }
                    }
                }
                if (a.vivoMotor == MotorElegido.NUBE) {
                    com.vozclara.app.comun.CampoSelectorModelo(
                        stringResource(R.string.vivo_proveedor),
                        listOf(com.vozclara.app.comun.OpcionModelo(null, stringResource(R.string.vivo_proveedor_auto))) +
                            proveedores.map { com.vozclara.app.comun.OpcionModelo(it.id, it.nombre) },
                        a.vivoProveedor, modifier = Modifier.padding(vertical = 4.dp), habilitado = habilitadas,
                    ) { p -> alCambiar { it.copy(vivoProveedor = p) } }
                }
                FilaChips(
                    stringResource(R.string.vivo_latencia),
                    listOf(
                        LatenciaVivo.BAJA to stringResource(R.string.vivo_latencia_baja),
                        LatenciaVivo.NORMAL to stringResource(R.string.vivo_latencia_normal),
                        LatenciaVivo.ESTABLE to stringResource(R.string.vivo_latencia_estable),
                    ),
                    a.vivoLatencia, habilitadas,
                ) { l -> alCambiar { it.copy(vivoLatencia = l) } }
            }
        }
    }
}

/** Texto que va apareciendo mientras se graba: confirmado en color normal y provisional en cursiva atenuada. */
@Composable
fun TextoEnVivo(v: EstadoVivo) {
    val desplazamiento = rememberScrollState()
    LaunchedEffect(v.confirmado.length, v.provisional) { desplazamiento.animateScrollTo(desplazamiento.maxValue) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.ClosedCaption, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(
                    stringResource(R.string.vivo_titulo, v.etiqueta),
                    style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f),
                )
                if (v.preparando || v.terminando) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            }
            val estado = when {
                v.error == MotorVivoLocal.RETRASO -> stringResource(R.string.vivo_retraso)
                v.error != null -> stringResource(R.string.vivo_error, stringResource(textoError(v.error)))
                v.preparando -> stringResource(R.string.vivo_preparando)
                v.terminando -> stringResource(R.string.vivo_terminando)
                v.confirmado.isEmpty() && v.provisional.isEmpty() -> stringResource(R.string.vivo_escuchando)
                else -> null
            }
            estado?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = if (v.error != null && v.error != MotorVivoLocal.RETRASO) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (v.confirmado.isNotEmpty() || v.provisional.isNotEmpty()) {
                val atenuado = MaterialTheme.colorScheme.onSurfaceVariant
                Text(
                    buildAnnotatedString {
                        append(v.confirmado)
                        if (v.provisional.isNotEmpty()) {
                            if (v.confirmado.isNotEmpty()) append(' ')
                            withStyle(SpanStyle(color = atenuado, fontStyle = FontStyle.Italic)) { append(v.provisional) }
                        }
                    },
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.fillMaxWidth().heightIn(max = 240.dp).verticalScroll(desplazamiento),
                )
            }
        }
    }
}

/** Motivo de parada del vivo → texto. */
private fun textoError(clave: String): Int = when (clave) {
    ServicioGrabacion.ERROR_SIN_CLAVE -> R.string.vivo_error_sin_clave
    TipoErrorNube.CLAVE.name -> R.string.vivo_error_clave
    TipoErrorNube.CUPO.name, TipoErrorNube.CREDITO.name, TipoErrorNube.LIMITE.name -> R.string.vivo_error_cupo
    TipoErrorNube.RED.name, TipoErrorNube.SERVIDOR.name -> R.string.vivo_error_red
    TipoErrorNube.PETICION.name, TipoErrorNube.RESPUESTA.name -> R.string.vivo_error_peticion
    MotorWhisperLocal.MODELO_NO_CARGA -> R.string.vivo_error_modelo
    else -> R.string.vivo_error_motor
}
