package com.vozclara.escritorio.ui

import com.vozclara.escritorio.captura.efectiva
import com.vozclara.app.comun.ModoUso
import com.vozclara.app.comun.TemaApp
import com.vozclara.app.datos.ajustes.AjustesApariencia
import com.vozclara.escritorio.datos.AjustesEscritorio
import com.vozclara.escritorio.datos.BaseDatosEscritorio
import com.vozclara.escritorio.datos.Carpetas
import com.vozclara.escritorio.datos.RepositorioAjustesEscritorio
import com.vozclara.app.datos.ajustes.AjustesGenerales
import com.vozclara.app.datos.bd.Audio
import com.vozclara.escritorio.captura.AjustesGrabacionEscritorio
import com.vozclara.escritorio.captura.GrabadorEscritorio
import com.vozclara.escritorio.captura.ImportadorEscritorio
import com.vozclara.escritorio.datos.ArchivosEscritorio
import com.vozclara.escritorio.reproductor.ReproductorEscritorio
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Collections

/** Estado de la app de escritorio (en Android lo reparte Hilt; aquí se construye a mano al arrancar). */
class EstadoApp {
    // La ruta del motor nativo debe estar puesta antes de que nada toque `Nativo` (se carga una sola vez).
    init { com.vozclara.escritorio.sistema.Arranque.prepararNativo() }

    /** Ámbito propio de DataStore: se cancela solo al cerrar, después de terminar las escrituras pendientes. */
    private val ambitoAjustes = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val escrituras: MutableSet<Job> = Collections.synchronizedSet(mutableSetOf())

    private val bdPerezosa = lazy { BaseDatosEscritorio.abrir(Carpetas.baseDatos) }
    val bd: BaseDatosEscritorio by bdPerezosa
    /** El Context de los sustitutos de Android: datos en ~/.local/share/VozClara y caché en ~/.cache/VozClara. */
    val contexto = android.content.Context(Carpetas.datos, Carpetas.cache)

    // Ajustes de E1–E2 al formato de Android antes de abrir el repositorio (una sola fuente para la ventana y las pantallas).
    init { runBlocking { runCatching { RepositorioAjustesEscritorio.migrar() } } }
    private val repoAjustes = RepositorioAjustesEscritorio(contexto)

    /** Se leen antes de abrir la ventana para que no parpadee el tema. */
    val ajustes: StateFlow<AjustesEscritorio> = repoAjustes.ajustes.let { flujo ->
        flujo.stateIn(ambitoAjustes, SharingStarted.Eagerly, runBlocking { flujo.first() })
    }

    private fun escribir(bloque: suspend () -> Unit) {
        val j = ambitoAjustes.launch { bloque() }
        escrituras += j
        j.invokeOnCompletion { escrituras -= j }
    }

    // Fase E2: archivos, importación, grabación y reproductor.
    /** Ámbito de la app para trabajos (importar…); se cancela al cerrar. */
    val ambito = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val archivos = com.vozclara.app.datos.archivos.ArchivosAudio(contexto)
    val reproductor = ReproductorEscritorio()

    init { enlazarInyector() }

    /**
     * Lo que en Android da Hilt (ModuloDatos y @ApplicationContext): las pantallas, ViewModels y trabajos compartidos
     * piden sus dependencias al [Inyector], que crea el resto por su constructor @Inject.
     */
    private fun enlazarInyector() {
        val i = com.vozclara.escritorio.di.Inyector
        i.reiniciar()
        i.enlazar(android.content.Context::class.java, contexto)
        i.enlazar(com.vozclara.app.datos.archivos.ArchivosAudio::class.java, archivos)
        i.enlazar(ReproductorEscritorio::class.java, reproductor)
        i.enlazar(com.vozclara.app.datos.ajustes.RepositorioAjustes::class.java, repoAjustes.android)
        i.enlazar(androidx.work.WorkManager::class.java, androidx.work.GestorTrabajosEscritorio.unico)
        i.proveedor(BaseDatosEscritorio::class.java) { bd }
        // Los DAO, como los @Provides de ModuloDatos: los métodos xxxDao() de la base de datos.
        BaseDatosEscritorio::class.java.methods.filter { it.parameterCount == 0 && it.name.endsWith("Dao") }.forEach { m ->
            @Suppress("UNCHECKED_CAST")
            i.proveedor(m.returnType as Class<Any>) { m.invoke(bd) }
        }
        // Huella y segmentación elegidas en Ajustes › Modelos de hablantes (como lee el GestorModelos de Android).
        val hablantes = { i.obtener(com.vozclara.app.comun.EstadoGlobal::class.java).ajustes.value?.transcripcion?.hablantes }
        i.proveedor(com.vozclara.app.motores.modelos.GestorModelos::class.java) {
            com.vozclara.app.motores.modelos.GestorModelos(contexto, { hablantes()?.huella }, { hablantes()?.segmentacion })
        }
    }
    val importador: ImportadorEscritorio by lazy {
        ImportadorEscritorio(bd.audioDao(), archivos, ambito, alImportar = { id -> repoAjustes.cambiarAudioActivo(id) },
            trasImportar = { id -> flujo.trasNuevoAudio(id) })
    }
    private val grabadorLazy = lazy {
        GrabadorEscritorio(bd.audioDao(), bd.marcadorDao(), archivos,
            vivo = com.vozclara.escritorio.di.Inyector.obtener(com.vozclara.escritorio.captura.VivoEscritorio::class.java),
            trasGuardar = { id -> if (!cerrandoApp) ambito.launch { runCatching { flujo.trasNuevoAudio(id) } } })
    }

    /**
     * Empieza a grabar con los ajustes de grabación y, si «Transcribir mientras grabo» está activado, el motor en vivo
     * elegido como en Android.
     */
    fun empezarGrabacion() {
        // Un solo arranque a la vez (doble clic, «Grabar ahora», --grabar): elegir el motor en vivo tarda un momento.
        if (grabador.ocupado() || !empezando.compareAndSet(false, true)) return
        ambito.launch {
            try {
                val a = ajustes.value
                val v = runCatching { com.vozclara.escritorio.di.Inyector.obtener(com.vozclara.escritorio.captura.VivoEscritorio::class.java).config() }
                    .onFailure { System.err.println("VozClara: no se pudo preparar el texto en vivo: ${it.javaClass.name}") }.getOrNull()
                grabador.iniciar(a.grabacion.efectiva(a.modo).copy(vivo = v), a.generales.plantillaNombre)
            } finally { empezando.set(false) }
        }
    }
    private val empezando = java.util.concurrent.atomic.AtomicBoolean(false)
    val grabador: GrabadorEscritorio by grabadorLazy
    /** Hay una grabación en curso o guardándose (cerrar ahora la perdería). */
    fun grabacionOcupada() = grabadorLazy.isInitialized() && grabador.ocupado()

    /**
     * ViewModels de las pantallas compartidas (Ventana lo da como LocalViewModelStoreOwner). Se limpia al empezar a
     * cerrar: así paran la pre-escucha y lo que tengan en marcha antes de cerrar la base de datos.
     */
    val almacenViewModels = androidx.lifecycle.ViewModelStore()

    init {
        // Temporales de importaciones o grabaciones cortadas por un cierre anterior.
        // Solo las de antes de abrir, con margen: Linux fecha los archivos con un reloj menos preciso (unos ms por
        // detrás), y una importación que empieza justo al abrir (audio pasado al AppImage) perdería su carpeta.
        val arranque = System.currentTimeMillis() - 10_000
        ambito.launch(Dispatchers.IO) { runCatching { archivos.limpiarTemporalesInterrumpidos(arranque) } }
        // Ajustes › Información de procesamiento para los avisos de los trabajos (sonido al terminar).
        ambito.launch {
            repoAjustes.android.ajustes.collect {
                com.vozclara.app.trabajos.Notificaciones.proceso = it.proceso
                // Ajustes › Rendimiento (aceleración del resumen, MTP, resúmenes a la vez), como VozClaraApp en Android.
                com.vozclara.app.trabajos.Condiciones.rendimiento = it.rendimiento
            }
        }
        // Micrófono elegido también para el laboratorio «por los altavoces» (AudioRecord de Android).
        ambito.launch { ajustes.collect { android.media.AudioRecord.dispositivo = it.grabacion.dispositivo } }
        // Papelera: se vacían los audios que llevan en ella más días de los elegidos (Android lo hace al arrancar).
        ambito.launch(Dispatchers.IO) {
            runCatching {
                val dias = repoAjustes.android.ajustes.first().diasPapelera
                com.vozclara.escritorio.di.Inyector.obtener(com.vozclara.app.datos.RepositorioAudios::class.java).purgarPapelera(dias)
            }
        }
        // Copia automática: se programa al cambiar su configuración. En el PC el temporizador solo corre con la app
        // abierta, así que al abrir se hace enseguida si ya tocaba (última copia más antigua que el periodo).
        ambito.launch {
            var primera = true
            repoAjustes.android.ajustes.map { Triple(it.copia.frecuencia, it.copia.carpeta, it.copia.conservar) }.distinctUntilChanged().collect {
                runCatching {
                    val c = repoAjustes.android.ajustes.first().copia
                    com.vozclara.app.datos.copia.CopiaWorker.programar(contexto, c)
                    val periodo = when (c.frecuencia) {
                        com.vozclara.app.datos.ajustes.FrecuenciaCopia.DIARIA -> 86_400_000L
                        com.vozclara.app.datos.ajustes.FrecuenciaCopia.SEMANAL -> 7 * 86_400_000L
                        else -> 0L
                    }
                    if (primera && periodo > 0 && c.carpeta != null && System.currentTimeMillis() - c.ultima >= periodo) {
                        androidx.work.WorkManager.getInstance(contexto).enqueueUniqueWork("copia_al_abrir", androidx.work.ExistingWorkPolicy.KEEP,
                            androidx.work.OneTimeWorkRequestBuilder<com.vozclara.app.datos.copia.CopiaWorker>()
                                .setInputData(androidx.work.workDataOf(com.vozclara.app.datos.copia.CopiaWorker.CLAVE_MODO to com.vozclara.app.datos.copia.CopiaWorker.MODO_AUTO))
                                .setInitialDelay(60, java.util.concurrent.TimeUnit.SECONDS).build())
                    }
                }
                primera = false
            }
        }
        // Trabajos que quedaron a medias al cerrar (o tras un cuelgue): «interrumpido», como en Android al arrancar.
        ambito.launch(Dispatchers.IO) {
            runCatching {
                com.vozclara.escritorio.di.Inyector.obtener(com.vozclara.app.trabajos.ColaTrabajos::class.java)
                    .repararInterrumpidos(contexto.getString(com.vozclara.app.R.string.trabajo_interrumpido))
            }
        }
    }

    fun cambiarAudioActivo(id: Long?) = escribir { repoAjustes.cambiarAudioActivo(id) }
    fun cambiarGrabacion(cambio: (AjustesGrabacionEscritorio) -> AjustesGrabacionEscritorio) = escribir { repoAjustes.cambiarGrabacion(cambio) }
    /** Ajustes de grabación de Android (texto en vivo: motor, modelo, latencia…). */
    fun cambiarGrabacionAndroid(cambio: (com.vozclara.app.captura.AjustesGrabacion) -> com.vozclara.app.captura.AjustesGrabacion) =
        escribir { repoAjustes.android.cambiarGrabacion(cambio) }
    fun cambiarGenerales(cambio: (AjustesGenerales) -> AjustesGenerales) = escribir { repoAjustes.cambiarGenerales(cambio) }

    /** Reproduce el original de [audio] en el mini-reproductor. */
    fun reproducir(audio: Audio, desdeMs: Long = 0) {
        reproductor.reproducir(audio.id, audio.nombre, archivos.absoluta(audio.rutaOriginal), audio.duracionMs, desdeMs = desdeMs)
    }

    fun cambiarModo(m: ModoUso) = escribir { repoAjustes.cambiarModo(m) }
    fun cambiarTema(t: TemaApp) = escribir { repoAjustes.cambiarTema(t) }
    fun cambiarColorDinamico(activo: Boolean) = escribir { repoAjustes.cambiarColorDinamico(activo) }
    fun cambiarApariencia(cambio: (AjustesApariencia) -> AjustesApariencia) = escribir { repoAjustes.cambiarApariencia(cambio) }

    /** Espera (como mucho 3 s) a que se guarden los ajustes, cierra la base de datos si se abrió y para DataStore. */
    /** «Hacerlo todo» de Android: mejorar → transcribir con hablantes → resumir, en cadena por la cola. */
    private val flujo get() = com.vozclara.escritorio.di.Inyector.obtener(com.vozclara.app.trabajos.FlujoAutomatico::class.java)

    fun hacerloTodo(id: Long) {
        cambiarAudioActivo(id)
        ambito.launch { runCatching { flujo.hacerloTodo(id) }.onFailure { System.err.println("VozClara: «Hacerlo todo» no arrancó: ${it.javaClass.name}") } }
    }

    /** Laboratorios en marcha (no son trabajos de la cola): se ven en la barra de la ventana y cuentan al cerrar. */
    val laboratorios: StateFlow<Map<String, com.vozclara.app.motores.laboratorio.AvanceLaboratorio>> by lazy {
        com.vozclara.escritorio.di.Inyector.obtener(com.vozclara.app.motores.laboratorio.RegistroLaboratorios::class.java).activos
    }

    /** Trabajos de la cola en curso o esperando (para avisar al cerrar). */
    fun trabajosActivos() = com.vozclara.escritorio.di.Inyector.obtener(com.vozclara.app.datos.bd.TrabajoDao::class.java).observarActivos()

    /** Al cerrar, la grabación se guarda después de parar la cola: su acción automática ya no se lanza. */
    @Volatile private var cerrandoApp = false

    fun cerrar() {
        cerrandoApp = true
        runCatching { almacenViewModels.clear() }
        reproductor.parar()
        // Laboratorios en marcha: se paran y se espera a que suelten el modelo (y guarden lo evaluado) antes de seguir.
        runBlocking(Dispatchers.IO) {
            com.vozclara.escritorio.di.Inyector.siExiste(com.vozclara.app.motores.laboratorio.RegistroLaboratorios::class.java)?.let { r ->
                if (r.activos.value.isNotEmpty()) {
                    r.pararTodos()
                    withTimeoutOrNull(15_000) { r.activos.first { it.isEmpty() } }
                }
            }
        }
        androidx.work.GestorTrabajosEscritorio.unico.cerrar()
        // Respuestas del chat (fuera de la cola) y el modelo local cargado: antes de cerrar la base de datos.
        runBlocking(Dispatchers.IO) {
            withTimeoutOrNull(10_000) {
                runCatching { com.vozclara.escritorio.di.Inyector.siExiste(com.vozclara.app.chat.GestorChat::class.java)?.cancelarTodas() }
                runCatching { com.vozclara.escritorio.di.Inyector.siExiste(com.vozclara.app.motores.llm.MotorLlmLocal::class.java)?.liberar() }
            }
        }
        // Sin límite: cerrar la base de datos mientras se guarda perdería la grabación (Main lo hace fuera de la interfaz
        // y con el aviso «Guardando la grabación…»).
        if (grabacionOcupada()) { grabador.detener(); grabador.esperar() }
        runBlocking(Dispatchers.IO) {
            withTimeoutOrNull(3_000) { escrituras.toList().joinAll() }
            ambitoAjustes.coroutineContext[Job]?.cancelAndJoin()
            androidx.datastore.preferences.cerrarPreferencias()
        }
        ambito.coroutineContext[Job]?.cancel()
        if (bdPerezosa.isInitialized()) runCatching { bd.close() }
    }
}
