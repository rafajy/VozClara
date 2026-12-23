package com.vozclara.app.motores.laboratorio

import com.vozclara.app.motores.audio.PreparadorAsr
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Corrección 14: piezas comunes de los laboratorios (transcripción, hablantes y resúmenes). */
internal object ComunLab {

    /**
     * Ventana al azar de [ventanaMs] con voz continua (sin silencios de más de 2 s) del PCM 16 kHz [wav]. La energía se
     * lee por trozos de 5 min: leer 1 h entera pedía 230 MB y daba OutOfMemoryError (c27). Sin ventana así, el principio.
     */
    fun elegirVentana(wav: File, durMs: Long, ventanaMs: Long, maxSilencioMs: Int = LaboratorioModelos.MAX_SILENCIO_MS): Pair<Long, Long> {
        val ventana = ventanaMs.coerceAtMost(durMs)
        val marco = PreparadorAsr.FRECUENCIA * LogicaLaboratorio.MARCO_MS / 1000
        val trozoMs = 300_000L
        val db = DoubleArray((durMs / LogicaLaboratorio.MARCO_MS).toInt())
        var n = 0
        var t = 0L
        while (t < durMs && n < db.size) {
            LogicaLaboratorio.energiaDb(PreparadorAsr.leer(wav, t, minOf(t + trozoMs, durMs)), marco).forEach { if (n < db.size) db[n++] = it }
            t += trozoMs
        }
        val voz = LogicaLaboratorio.vozDesdeDb(db.copyOf(n))
        val marcos = (ventana / LogicaLaboratorio.MARCO_MS).toInt()
        val inicio = LogicaLaboratorio.elegirVentana(voz, marcos, maxSilencioMs / LogicaLaboratorio.MARCO_MS) ?: 0
        val a = inicio.toLong() * LogicaLaboratorio.MARCO_MS
        return a to (a + ventana).coerceAtMost(durMs)
    }

    /** Copia [desdeMs, hastaMs) del PCM 16 kHz a un WAV propio [destino] (para escucharlo en el laboratorio). */
    fun guardarTrozo(wav: File, desdeMs: Long, hastaMs: Long, destino: File) {
        val tmp = File(destino.path + ".tmp")
        var bytes = 0L
        tmp.outputStream().buffered().use { o ->
            // Primero la cabecera con tamaño 0; se reescribe al final (por bloques de 1 min: no carga 10 min en memoria).
            o.write(com.vozclara.app.motores.audio.EscritorWav.cabeceraWav(PreparadorAsr.FRECUENCIA, 1, 16, 0L))
            var t = desdeMs
            while (t < hastaMs) {
                val fin = minOf(hastaMs, t + 60_000L)
                val pcm = PreparadorAsr.leer(wav, t, fin)
                val b = java.nio.ByteBuffer.allocate(pcm.size * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                for (v in pcm) b.putShort((v * 32767f).toInt().coerceIn(-32768, 32767).toShort())
                o.write(b.array())
                bytes += pcm.size * 2L
                t = fin
            }
        }
        java.io.RandomAccessFile(tmp, "rw").use { r ->
            r.seek(0); r.write(com.vozclara.app.motores.audio.EscritorWav.cabeceraWav(PreparadorAsr.FRECUENCIA, 1, 16, bytes))
        }
        tmp.renameTo(destino)
    }

    /** Añade [texto] al registro [f]; si pasa de [maxBytes], se queda con la segunda mitad (desde un «===»). */
    fun anotar(f: File, texto: String, maxBytes: Int = 512 * 1024) = synchronized(ComunLab) {
        runCatching {
            f.appendText(texto)
            if (f.length() > maxBytes) f.writeText(f.readText().takeLast(maxBytes / 2).substringAfter("\n==="))
        }
    }

    fun fecha(): String = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).format(Date())

    fun hora(ms: Long): String {
        val s = ms / 1000
        return if (s >= 3600) "%d:%02d:%02d".format(Locale.ROOT, s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(Locale.ROOT, s / 60, s % 60)
    }
}
