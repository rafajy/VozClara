package com.vozclara.app

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.graphics.Color
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.core.content.IntentCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vozclara.app.bienvenida.PantallaBienvenida
import com.vozclara.app.comun.EstadoGlobal
import com.vozclara.app.captura.importacion.ImportadorAudios
import com.vozclara.app.comun.ModoUso
import com.vozclara.app.comun.Peticion
import com.vozclara.app.comun.PeticionesApp
import com.vozclara.app.datos.bd.OrigenAudio
import com.vozclara.app.comun.tema.TemaVozClara
import com.vozclara.app.comun.tema.esTemaOscuro
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

@HiltViewModel
class PrincipalViewModel @Inject constructor(
    private val global: EstadoGlobal,
    private val peticiones: PeticionesApp,
    private val importador: ImportadorAudios,
) : ViewModel() {
    val ajustes = global.ajustes
    val modo = global.modoUso
    val peticion = peticiones.navegar
    fun pedir(p: Peticion) = peticiones.pedir(p)
    fun peticionHecha() = peticiones.navegacionHecha()

    /** «Compartir con VozClara»: importa y abre Grabar e importar para ver el progreso. */
    fun importarCompartidos(uris: List<Uri>) {
        if (uris.isEmpty()) return
        importador.importar(uris, OrigenAudio.COMPARTIDO, null)
        peticiones.pedir(Peticion.ABRIR_GRABAR)
    }
    fun cambiarModo(m: ModoUso) = global.cambiarModo(m)
    fun terminarBienvenida(m: ModoUso) {
        global.cambiarModo(m)
        global.marcarBienvenidaVista()
    }
}

/** Única Activity de VozClara. */
@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    private val vm: PrincipalViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        // La pantalla de arranque se mantiene hasta leer los ajustes (evita parpadeo de tema o de bienvenida).
        installSplashScreen().setKeepOnScreenCondition { vm.ajustes.value == null }
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) procesar(intent)
        enableEdgeToEdge()
        setContent {
            val ajustes by vm.ajustes.collectAsStateWithLifecycle()
            val modo by vm.modo.collectAsStateWithLifecycle()
            val peticion by vm.peticion.collectAsStateWithLifecycle()
            val a = ajustes ?: return@setContent
            val oscuro = esTemaOscuro(a.tema)
            // Iconos de las barras del sistema acordes al tema elegido en la app (no solo al del sistema).
            LaunchedEffect(oscuro) {
                val estilo = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { oscuro }
                enableEdgeToEdge(statusBarStyle = estilo, navigationBarStyle = estilo)
            }
            TemaVozClara(tema = a.tema, colorDinamico = a.colorDinamico) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    if (!a.bienvenidaVista) {
                        PantallaBienvenida(modoInicial = a.modoUso, alTerminar = vm::terminarBienvenida)
                    } else {
                        AppVozClara(modo = modo, alCambiarModo = vm::cambiarModo, peticion = peticion, alPeticionHecha = vm::peticionHecha)
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        procesar(intent)
    }

    /** Acceso directo y mosaico («Grabar»), notificación de grabación y «Compartir con VozClara». */
    private fun procesar(intent: Intent?) {
        when (intent?.action) {
            ACCION_GRABAR -> vm.pedir(Peticion.GRABAR)
            ACCION_ABRIR_GRABAR -> vm.pedir(Peticion.ABRIR_GRABAR)
            ACCION_ABRIR_TEXTO -> vm.pedir(Peticion.ABRIR_TEXTO)
            ACCION_ABRIR_TRANSCRIBIR -> vm.pedir(Peticion.ABRIR_TRANSCRIBIR)
            ACCION_ABRIR_TRATAR -> vm.pedir(Peticion.ABRIR_TRATAR)
            ACCION_ABRIR_RESUMIR -> vm.pedir(Peticion.ABRIR_RESUMIR)
            Intent.ACTION_SEND -> vm.importarCompartidos(listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)))
            Intent.ACTION_SEND_MULTIPLE -> vm.importarCompartidos(IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty())
        }
    }

    companion object {
        const val ACCION_GRABAR = "com.vozclara.app.action.GRABAR"
        const val ACCION_ABRIR_GRABAR = "com.vozclara.app.action.ABRIR_GRABAR"
        const val ACCION_ABRIR_TEXTO = "com.vozclara.app.action.ABRIR_TEXTO"
        const val ACCION_ABRIR_TRANSCRIBIR = "com.vozclara.app.action.ABRIR_TRANSCRIBIR"
        const val ACCION_ABRIR_TRATAR = "com.vozclara.app.action.ABRIR_TRATAR"
        const val ACCION_ABRIR_RESUMIR = "com.vozclara.app.action.ABRIR_RESUMIR"
    }
}
