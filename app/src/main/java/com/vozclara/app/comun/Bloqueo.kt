package com.vozclara.app.comun

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.vozclara.app.R

/**
 * Bloqueo de la app con la huella o el PIN/patrón del sistema (Ajustes › Privacidad). Usa el BiometricPrompt del
 * sistema con credencial del dispositivo permitida, así que no hace falta FragmentActivity.
 */
object Bloqueo {
    /** El móvil tiene PIN, patrón o contraseña (sin eso no se puede bloquear la app). */
    fun disponible(contexto: Context): Boolean =
        contexto.getSystemService(KeyguardManager::class.java)?.isDeviceSecure == true

    /** Margen tras salir de la app en «Inmediatamente» (para elegir un archivo o compartir sin volver a desbloquear). */
    const val MARGEN_MS = 15_000L

    /** ¿Hay que bloquear al volver tras [fueraMs] en segundo plano? */
    fun debeBloquear(activo: Boolean, minutos: Int, fueraMs: Long): Boolean =
        activo && fueraMs >= maxOf(minutos * 60_000L, MARGEN_MS)

    fun pedir(actividad: Activity, alDesbloquear: () -> Unit, alFallar: (String?) -> Unit) {
        if (!disponible(actividad)) { alDesbloquear(); return }
        val b = BiometricPrompt.Builder(actividad)
            .setTitle(actividad.getString(R.string.bloqueo_titulo))
            .setSubtitle(actividad.getString(R.string.bloqueo_subtitulo))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            b.setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL)
        } else {
            @Suppress("DEPRECATION")
            b.setDeviceCredentialAllowed(true)
        }
        runCatching {
            b.build().authenticate(CancellationSignal(), actividad.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) = alDesbloquear()
                override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) = alFallar(errString?.toString())
            })
        }.onFailure { alFallar(null) }
    }
}

/** Pantalla que tapa la app mientras está bloqueada. Pide la huella al aparecer. */
@Composable
fun PantallaBloqueo(alDesbloquear: () -> Unit, alSalir: () -> Unit) {
    val actividad = androidx.activity.compose.LocalActivity.current
    var mensaje by remember { mutableStateOf<String?>(null) }
    val pedir = { actividad?.let { Bloqueo.pedir(it, alDesbloquear) { m -> mensaje = m } } ?: Unit }
    LaunchedEffect(Unit) { pedir() }
    BackHandler { alSalir() }
    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface)
            // Tapa la app: ningún toque pasa a lo que hay debajo.
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
            .padding(32.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(Icons.Rounded.Lock, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(64.dp))
        Text(stringResource(R.string.bloqueo_pantalla), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
        Text(
            mensaje ?: stringResource(R.string.bloqueo_pantalla_desc),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
        )
        Button(onClick = { mensaje = null; pedir() }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.bloqueo_desbloquear)) }
    }
}
