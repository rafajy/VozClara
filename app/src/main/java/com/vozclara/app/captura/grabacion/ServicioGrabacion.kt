package com.vozclara.app.captura.grabacion

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.service.quicksettings.TileService
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import com.vozclara.app.MainActivity
import com.vozclara.app.R
import com.vozclara.app.captura.ConfigGrabacion
import com.vozclara.app.comun.EstadoGlobal
import com.vozclara.app.datos.archivos.ArchivosAudio
import com.vozclara.app.datos.bd.Audio
import com.vozclara.app.datos.bd.AudioDao
import com.vozclara.app.datos.bd.Marcador
import com.vozclara.app.datos.bd.MarcadorDao
import com.vozclara.app.datos.bd.OrigenAudio
import com.vozclara.app.motores.audio.EscritorAudio
import com.vozclara.app.motores.audio.GeneradorOnda
import com.vozclara.app.motores.audio.crearEscritor
import com.vozclara.app.reproductor.ControlReproductor
import com.vozclara.app.datos.bd.Transcripcion
import com.vozclara.app.datos.bd.TranscripcionDao
import com.vozclara.app.motores.asr.MotorWhisperLocal
import com.vozclara.app.motores.asr.SegmentoAsr
import com.vozclara.app.motores.asr.vivo.ConfigVivo
import com.vozclara.app.motores.asr.vivo.MotorVivoLocal
import com.vozclara.app.motores.modelos.GestorModelos
import com.vozclara.app.motores.nube.GestorNube
import com.vozclara.app.motores.nube.vivo.MotorVivoNube
import com.vozclara.app.trabajos.TranscripcionWorker
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import java.io.File
import javax.inject.Inject
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Grabación en primer plano (tipo `microphone`): sigue con la pantalla apagada o fuera de la app.
 * Escritura incremental del archivo, onda precalculada, pausa/reanudar, marcadores y parada por silencio.
 * Al parar guarda el audio en la base de datos con nombre automático y lo deja como audio activo.
 */
@AndroidEntryPoint
class ServicioGrabacion : Service() {
    @Inject lateinit var control: ControlGrabacion
    @Inject lateinit var audioDao: AudioDao
    @Inject lateinit var marcadorDao: MarcadorDao
    @Inject lateinit var archivos: ArchivosAudio
    @Inject lateinit var global: EstadoGlobal
    @Inject lateinit var reproductor: ControlReproductor
    @Inject lateinit var modelos: GestorModelos
    @Inject lateinit var nube: GestorNube
    @Inject lateinit var transcripciones: TranscripcionDao
    @Inject lateinit var flujo: com.vozclara.app.trabajos.FlujoAutomatico

    private val ambito = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var hilo: Thread? = null
    @Volatile private var parar = false
    @Volatile private var pausada = false
    private val marcas = mutableListOf<Marcador>()
    @Volatile private var posicionMs = 0L
    private var bloqueo: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACCION_INICIAR -> {
                val config = intent.getStringExtra(EXTRA_CONFIG)?.let { runCatching { json.decodeFromString(ConfigGrabacion.serializer(), it) }.getOrNull() }
                // startForeground siempre antes de validar: si no, Android cierra la app (ForegroundServiceDidNotStartInTime).
                // Auditoría c31: también si ya hay una grabación (o se está guardando): cada startForegroundService lo exige.
                ServiceCompat.startForeground(
                    this, ID_NOTIF, notificacion(),
                    // En Android 10 el tipo se toma del manifiesto; la constante existe desde Android 11.
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0,
                )
                if (hilo != null) return START_NOT_STICKY
                // Si hay un audio sonando se pausa: el micrófono lo recogería.
                reproductor.pausar()
                if (config == null) { control.avisar(AvisoGrabacion.MICRO_NO_DISPONIBLE); detener() } else iniciar(config)
            }
            ACCION_PAUSAR -> if (hilo != null) { pausada = true; control.publicar { it.copy(fase = FaseGrabacion.PAUSADA) }; refrescar() }
            ACCION_REANUDAR -> if (hilo != null) { pausada = false; control.publicar { it.copy(fase = FaseGrabacion.GRABANDO) }; refrescar() }
            ACCION_MARCAR -> if (hilo != null) {
                synchronized(marcas) { marcas += Marcador(audioId = 0, tiempoMs = posicionMs, nota = intent.getStringExtra(EXTRA_NOTA).orEmpty()) }
                control.publicar { it.copy(marcadores = it.marcadores + 1) }
            }
            ACCION_PARAR -> { parar = true; if (hilo == null) detener() }
        }
        return START_NOT_STICKY
    }

    private fun iniciar(config: ConfigGrabacion) {
        val inicio = System.currentTimeMillis()
        val fuente: FuenteCaptura = try {
            if (config.archivoSimulado != null) FuenteSimulada(this, config.archivoSimulado.toUri())
            else FuenteMicrofono(this, config).also { if (it.sinMicroExterno) control.avisar(AvisoGrabacion.SIN_MICRO_EXTERNO) }
        } catch (e: Exception) {
            control.avisar(AvisoGrabacion.MICRO_NO_DISPONIBLE); detener(); return
        }
        val carpeta = archivos.carpetaTemporal(ArchivosAudio.PREFIJO_GRABACION)
        val nombreArchivo = "original.${config.formato.extension}"
        val fr = fuente.frecuencia; val ch = fuente.canales
        val escritor: EscritorAudio = try {
            crearEscritor(config.formato, File(carpeta, nombreArchivo), fr, ch, config.bits, config.bitrate)
        } catch (e: Exception) {
            fuente.liberar(); carpeta.deleteRecursively(); control.avisar(AvisoGrabacion.FORMATO_NO_COMPATIBLE); detener(); return
        }
        val vivo = config.vivo?.let { runCatching { crearVivo(it, fr) }.getOrNull() }
        bloqueo = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "VozClara:grabacion").apply { acquire(12 * 60 * 60 * 1000L) }
        parar = false; pausada = false; synchronized(marcas) { marcas.clear() }; posicionMs = 0
        control.reiniciar()
        control.publicar {
            it.copy(fase = FaseGrabacion.GRABANDO, simulada = config.archivoSimulado != null, vivo = config.vivo?.let { v -> EstadoVivo(v.etiqueta) })
        }
        if (vivo == null && config.vivo != null) control.publicarVivo {
            val local = config.vivo.motor == MotorWhisperLocal.ID || config.vivo.motor == com.vozclara.app.motores.asr.vivo.MotorVivoSherpa.ID
            it.copy(preparando = false, error = if (local) MotorWhisperLocal.MODELO_NO_CARGA else ERROR_SIN_CLAVE)
        }
        vivo?.arrancar()
        actualizarMosaico()
        hilo = Thread({ bucle(config, fuente, escritor, carpeta, nombreArchivo, inicio, vivo) }, "VozClara-grabacion").apply {
            priority = Thread.MAX_PRIORITY; start()
        }
    }

    /** Bucle de captura en un hilo propio (lecturas bloqueantes de AudioRecord). */
    /** Motor en vivo local o de nube; null si falta la clave del proveedor. */
    private fun crearVivo(c: ConfigVivo, frecuencia: Int): SesionVivo? {
        val motor = if (c.motor == MotorWhisperLocal.ID) {
            MotorVivoLocal(assets, modelos.archivo(c.modelo), c)
        } else if (c.motor == com.vozclara.app.motores.asr.vivo.MotorVivoSherpa.ID) {
            com.vozclara.app.motores.asr.vivo.FabricaVivo.crear(modelos, c) ?: return null
        } else {
            val p = nube.proveedor(c.motor) ?: return null
            val cred = nube.credenciales(p) ?: return null
            MotorVivoNube(p, cred, c)
        }
        return SesionVivo(motor, frecuencia, control)
    }

    private fun bucle(
        config: ConfigGrabacion, fuente: FuenteCaptura, escritor: EscritorAudio, carpeta: File, nombreArchivo: String, inicio: Long,
        vivo: SesionVivo?,
    ) {
        val fr = fuente.frecuencia; val ch = fuente.canales
        val onda = GeneradorOnda(fr)
        val buf = FloatArray((fr / 50) * ch) // bloques de 20 ms
        val ganancia = 10f.pow(config.gananciaDb / 20f)
        val historial = ArrayDeque<Float>()
        var tramas = 0L
        var picoVentana = 0f
        var tramasVentana = 0
        var silencioMs = 0L
        var saturadoHasta = 0L
        var enPausa = false
        var aviso: AvisoGrabacion? = null
        val limiteSilencioMs = config.minutosSilencio * 60_000L
        try {
            fuente.iniciar()
            while (!parar) {
                if (pausada) {
                    if (!enPausa) { fuente.pausar(); enPausa = true }
                    Thread.sleep(40); continue
                }
                if (enPausa) { fuente.reanudar(); enPausa = false }
                val n = fuente.leer(buf)
                if (n < 0) { aviso = AvisoGrabacion.FIN_SIMULACION; break }
                if (n == 0) continue
                var pico = 0f; var suma = 0.0
                for (i in 0 until n) {
                    var x = buf[i] * ganancia
                    if (x > 1f) x = 1f else if (x < -1f) x = -1f
                    buf[i] = x
                    val a = abs(x); if (a > pico) pico = a
                    suma += x * x
                }
                escritor.escribir(buf, n)
                vivo?.alimentar(buf, n, ch)
                onda.anadir(buf, n, ch)
                val tb = n / ch
                tramas += tb
                posicionMs = tramas * 1000 / fr
                val ahora = System.currentTimeMillis()
                if (pico >= 0.99f) saturadoHasta = ahora + 1500
                if (config.pararPorSilencio) {
                    val rmsDb = 10f * log10((suma / n).toFloat().coerceAtLeast(1e-10f))
                    silencioMs = if (rmsDb < config.umbralSilencioDb) silencioMs + tb * 1000L / fr else 0
                    if (silencioMs >= limiteSilencioMs) { aviso = AvisoGrabacion.PARADA_POR_SILENCIO; break }
                }
                if (pico > picoVentana) picoVentana = pico
                tramasVentana += tb
                if (tramasVentana >= fr / 20) { // la interfaz se actualiza 20 veces por segundo
                    historial.addLast(sqrt(picoVentana)) // raíz: escala más legible para la voz
                    while (historial.size > ControlGrabacion.PUNTOS_HISTORIAL) historial.removeFirst()
                    val db = if (picoVentana > 0f) 20f * log10(picoVentana) else -90f
                    val lista = historial.toList()
                    val pos = posicionMs
                    control.publicar { it.copy(transcurridoMs = pos, nivelDb = db.coerceAtLeast(-90f), saturado = ahora < saturadoHasta, historial = lista) }
                    picoVentana = 0f; tramasVentana = 0
                }
            }
        } catch (e: Exception) {
            aviso = if (tramas == 0L) AvisoGrabacion.MICRO_NO_DISPONIBLE else AvisoGrabacion.MICRO_INTERRUMPIDO
        } finally {
            fuente.liberar()
        }
        control.publicar { it.copy(fase = FaseGrabacion.GUARDANDO) }
        aviso?.let { control.avisar(it) }
        val duracion = tramas * 1000 / fr
        ambito.launch {
            try {
                runCatching { escritor.cerrar() }
                if (duracion < 300) {
                    vivo?.cancelar()
                    carpeta.deleteRecursively()
                    if (aviso == null) control.avisar(AvisoGrabacion.DEMASIADO_CORTA)
                } else {
                    onda.escribir(File(carpeta, ArchivosAudio.NOMBRE_ONDA))
                    // Primero se guarda el audio (fuera de la carpeta temporal): si el proceso muere mientras se termina
                    // el texto en vivo, la grabación no se pierde.
                    val g = guardar(config, carpeta, nombreArchivo, inicio, duracion, fr, ch)
                    if (vivo != null && config.vivo != null) {
                        control.publicarVivo { it.copy(terminando = true) }
                        val texto = runCatching { vivo.terminar(ESPERA_VIVO_MS) }.getOrDefault(emptyList())
                        val v = config.vivo
                        if (nube.proveedor(v.motor) != null && vivo.audioEnviadoMs > 0) runCatching { nube.contador.registrar(v.motor, 1, vivo.audioEnviadoMs) }
                        if (texto.isNotEmpty()) runCatching { guardarVivo(g.audioId, v, texto, duracion) }
                    }
                    control.marcarGuardada(g)
                    // Ajustes generales › «Acción tras grabar o importar» (después del texto en vivo).
                    runCatching { flujo.trasNuevoAudio(g.audioId) }
                }
            } catch (e: Exception) {
                control.avisar(AvisoGrabacion.ERROR_GUARDAR)
            } finally {
                hilo = null
                detener()
            }
        }
    }

    /** Guarda el audio y sus marcadores y lo deja como activo. El diálogo «Grabación guardada» lo abre quien llama. */
    private suspend fun guardar(
        config: ConfigGrabacion, carpeta: File, nombreArchivo: String, inicio: Long, duracion: Long, fr: Int, ch: Int,
    ): GrabacionGuardada {
        val plantilla = global.ajustes.value?.generales?.plantillaNombre.orEmpty()
        val n = audioDao.contarGrabadosDesde(inicioDelDia(inicio), OrigenAudio.GRABADO) + 1
        val nombre = NombresAuto.aplicar(plantilla.ifBlank { getString(R.string.grabacion_plantilla_defecto) }, inicio, n)
        val tam = File(carpeta, nombreArchivo).length()
        val id = audioDao.insertar(
            Audio(
                nombre = nombre, rutaOriginal = "", duracionMs = duracion, formato = config.formato.etiqueta,
                frecuencia = fr, canales = ch, tamanoBytes = tam, creadoEn = inicio, origen = OrigenAudio.GRABADO,
            ),
        )
        try {
            audioDao.cambiarRuta(id, archivos.consolidar(carpeta, id, nombreArchivo))
        } catch (e: Exception) {
            audioDao.borrarDefinitivo(id); throw e
        }
        val lista = synchronized(marcas) { marcas.map { it.copy(audioId = id) } }
        if (lista.isNotEmpty()) marcadorDao.insertar(lista)
        global.cambiarAudioActivo(id)
        return GrabacionGuardada(id, nombre)
    }

    /** Texto en vivo → transcripción VIVO activa (preliminar: se puede retranscribir con más calidad). */
    private suspend fun guardarVivo(audioId: Long, v: ConfigVivo, segmentos: List<SegmentoAsr>, duracion: Long) {
        val tid = transcripciones.insertar(
            Transcripcion(
                audioId = audioId, motor = v.motor, modelo = v.modelo, tipo = Transcripcion.TIPO_VIVO,
                opcionesJson = json.encodeToString(ConfigVivo.serializer(), v),
            ),
        )
        transcripciones.insertarSegmentos(segmentos.filter { it.texto.isNotBlank() }.map { TranscripcionWorker.aEntidad(tid, it.copy(finMs = it.finMs.coerceAtMost(duracion))) })
        transcripciones.activar(tid, audioId, duracion)
    }

    private fun detener() {
        bloqueo?.let { if (it.isHeld) it.release() }; bloqueo = null
        control.reiniciar()
        actualizarMosaico()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        // No se cancela [ambito]: si había una grabación, el guardado en curso debe terminar.
        parar = true
        bloqueo?.let { if (it.isHeld) it.release() }; bloqueo = null
        super.onDestroy()
    }

    private fun refrescar() {
        getSystemService(NotificationManager::class.java).notify(ID_NOTIF, notificacion())
        actualizarMosaico()
    }

    private fun actualizarMosaico() {
        runCatching { TileService.requestListeningState(this, ComponentName(this, MosaicoGrabar::class.java)) }
    }

    private fun notificacion(): android.app.Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CANAL) == null) {
            nm.createNotificationChannel(NotificationChannel(CANAL, getString(R.string.notif_canal_grabacion), NotificationManager.IMPORTANCE_LOW))
        }
        val abrir = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).setAction(MainActivity.ACCION_ABRIR_GRABAR).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val enPausa = pausada
        return NotificationCompat.Builder(this, CANAL)
            .setSmallIcon(R.drawable.ic_notif_grabar)
            .setContentTitle(getString(if (enPausa) R.string.notif_en_pausa else R.string.notif_grabando))
            .setContentText(getString(R.string.notif_toca_volver))
            .setContentIntent(abrir)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setUsesChronometer(!enPausa)
            .setWhen(System.currentTimeMillis() - posicionMs)
            .setShowWhen(!enPausa)
            .addAction(0, getString(if (enPausa) R.string.accion_reanudar else R.string.accion_pausar), pendiente(if (enPausa) ACCION_REANUDAR else ACCION_PAUSAR, 1))
            .addAction(0, getString(R.string.accion_marcar), pendiente(ACCION_MARCAR, 2))
            .addAction(0, getString(R.string.accion_parar), pendiente(ACCION_PARAR, 3))
            .build()
    }

    private fun pendiente(accion: String, codigo: Int): PendingIntent =
        PendingIntent.getService(this, codigo, Intent(this, ServicioGrabacion::class.java).setAction(accion), PendingIntent.FLAG_IMMUTABLE)

    companion object {
        const val ACCION_INICIAR = "com.vozclara.grabacion.INICIAR"
        const val ACCION_PAUSAR = "com.vozclara.grabacion.PAUSAR"
        const val ACCION_REANUDAR = "com.vozclara.grabacion.REANUDAR"
        const val ACCION_MARCAR = "com.vozclara.grabacion.MARCAR"
        const val ACCION_PARAR = "com.vozclara.grabacion.PARAR"
        private const val EXTRA_CONFIG = "config"
        private const val EXTRA_NOTA = "nota"
        private const val CANAL = "grabacion"
        private const val ID_NOTIF = 1001
        private val json = Json { ignoreUnknownKeys = true }
        private const val ESPERA_VIVO_MS = 20_000L
        /** Clave de error del vivo: falta la clave del proveedor. */
        const val ERROR_SIN_CLAVE = "SIN_CLAVE"

        /** Solo desde la interfaz visible (requisito de Android para servicios de micrófono). */
        fun iniciar(contexto: Context, config: ConfigGrabacion) {
            ContextCompat.startForegroundService(
                contexto,
                Intent(contexto, ServicioGrabacion::class.java).setAction(ACCION_INICIAR)
                    .putExtra(EXTRA_CONFIG, json.encodeToString(ConfigGrabacion.serializer(), config)),
            )
        }

        fun enviar(contexto: Context, accion: String, nota: String? = null) {
            contexto.startService(Intent(contexto, ServicioGrabacion::class.java).setAction(accion).apply { nota?.let { putExtra(EXTRA_NOTA, it) } })
        }
    }
}
