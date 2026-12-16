package com.vozclara.app.motores.nube

import android.content.Context
import com.vozclara.app.captura.FormatoGrabacion
import com.vozclara.app.comun.EstadoGlobal
import com.vozclara.app.motores.asr.AudioPcm
import com.vozclara.app.motores.asr.MotorTranscripcion
import com.vozclara.app.motores.asr.MotorWhisperLocal
import com.vozclara.app.motores.asr.OpcionesAsr
import com.vozclara.app.motores.asr.PalabraAsr
import com.vozclara.app.motores.asr.Prompt
import com.vozclara.app.motores.asr.ResultadoAsr
import com.vozclara.app.motores.asr.SegmentoAsr
import com.vozclara.app.motores.asr.TextoAsr
import com.vozclara.app.motores.audio.EscritorCodificado
import com.vozclara.app.motores.audio.EscritorWav
import com.vozclara.app.motores.audio.PreparadorAsr
import com.vozclara.app.motores.modelos.GestorModelos
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.coroutineContext

/** Aviso de cambio de proveedor: [a] es null si se sigue con el modelo local. */
data class CambioProveedor(val de: Proveedor, val a: Proveedor?, val motivo: TipoErrorNube)

/**
 * Transcripción en la nube con la cadena de proveedores de [OpcionesAsr.nube]. Trocea por silencios según el máximo
 * de cada proveedor, respeta el límite por minuto, reintenta con espera exponencial los fallos de red y de servidor,
 * y si un proveedor agota su cupo, llega a un límite por hora o falla su clave, sigue con el siguiente desde donde iba.
 * Si no queda ninguno y los fallos fueron pasajeros (cupos, límites, red), termina con el modelo local (si lo hay).
 * Respeta el modo solo local aunque se active con el trabajo ya en cola.
 */
@Singleton
class MotorNube @Inject constructor(
    @ApplicationContext private val contexto: Context,
    private val gestor: GestorNube,
    private val local: MotorWhisperLocal,
    private val modelos: GestorModelos,
    private val global: EstadoGlobal,
) : MotorTranscripcion {
    override val id = ID
    override val esLocal = false
    override val soportaHablantes = true
    override val soportaVivo = false

    fun nombre(id: String): String = gestor.proveedor(id)?.nombre ?: id

    /** Proveedor y modelo que hicieron el último trozo (para guardarlo en la transcripción). */
    @Volatile var ultimoMotor: Pair<String, String>? = null
        private set

    override suspend fun transcribir(
        audio: AudioPcm, opciones: OpcionesAsr, progreso: (Float, String?) -> Unit, alSegmento: (SegmentoAsr) -> Unit,
    ): ResultadoAsr = transcribir(audio, opciones, { f, _ -> progreso(f, null) }, alSegmento, {})

    suspend fun transcribir(
        audio: AudioPcm,
        opciones: OpcionesAsr,
        progreso: (Float, Proveedor?) -> Unit,
        alSegmento: (SegmentoAsr) -> Unit,
        alCambiar: (CambioProveedor) -> Unit,
    ): ResultadoAsr {
        val cadena = opciones.nube.mapNotNull { gestor.proveedor(it) }
        if (cadena.isEmpty()) throw ErrorNube(TipoErrorNube.CLAVE, detalle = "sin proveedores")
        val total = (audio.hastaMs - audio.desdeMs).coerceAtLeast(1)
        val minMax = cadena.minOf { it.maxSegundosTrozo } * 1000L
        val energia = if (total > minMax) withContext(Dispatchers.IO) { energia(audio.wav16k) } else FloatArray(0)
        val terminos = opciones.vocabulario.split(',', ';', '\n').map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        val segmentos = ArrayList<SegmentoAsr>()
        val carpeta = File(contexto.cacheDir, "nube").apply { mkdirs() }
        /** Máximo de trozo reducido tras un 413 (proveedor → ms). */
        val maximos = HashMap<String, Long>()

        var i = 0
        /** Número de trozo: las etiquetas de hablante de la nube solo valen dentro de cada trozo. */
        var numTrozo = 0
        var pos = audio.desdeMs
        var conservarDesde = audio.desdeMs
        var primerError: ErrorNube? = null
        // El respaldo local vale si los fallos son pasajeros (cupo, crédito, límites, red, servidor); no si falla una clave o la petición.
        var respaldoPermitido = true
        var primerMotor: Pair<String, String>? = null
        ultimoMotor = null
        progreso(0f, cadena.first())

        while (pos < audio.hastaMs) {
            coroutineContext.ensureActive()
            // Modo solo local activado después de encolar (o al reanudar): no se envía nada más.
            val soloLocal = global.ajustes.value?.nube?.soloLocal == true
            val p = if (soloLocal) null else cadena.getOrNull(i)
            if (p == null) {
                if (respaldoPermitido && opciones.respaldoLocal && opciones.modelo.isNotBlank() && modelos.instalado(opciones.modelo)) {
                    val r = local.transcribir(AudioPcm(audio.wav16k, audio.duracionMs, conservarDesde, audio.hastaMs), opciones,
                        { f, _ -> progreso(((conservarDesde - audio.desdeMs) + f * (audio.hastaMs - conservarDesde)) / total.toFloat(), null) },
                        { s -> segmentos += s; alSegmento(s) })
                    ultimoMotor = MotorWhisperLocal.ID to opciones.modelo
                    // Si la nube hizo una parte, la transcripción se atribuye al primer proveedor que se usó.
                    val (motor, modelo) = primerMotor ?: (MotorWhisperLocal.ID to opciones.modelo)
                    return ResultadoAsr(motor, modelo, segmentos, r.cancelado)
                }
                if (soloLocal) throw ErrorNube(TipoErrorNube.SOLO_LOCAL)
                throw primerError ?: ErrorNube(TipoErrorNube.CUPO)
            }
            val credenciales = gestor.credenciales(p)
            val modelo = p.modeloHablantes.takeIf { opciones.conHablantes && it.isNotEmpty() } ?: opciones.modelosNube[p.id] ?: p.modelos.first()
            val maximo = maximos[p.id] ?: (p.maxSegundosTrozo * 1000L)
            val plan = TroceadoNube.planificar(pos, audio.hastaMs, maximo, energia, conservarDesde)
            val trozo = plan.first()
            val pausaHora = gestor.contador.esperaPorHora(p.id, p.limites.audioSegHora, trozo.duracionMs)
            if (pausaHora != null) gestor.contador.pausar(p.id, pausaHora)
            val cambio: TipoErrorNube? = when {
                // «Usar la nube solo con Wi‑Fi» y la red actual es de datos: como sin red (pasa al respaldo local si lo hay).
                global.ajustes.value?.rendimiento?.nubeSoloWifi == true && com.vozclara.app.comun.Red.esMedida(contexto) -> TipoErrorNube.RED
                credenciales == null -> TipoErrorNube.CLAVE
                LogicaCupos.agotado(p, gestor.contador.estado(p.id)) -> TipoErrorNube.CUPO
                gestor.contador.pausadoHasta(p.id) != null -> TipoErrorNube.LIMITE
                else -> null
            }
            if (cambio != null) {
                if (cambio == TipoErrorNube.CLAVE) {
                    respaldoPermitido = false
                    primerError = primerError ?: ErrorNube(TipoErrorNube.CLAVE, detalle = p.nombre).also { it.proveedor = p }
                } else if (primerError == null) {
                    primerError = ErrorNube(cambio, detalle = p.nombre).also { it.proveedor = p }
                }
                i++
                alCambiar(CambioProveedor(p, cadena.getOrNull(i), cambio))
                continue
            }
            progreso((trozo.conservarDesdeMs - audio.desdeMs) / total.toFloat(), p)
            val archivo = File(carpeta, "${UUID.randomUUID()}.${p.formatoTrozo}")
            var reintentarMasPequeno = false
            val resultado = try {
                withContext(Dispatchers.IO) { escribirTrozo(audio.wav16k, trozo, p.formatoTrozo, archivo) }
                conReintentos {
                    gestor.contador.esperarTurno(p.id, p.limites.peticionesMin)
                    ApisNube.transcribir(p, credenciales!!, archivo, trozo.duracionMs, PeticionNube(
                        modelo = modelo, terminos = terminos, prompt = Prompt.inicial(opciones.vocabulario),
                        hablantes = opciones.conHablantes && p.hablantes, numHablantes = opciones.numHablantes,
                    ))
                }
            } catch (e: ErrorNube) {
                when (e.tipo) {
                    TipoErrorNube.CUPO, TipoErrorNube.CREDITO -> gestor.contador.marcarAgotado(p.id)
                    // Límite por minuto u hora que no se pasa esperando: pausa solo ese tiempo (10 min si no lo dice).
                    TipoErrorNube.LIMITE -> gestor.contador.pausar(p.id, System.currentTimeMillis() + (e.esperaS ?: 600L) * 1000)
                    TipoErrorNube.RED, TipoErrorNube.SERVIDOR -> Unit
                    // 413: se vuelve a intentar con el mismo proveedor y trozos de la mitad (mínimo 1 min).
                    TipoErrorNube.GRANDE -> if (trozo.duracionMs > 120_000) {
                        maximos[p.id] = trozo.duracionMs / 2; reintentarMasPequeno = true
                    } else respaldoPermitido = false
                    else -> respaldoPermitido = false
                }
                if (!reintentarMasPequeno) {
                    if (primerError == null || (primerError.tipo in PASAJEROS && e.tipo !in PASAJEROS)) primerError = e.conProveedor(p)
                    i++
                    alCambiar(CambioProveedor(p, cadena.getOrNull(i), e.tipo))
                }
                null
            } finally {
                archivo.delete()
            }
            if (resultado == null) continue
            gestor.contador.registrar(p.id, 1, trozo.duracionMs)
            ultimoMotor = p.id to modelo
            if (primerMotor == null) primerMotor = p.id to modelo
            numTrozo++
            for (s0 in TroceadoNube.ajustar(trozo, resultado)) {
                val s = s0.copy(hablante = s0.hablante?.let { "$numTrozo|$it" })
                val limpio = limpiar(s, opciones) ?: continue
                segmentos += limpio
                alSegmento(limpio)
            }
            val siguiente = plan.getOrNull(1) ?: break
            pos = siguiente.desdeMs
            conservarDesde = siguiente.conservarDesdeMs
        }
        progreso(1f, null)
        val (motor, modelo) = primerMotor ?: (cadena.first().id to (opciones.modelosNube[cadena.first().id] ?: ""))
        return ResultadoAsr(motor, modelo, segmentos)
    }

    /**
     * Reintentos: red y servidor hasta 3 veces (2, 4 y 8 s); límite por minuto hasta 5 veces esperando lo que diga
     * el proveedor (o 20 s, como mucho 2 min). Los demás errores se propagan enseguida.
     */
    private suspend fun <T> conReintentos(bloque: suspend () -> T): T {
        var fallosRed = 0
        var esperasLimite = 0
        while (true) {
            try {
                return bloque()
            } catch (e: ErrorNube) {
                when {
                    (e.tipo == TipoErrorNube.RED || e.tipo == TipoErrorNube.SERVIDOR) && fallosRed < 3 -> {
                        delay(2_000L shl fallosRed); fallosRed++
                    }
                    // Espera corta (por minuto): se espera aquí; una larga (por hora) o 5 esperas sin éxito: se pausa y se cambia.
                    e.tipo == TipoErrorNube.LIMITE && esperasLimite < 5 && (e.esperaS ?: 20L) <= 120 -> {
                        delay((e.esperaS ?: 20L).coerceAtLeast(1) * 1000); esperasLimite++
                    }
                    else -> throw e
                }
            }
        }
    }

    /** Quita alucinaciones de Whisper, muletillas y pasa números a letras, como el motor local. */
    private fun limpiar(s: SegmentoAsr, o: OpcionesAsr): SegmentoAsr? {
        if (Prompt.esAlucinacion(s.texto)) return null
        var palabras = s.palabras
        var texto = s.texto
        if (o.quitarMuletillas) {
            val base = palabras.ifEmpty { texto.split(' ').filter { it.isNotBlank() }.map { PalabraAsr(" $it", s.inicioMs, s.finMs, s.confianza) } }
            val sin = TextoAsr.quitarMuletillas(base)
            texto = TextoAsr.unir(sin)
            if (palabras.isNotEmpty()) palabras = sin
        }
        if (!o.numerosEnCifras) texto = TextoAsr.numerosALetras(texto)
        if (texto.isBlank()) return null
        return s.copy(texto = texto, palabras = palabras)
    }

    /** Copia [desde, hasta) del WAV de 16 kHz a un FLAC (o WAV) sin cargarlo entero en memoria. */
    private fun escribirTrozo(wav: File, t: TrozoNube, formato: String, destino: File) {
        val escritor = if (formato == "wav") EscritorWav(destino, PreparadorAsr.FRECUENCIA, 1, 16)
        else EscritorCodificado(destino, FormatoGrabacion.FLAC, PreparadorAsr.FRECUENCIA, 1, 0)
        try {
            var a = t.desdeMs
            while (a < t.hastaMs) {
                val b = minOf(a + 5_000, t.hastaMs)
                val m = PreparadorAsr.leer(wav, a, b)
                if (m.isEmpty()) break
                escritor.escribir(m, m.size)
                a = b
            }
        } finally {
            escritor.cerrar()
        }
    }

    /** Energía media de cada ventana de 100 ms del WAV de 16 kHz (para cortar en silencios). */
    private fun energia(wav: File): FloatArray {
        val muestrasVentana = PreparadorAsr.FRECUENCIA / 10
        val n = ((wav.length() - 44).coerceAtLeast(0) / 2 / muestrasVentana).toInt()
        val res = FloatArray(n)
        val buf = ByteArray(muestrasVentana * 2 * 100)
        RandomAccessFile(wav, "r").use { raf ->
            raf.seek(44)
            var v = 0
            while (v < n) {
                val leer = minOf(100, n - v)
                raf.readFully(buf, 0, leer * muestrasVentana * 2)
                val sb = ByteBuffer.wrap(buf, 0, leer * muestrasVentana * 2).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                for (k in 0 until leer) {
                    var e = 0.0
                    for (j in 0 until muestrasVentana) { val x = sb.get() / 32768.0; e += x * x }
                    res[v + k] = (e / muestrasVentana).toFloat()
                }
                v += leer
            }
        }
        return res
    }

    private fun ErrorNube.conProveedor(p: Proveedor) = ErrorNube(tipo, codigo, esperaS, detalle.ifBlank { p.nombre }).also { it.proveedor = p }

    companion object {
        const val ID = "nube"
        /** Fallos que no dicen nada malo de la configuración: si el primero fue de estos, se informa del siguiente. */
        private val PASAJEROS = setOf(TipoErrorNube.CUPO, TipoErrorNube.CREDITO, TipoErrorNube.LIMITE, TipoErrorNube.RED, TipoErrorNube.SERVIDOR)
    }
}
