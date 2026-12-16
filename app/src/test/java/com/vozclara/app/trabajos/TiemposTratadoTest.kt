package com.vozclara.app.trabajos

import com.vozclara.app.motores.asr.PalabraAsr
import com.vozclara.app.motores.asr.SegmentoAsr
import com.vozclara.app.tratamiento.MapaCadena
import com.vozclara.app.tratamiento.MapaTiempos
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

/** Fase 15: la transcripción de la versión tratada guarda los tiempos en la línea del original. */
class TiemposTratadoTest {
    // Se quitó [1000, 2000) del original: el tratado dura 1 s menos.
    private val mapa = MapaCadena(listOf(MapaTiempos(listOf(longArrayOf(1000, 2000)))))
    private val seg = SegmentoAsr(500, 2500, "hola qué tal", 0.9f, listOf(PalabraAsr("hola", 500, 900, 0.9f), PalabraAsr("tal", 1500, 2500, 0.9f)))

    @Test fun tratadoAOriginal() {
        val o = TranscripcionWorker.aOriginal(seg, mapa)
        assertEquals(500L, o.inicioMs)
        assertEquals(3500L, o.finMs)
        assertEquals(900L, o.palabras[0].finMs)
        assertEquals(2500L, o.palabras[1].inicioMs)
    }

    @Test fun idaYVuelta() {
        val vuelta = TranscripcionWorker.aTratado(TranscripcionWorker.aOriginal(seg, mapa), mapa)
        assertEquals(seg.inicioMs, vuelta.inicioMs)
        assertEquals(seg.finMs, vuelta.finMs)
        assertEquals(seg.palabras, vuelta.palabras)
    }

    @Test fun finEnUnionNoCubreElHueco() {
        val s = SegmentoAsr(500, 1000, "hola", 0.9f, listOf(PalabraAsr("hola", 500, 1000, 0.9f)))
        val o = TranscripcionWorker.aOriginal(s, mapa)
        assertEquals(1000L, o.finMs)
        assertEquals(1000L, o.palabras[0].finMs)
        // Lo que empieza en la unión sí va tras el hueco.
        assertEquals(2000L, TranscripcionWorker.aOriginal(SegmentoAsr(1000, 1500, "x", 1f, emptyList()), mapa).inicioMs)
    }

    @Test fun dosMapasEncadenados() {
        // 1.º quita [1000, 2000) del original; 2.º quita [3000, 4000) de su salida (= [4000, 5000) del original).
        val cadena = MapaCadena(listOf(MapaTiempos(listOf(longArrayOf(1000, 2000))), MapaTiempos(listOf(longArrayOf(3000, 4000)))))
        val o = TranscripcionWorker.aOriginal(SegmentoAsr(2500, 3500, "y", 1f, emptyList()), cadena)
        assertEquals(3500L, o.inicioMs)
        assertEquals(5500L, o.finMs)
    }

    @Test fun sinMapaNoCambia() {
        assertSame(seg, TranscripcionWorker.aOriginal(seg, null))
    }
}
