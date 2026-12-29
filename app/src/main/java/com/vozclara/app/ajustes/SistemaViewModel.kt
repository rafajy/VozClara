package com.vozclara.app.ajustes

import android.Manifest
import android.annotation.SuppressLint
import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.vozclara.app.R
import com.vozclara.app.comun.EstadoGlobal
import com.vozclara.app.comun.RegistroErrores
import com.vozclara.app.datos.ajustes.AjustesCopia
import com.vozclara.app.datos.ajustes.AjustesPrivacidad
import com.vozclara.app.datos.ajustes.MedicionVoz
import com.vozclara.app.datos.archivos.ArchivosAudio
import com.vozclara.app.datos.bd.TratamientoDao
import com.vozclara.app.datos.bd.AudioDao
import com.vozclara.app.datos.copia.CopiaSeguridad
import com.vozclara.app.datos.copia.CopiaWorker
import com.vozclara.app.datos.copia.Manifiesto
import com.vozclara.app.motores.asr.Cpu
import com.vozclara.app.motores.asr.PruebaRendimiento
import com.vozclara.app.motores.modelos.GestorModelos
import com.vozclara.app.motores.modelos.ModeloWhisper
import com.vozclara.app.motores.nube.GestorNube
import com.vozclara.nativo.Nativo
import com.vozclara.nativo.Whisper
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import kotlin.math.log10
import kotlin.math.sqrt

/** Uso del almacenamiento por categoría (bytes). */
data class UsoAlmacenamiento(
    val originales: Long, val tratados: Long, val modelos: Long, val caches: Long, val exportaciones: Long, val libre: Long,
) {
    val total: Long get() = originales + tratados + modelos + caches + exportaciones
}

/** Estado de la prueba de rendimiento de voz. */
sealed interface EstadoPrueba {
    data object Parada : EstadoPrueba
    data class Midiendo(val modelo: String?, val fraccion: Float) : EstadoPrueba
    data object SinAudio : EstadoPrueba
}

/** Resultado de la prueba de micrófono: nivel máximo y medio en dBFS. */
data class ResultadoMicro(val picoDb: Float, val mediaDb: Float)

@HiltViewModel
class SistemaViewModel @Inject constructor(
    @ApplicationContext private val contexto: Context,
    private val global: EstadoGlobal,
    private val modelos: GestorModelos,
    private val nube: GestorNube,
    private val archivos: ArchivosAudio,
    private val audioDao: AudioDao,
    private val tratamiento: TratamientoDao,
    private val copia: CopiaSeguridad,
    private val prueba: PruebaRendimiento,
) : ViewModel() {
    val ajustes = global.ajustes
    fun marcarTutorialVisto() = global.marcarTutorialVisto()

    // ── Privacidad ──
    fun cambiarPrivacidad(c: (AjustesPrivacidad) -> AjustesPrivacidad) = global.cambiarPrivacidad(c)
    fun cambiarSoloLocal(v: Boolean) = global.cambiarNube { it.copy(soloLocal = v) }
    fun borrarClaves() { nube.claves.borrarTodas() }

    /** Borra todos los datos de la app (Android la cierra al terminar). */
    fun borrarTodo() {
        contexto.getSystemService(ActivityManager::class.java)?.clearApplicationUserData()
    }

    // ── Almacenamiento ──
    private val _uso = MutableStateFlow<UsoAlmacenamiento?>(null)
    val uso: StateFlow<UsoAlmacenamiento?> = _uso.asStateFlow()

    fun refrescarUso() {
        viewModelScope.launch(Dispatchers.IO) {
            val audios = File(archivos.raiz, "audios").listFiles().orEmpty().filter { it.isDirectory }
            var originales = 0L; var tratados = 0L; var caches = 0L
            for (d in audios) for (f in d.walkTopDown().filter { it.isFile }) when {
                d.name.startsWith(".") -> caches += f.length()
                f.name == ArchivosAudio.NOMBRE_PCM16K || f.name.startsWith(ArchivosAudio.PREFIJO_PCM16K_TRATADO) || f.name == ArchivosAudio.NOMBRE_ONDA -> caches += f.length()
                f.name.startsWith(PREFIJO_TRATADO) -> tratados += f.length()
                else -> originales += f.length()
            }
            caches += contexto.cacheDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
            val modelosB = File(archivos.raiz, "modelos").walkTopDown().filter { it.isFile }.sumOf { it.length() }
            val export = contexto.getExternalFilesDir(null)?.walkTopDown()?.filter { it.isFile }?.sumOf { it.length() } ?: 0L
            _uso.value = UsoAlmacenamiento(originales, tratados, modelosB, caches, export, archivos.raiz.usableSpace)
        }
    }

    /** Borra cachés regenerables (16 kHz para transcribir, temporales y exportaciones compartidas). Devuelve bytes liberados. */
    fun limpiarCaches(alTerminar: (Long) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            var liberado = 0L
            // Con trabajos en marcha (o una copia), sus temporales y las copias de 16 kHz pueden estar en uso.
            val ocupado = runCatching {
                WorkManager.getInstance(contexto).getWorkInfosByTag(com.vozclara.app.trabajos.ColaTrabajos.ETIQUETA).get()
                    .any { it.state == WorkInfo.State.RUNNING }
            }.getOrDefault(true) || trabajoCopia.value?.state == WorkInfo.State.RUNNING
            if (!ocupado) File(archivos.raiz, "audios").listFiles().orEmpty().filter { it.isDirectory && !it.name.startsWith(".") }.forEach { d ->
                d.listFiles().orEmpty().filter {
                    it.isFile && (it.name == ArchivosAudio.NOMBRE_PCM16K || it.name.startsWith(ArchivosAudio.PREFIJO_PCM16K_TRATADO))
                }.forEach { liberado += it.length(); it.delete() }
            }
            // La caché compilada de Gemma («litertlm») se conserva: rehacerla tarda y puede estar en uso.
            val enUso = if (ocupado) setOf("litertlm", "copia", "tratamiento") else setOf("litertlm")
            contexto.cacheDir.listFiles().orEmpty().filter { it.name !in enUso }.forEach { f ->
                liberado += f.walkTopDown().filter { it.isFile }.sumOf { it.length() }
                f.deleteRecursively()
            }
            contexto.getExternalFilesDir(null)?.listFiles().orEmpty().forEach { f ->
                liberado += f.walkTopDown().filter { it.isFile }.sumOf { it.length() }
                f.deleteRecursively()
            }
            refrescarUso()
            withContext(Dispatchers.Main) { alTerminar(liberado) }
        }
    }

    /** Borra versiones tratadas que ya no usa ningún audio (y las de audios en la papelera). */
    fun borrarTratadosSinUso(alTerminar: (Long) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            var liberado = 0L
            for (a in audioDao.todos()) {
                val carpeta = archivos.carpeta(a.id)
                val vigentes = if (a.enPapelera) emptySet() else tratamiento.versiones(a.id).map { File(it.ruta).name }.toSet()
                carpeta.listFiles().orEmpty().filter { it.isFile && it.name.startsWith(PREFIJO_TRATADO) && it.name !in vigentes }.forEach {
                    liberado += it.length(); it.delete()
                }
                if (a.enPapelera) tratamiento.borrarVersiones(a.id)
            }
            refrescarUso()
            withContext(Dispatchers.Main) { alTerminar(liberado) }
        }
    }

    // ── Copia de seguridad ──
    fun cambiarCopia(c: (AjustesCopia) -> AjustesCopia) = global.cambiarCopia(c)

    /** Trabajo de copia manual en curso (exportar o importar): progreso 0–1, o null si no hay. */
    /** Conserva el acceso al archivo de la copia aunque el proceso muera y WorkManager repita el trabajo. */
    fun retenerPermiso(uri: Uri, escribir: Boolean) {
        val f = android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or (if (escribir) android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0)
        runCatching { contexto.contentResolver.takePersistableUriPermission(uri, f) }
    }

    val trabajoCopia: StateFlow<WorkInfo?> = WorkManager.getInstance(contexto).getWorkInfosForUniqueWorkFlow(CopiaWorker.TRABAJO_MANUAL)
        .map { l -> l.firstOrNull { !it.state.isFinished } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun exportar(uri: Uri, incluirModelos: Boolean) = CopiaWorker.exportar(contexto, uri, incluirModelos)
    fun importar(uri: Uri, reemplazar: Boolean) = CopiaWorker.importar(contexto, uri, reemplazar)

    /** Lee la cabecera de la copia elegida (null = no es una copia de VozClara o es de una versión más nueva). */
    fun leerCopia(uri: Uri, alLeer: (Result<Manifiesto>) -> Unit) {
        viewModelScope.launch {
            val r = runCatching {
                withContext(Dispatchers.IO) { contexto.contentResolver.openInputStream(uri)?.use { copia.leerManifiesto(it) } ?: error("sin entrada") }
            }
            alLeer(r)
        }
    }

    fun elegirCarpeta(uri: Uri) {
        runCatching {
            contexto.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        }
        global.cambiarCopia { it.copy(carpeta = uri.toString()) }
    }

    // ── Diagnóstico ──
    fun infoDispositivo(): List<Pair<Int, String>> {
        val am = contexto.getSystemService(ActivityManager::class.java)
        val mem = ActivityManager.MemoryInfo().also { am?.getMemoryInfo(it) }
        val nativo = if (Nativo.disponible()) runCatching { Whisper.infoSistema() }.getOrDefault("") else ""
        return listOf(
            R.string.diag_modelo to "${Build.MANUFACTURER} ${Build.MODEL}",
            R.string.diag_android to if (com.vozclara.app.comun.Plataforma.PC) Build.VERSION.RELEASE else "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
            R.string.diag_ram to android.text.format.Formatter.formatShortFileSize(contexto, mem.totalMem),
            R.string.diag_cpu to contexto.getString(R.string.diag_cpu_valor, Runtime.getRuntime().availableProcessors(), Cpu.nucleosGrandes(), modeloSoc()),
            R.string.diag_abi to Build.SUPPORTED_ABIS.joinToString(", "),
            R.string.diag_aceleracion to ((if (com.vozclara.app.comun.Plataforma.PC) listOf("SSE3", "AVX", "AVX2", "FMA", "F16C", "AVX512") else listOf("NEON", "DOTPROD", "I8MM", "FP16_VA")).filter { nativo.contains("$it = 1") }.joinToString(" · ").ifEmpty { "—" }),
            R.string.diag_version to com.vozclara.app.BuildConfig.VERSION_NAME,
        )
    }

    /** Modelos instalados por tipo y servicios de nube con clave. */
    fun estadoModelos(): List<Pair<Int, String>> {
        val c = modelos.catalogo
        fun cuenta(l: List<ModeloWhisper>) = "${l.count { modelos.instalado(it.id) }} / ${l.size}"
        return listOf(
            R.string.diag_modelos_voz to cuenta(c.whisper),
            R.string.diag_modelos_hablantes to cuenta(c.hablantes),
            R.string.diag_modelos_mejora to cuenta(c.mejora),
            R.string.diag_modelos_resumen to cuenta(c.llm),
            R.string.diag_claves to nube.configurados(nube.claves.guardadas.value).size.toString(),
        )
    }

    private val _micro = MutableStateFlow<ResultadoMicro?>(null)
    val micro: StateFlow<ResultadoMicro?> = _micro.asStateFlow()
    private val _probandoMicro = MutableStateFlow(false)
    val probandoMicro: StateFlow<Boolean> = _probandoMicro.asStateFlow()

    /** Graba 3 s (sin guardar nada) y mide el nivel. false = falta el permiso del micrófono. */
    @SuppressLint("MissingPermission")
    fun probarMicro(): Boolean {
        if (ContextCompat.checkSelfPermission(contexto, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return false
        if (_probandoMicro.value) return true
        _probandoMicro.value = true
        viewModelScope.launch(Dispatchers.IO) {
            val fr = 16_000
            val tam = maxOf(AudioRecord.getMinBufferSize(fr, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT), fr / 5 * 2)
            val r = runCatching {
                val rec = AudioRecord(MediaRecorder.AudioSource.MIC, fr, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, tam)
                try {
                    rec.startRecording()
                    val buf = ShortArray(fr / 10)
                    var pico = 0; var suma = 0.0; var n = 0L
                    val fin = System.currentTimeMillis() + 3_000
                    while (System.currentTimeMillis() < fin) {
                        val l = rec.read(buf, 0, buf.size)
                        if (l <= 0) break
                        for (i in 0 until l) { val v = kotlin.math.abs(buf[i].toInt()); if (v > pico) pico = v; suma += v.toDouble() * v; n++ }
                    }
                    rec.stop()
                    fun db(x: Double) = if (x <= 0) -96f else (20 * log10(x / 32768.0)).toFloat().coerceAtLeast(-96f)
                    ResultadoMicro(db(pico.toDouble()), db(if (n > 0) sqrt(suma / n) else 0.0))
                } finally { rec.release() }
            }.getOrNull()
            _micro.value = r ?: ResultadoMicro(-96f, -96f)
            _probandoMicro.value = false
        }
        return true
    }

    /** Errores y, desde la corrección 8, el registro de rendimiento (velocidad real de cada etapa pesada). */
    fun leerRegistro(): String {
        val errores = RegistroErrores.leer(contexto)
        val rendimiento = com.vozclara.app.comun.RegistroRendimiento.leer(contexto)
        if (rendimiento.isBlank()) return errores
        return buildString {
            if (errores.isNotBlank()) append(errores.trimEnd()).append("\n\n")
            append(contexto.getString(R.string.diag_registro_rendimiento)).append('\n').append(rendimiento)
        }
    }
    fun borrarRegistro() {
        RegistroErrores.borrar(contexto)
        com.vozclara.app.comun.RegistroRendimiento.borrar(contexto)
    }

    /** Copia el registro a la caché compartible y devuelve su URI (null si está vacío). */
    fun uriRegistro(): Uri? {
        val texto = leerRegistro().ifBlank { return null }
        val f = File(File(contexto.cacheDir, "exportes").apply { mkdirs() }, "VozClara_registro_errores.txt")
        f.writeText(contexto.getString(R.string.diag_registro_cabecera, com.vozclara.app.BuildConfig.VERSION_NAME, Build.MODEL, Build.VERSION.RELEASE) + "\n\n" + texto)
        return FileProvider.getUriForFile(contexto, contexto.packageName + ".archivos", f)
    }

    // ── Rendimiento de voz ──
    private val _prueba = MutableStateFlow<EstadoPrueba>(EstadoPrueba.Parada)
    val estadoPrueba: StateFlow<EstadoPrueba> = _prueba.asStateFlow()
    private var trabajoPrueba: Job? = null
    val catalogoVoz: List<ModeloWhisper> get() = modelos.catalogo.whisper
    fun instalado(id: String) = modelos.instalado(id)

    fun medir() {
        if (trabajoPrueba?.isActive == true) return
        trabajoPrueba = viewModelScope.launch {
            _prueba.value = EstadoPrueba.Midiendo(null, 0f)
            val r = runCatching { prueba.medir { m, p -> _prueba.value = EstadoPrueba.Midiendo(m?.nombre, p) } }.getOrNull()
            _prueba.value = if (r == null) EstadoPrueba.SinAudio else EstadoPrueba.Parada
        }
    }

    fun cancelarPrueba() { trabajoPrueba?.cancel(); _prueba.value = EstadoPrueba.Parada }

    fun recomendado(mediciones: List<MedicionVoz>): ModeloWhisper? = PruebaRendimiento.recomendar(mediciones, modelos.catalogo.whisper)

    fun usarComoPredeterminado(m: ModeloWhisper) = global.cambiarTranscripcion { it.copy(modelo = m.id) }
    fun borrarMediciones() = global.borrarMediciones()

    private companion object {
        const val PREFIJO_TRATADO = "tratado_"
    }
}

/** Modelo del SoC (Android 12+), o vacío. */
@Suppress("FunctionName")
private fun modeloSoc(): String = ""
