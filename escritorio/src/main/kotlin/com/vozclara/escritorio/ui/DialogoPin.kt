package com.vozclara.escritorio.ui

import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.vozclara.escritorio.recursos.Res
import com.vozclara.escritorio.recursos.esc_aceptar
import com.vozclara.escritorio.recursos.esc_cancelar
import com.vozclara.escritorio.recursos.esc_mostrar_pin
import com.vozclara.escritorio.recursos.esc_pin
import com.vozclara.escritorio.recursos.esc_pin_crear_desc
import com.vozclara.escritorio.recursos.esc_pin_crear_titulo
import com.vozclara.escritorio.recursos.esc_pin_espera
import com.vozclara.escritorio.recursos.esc_pin_formato
import com.vozclara.escritorio.recursos.esc_pin_incorrecto
import com.vozclara.escritorio.recursos.esc_pin_no_coincide
import com.vozclara.escritorio.recursos.esc_pin_repetir
import com.vozclara.escritorio.sistema.BloqueoEscritorio
import org.jetbrains.compose.resources.stringResource

/** Diálogo del PIN de VozClara (lo que en Android es el BiometricPrompt): crearlo la primera vez o escribirlo. */
@Composable
fun DialogoPin(p: BloqueoEscritorio.Peticion) {
    var pin by remember(p) { mutableStateOf("") }
    var repetido by remember(p) { mutableStateOf("") }
    var ver by remember(p) { mutableStateOf(false) }
    var error by remember(p) { mutableStateOf<String?>(null) }
    val foco = remember { FocusRequester() }
    LaunchedEffect(p) { runCatching { foco.requestFocus() } }
    val noCoincide = stringResource(Res.string.esc_pin_no_coincide)
    val formato = stringResource(Res.string.esc_pin_formato)
    val incorrecto = stringResource(Res.string.esc_pin_incorrecto)
    val espera = stringResource(Res.string.esc_pin_espera, 30)
    // La huella PBKDF2 tarda unas décimas: se calcula fuera del hilo de la interfaz.
    val ambito = androidx.compose.runtime.rememberCoroutineScope()
    var calculando by remember(p) { mutableStateOf(false) }
    val aceptar: () -> Unit = {
        when {
            calculando -> Unit
            p.crear && !BloqueoEscritorio.valido(pin) -> error = formato
            p.crear && pin != repetido -> error = noCoincide
            BloqueoEscritorio.esperaS() > 0 && !p.crear -> error = espera
            else -> {
                calculando = true
                val intento = pin
                ambito.launch {
                    val ok = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                        if (p.crear) { BloqueoEscritorio.crear(intento); true } else BloqueoEscritorio.comprobar(intento)
                    }
                    calculando = false
                    if (!ok) { error = if (BloqueoEscritorio.esperaS() > 0) espera else incorrecto; pin = "" }
                }
            }
        }
    }
    val oculto = if (ver) VisualTransformation.None else PasswordVisualTransformation()
    val teclado = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Done)
    val soloCifras = { t: String -> t.filter { it in '0'..'9' }.take(12) }
    AlertDialog(
        onDismissRequest = { BloqueoEscritorio.cancelar() },
        title = { Text(if (p.crear) stringResource(Res.string.esc_pin_crear_titulo) else p.titulo) },
        text = {
            Column {
                Text(if (p.crear) stringResource(Res.string.esc_pin_crear_desc) else p.subtitulo, style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(
                    pin, { pin = soloCifras(it); error = null }, label = { Text(stringResource(Res.string.esc_pin)) }, singleLine = true,
                    visualTransformation = oculto, keyboardOptions = teclado, keyboardActions = KeyboardActions(onDone = { aceptar() }),
                    trailingIcon = {
                        IconButton(onClick = { ver = !ver }) {
                            Icon(if (ver) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, stringResource(Res.string.esc_mostrar_pin))
                        }
                    },
                    modifier = Modifier.fillMaxWidth().focusRequester(foco),
                )
                if (p.crear) OutlinedTextField(
                    repetido, { repetido = soloCifras(it); error = null }, label = { Text(stringResource(Res.string.esc_pin_repetir)) }, singleLine = true,
                    visualTransformation = oculto, keyboardOptions = teclado, keyboardActions = KeyboardActions(onDone = { aceptar() }),
                    modifier = Modifier.fillMaxWidth(),
                )
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
            }
        },
        confirmButton = { TextButton(onClick = aceptar, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(Res.string.esc_aceptar)) } },
        dismissButton = { TextButton(onClick = { BloqueoEscritorio.cancelar() }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(Res.string.esc_cancelar)) } },
    )
}
