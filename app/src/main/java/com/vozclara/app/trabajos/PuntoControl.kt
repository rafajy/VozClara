package com.vozclara.app.trabajos

import java.io.File

/**
 * Punto de control de una transcripción local (bloque 2 de rendimiento): hasta dónde está transcrito el audio
 * ([hastaMs], en la línea del audio transcrito) y el último segmento guardado entonces. Si el sistema para el trabajo
 * (memoria, calor, límite de 6 h de Android 15+) o se cierra el proceso, al reanudarlo se borran los segmentos
 * posteriores (del tramo a medias) y se sigue desde [hastaMs] en vez de empezar de cero. [origen] es el archivo de
 * audio transcrito (lleva la firma de la versión tratada): si el audio se vuelve a tratar mientras la transcripción está
 * parada, el punto ya no vale.
 */
data class PuntoAsr(val hastaMs: Long, val ultimoSegmentoId: Long, val origen: String = "") {
    fun texto(): String = "$hastaMs $ultimoSegmentoId $origen".trim()

    companion object {
        fun archivo(carpetaAudio: File, transcripcionId: Long) = File(carpetaAudio, "reanudar_asr_$transcripcionId.txt")

        fun leer(texto: String): PuntoAsr? {
            val p = texto.trim().split(' ', limit = 3)
            if (p.size < 2) return null
            val hasta = p[0].toLongOrNull() ?: return null
            val ultimo = p[1].toLongOrNull() ?: return null
            return if (hasta >= 0 && ultimo >= 0) PuntoAsr(hasta, ultimo, p.getOrElse(2) { "" }) else null
        }

        fun leer(f: File): PuntoAsr? = runCatching { if (f.isFile) leer(f.readText()) else null }.getOrNull()

        /** Escritura atómica (temporal y renombrar): un cierre a mitad no deja un punto roto. */
        fun guardar(f: File, p: PuntoAsr) {
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.writeText(p.texto())
            if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
        }

        /** Progreso total al reanudar desde [reanudado] cuando el motor va por [p] (0–1) de lo que le queda. */
        fun progreso(desde: Long, hasta: Long, reanudado: Long, p: Float): Float {
            val total = (hasta - desde).coerceAtLeast(1)
            return (((reanudado - desde) + p * (hasta - reanudado)) / total.toFloat()).coerceIn(0f, 1f)
        }
    }
}
