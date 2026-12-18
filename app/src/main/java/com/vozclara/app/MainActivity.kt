package com.vozclara.app

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.WindowManager
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import com.vozclara.app.comun.PantallaBloqueo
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
import androidx.compose.ui.semantics.clearAndSetSemantics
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
    @dagger.hilt.android.qualifiers.ApplicationContext private val contexto: android.content.Context,
    private val global: EstadoGlobal,
    private val peticiones: PeticionesApp,
    private val importador: ImportadorAudios,
    trabajos: com.vozclara.app.datos.bd.TrabajoDao,
) : ViewModel() {
    val ajustes = global.ajustes
    /** Hay trabajos en curso (no solo en cola: uno que espera al cargador no debe dejar la pantalla encendida). */
    val hayTrabajos = trabajos.observarActivos().map { l -> l.any { it.estado == com.vozclara.app.datos.bd.Trabajo.EN_CURSO } }.distinctUntilChanged()
        .stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.WhileSubscribed(5_000), false)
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

    // ── Bloqueo (Ajustes › Privacidad) ──
    /** Bloqueada al abrir (proceso nuevo); si el bloqueo está apagado no se muestra nunca. */
    private val _bloqueada = kotlinx.coroutines.flow.MutableStateFlow(true)
    val bloqueada: kotlinx.coroutines.flow.StateFlow<Boolean> = _bloqueada
    private var salidaEn: Long? = null
    fun desbloquear() { _bloqueada.value = false }
    fun alSalir(ahora: Long) { salidaEn = ahora }
    fun alVolver(ahora: Long) {
        val p = global.ajustes.value?.privacidad ?: return
        val fuera = salidaEn?.let { ahora - it } ?: return
        salidaEn = null
        if (com.vozclara.app.comun.Bloqueo.debeBloquear(p.bloqueo, p.minutosBloqueo, fuera)) _bloqueada.value = true
    }

    init {
        // Sin bloqueo activado al abrir, la app empieza desbloqueada (así activarlo después no la bloquea de golpe).
        viewModelScope.launch {
            val a = global.ajustes.filterNotNull().first()
            if (!a.privacidad.bloqueo || !com.vozclara.app.comun.Bloqueo.disponible(contexto)) _bloqueada.value = false
        }
    }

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
        installSplashScreen().apply {
            setKeepOnScreenCondition { vm.ajustes.value == null }
            // Salida suave: el logo crece un poco y todo se desvanece (sin animación si el sistema la tiene quitada).
            setOnExitAnimationListener { vista ->
                val escala = android.provider.Settings.Global.getFloat(contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
                if (escala == 0f) { vista.remove(); return@setOnExitAnimationListener }
                runCatching { vista.iconView.animate().scaleX(1.15f).scaleY(1.15f).setDuration(220L).start() }
                vista.view.animate().alpha(0f).setDuration(220L).withEndAction { vista.remove() }.start()
            }
        }
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) procesar(intent)
        enableEdgeToEdge()
        setContent {
            val ajustes by vm.ajustes.collectAsStateWithLifecycle()
            val modo by vm.modo.collectAsStateWithLifecycle()
            val peticion by vm.peticion.collectAsStateWithLifecycle()
            val bloqueada by vm.bloqueada.collectAsStateWithLifecycle()
            val a = ajustes ?: return@setContent
            val ocultar = a.privacidad.ocultarContenido
            val bloqueo = a.privacidad.bloqueo
            // Privacidad: FLAG_SECURE (sin capturas ni vista en Recientes); con bloqueo, tampoco miniatura en Recientes.
            // Corrección 8: con la app abierta y trabajos en marcha, la pantalla no se apaga si se pidió (con la pantalla
            // apagada Android puede dar a la app menos núcleos o más lentos y un trabajo largo tardar mucho más).
            val hayTrabajos by vm.hayTrabajos.collectAsStateWithLifecycle()
            val mantener = a.rendimiento.pantallaEncendida && hayTrabajos
            LaunchedEffect(mantener) {
                if (mantener) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
            LaunchedEffect(ocultar, bloqueo) {
                if (ocultar) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE) else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) setRecentsScreenshotEnabled(!(ocultar || bloqueo))
            }
            val oscuro = esTemaOscuro(a.tema)
            // Iconos de las barras del sistema acordes al tema elegido en la app (no solo al del sistema).
            LaunchedEffect(oscuro) {
                val estilo = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { oscuro }
                enableEdgeToEdge(statusBarStyle = estilo, navigationBarStyle = estilo)
            }
            TemaVozClara(tema = a.tema, colorDinamico = a.colorDinamico, apariencia = a.apariencia) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    // Bloqueada: el contenido de debajo no existe para TalkBack ni para otros servicios de accesibilidad.
                    val tapado = bloqueo && bloqueada
                    Box(if (tapado) Modifier.fillMaxSize().clearAndSetSemantics {} else Modifier.fillMaxSize()) {
                        if (!a.bienvenidaVista) {
                            PantallaBienvenida(modoInicial = a.modoUso, alTerminar = vm::terminarBienvenida)
                        } else {
                            AppVozClara(modo = modo, alCambiarModo = vm::cambiarModo, peticion = peticion, alPeticionHecha = vm::peticionHecha)
                        }
                    }
                    if (tapado) PantallaBloqueo(alDesbloquear = vm::desbloquear, alSalir = { moveTaskToBack(true) })
                }
            }
        }
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) vm.alSalir(SystemClock.elapsedRealtime())
    }

    override fun onStart() {
        super.onStart()
        vm.alVolver(SystemClock.elapsedRealtime())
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
