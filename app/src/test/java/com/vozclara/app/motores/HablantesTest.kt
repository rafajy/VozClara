package com.vozclara.app.motores

import com.vozclara.app.comun.ModoUso
import com.vozclara.app.motores.asr.PalabraAsr
import com.vozclara.app.motores.asr.SegmentoAsr
import com.vozclara.app.motores.hablantes.Agrupador
import com.vozclara.app.motores.hablantes.AjustesHablantes
import com.vozclara.app.motores.hablantes.AlineadorHablantes
import com.vozclara.app.motores.hablantes.HuellaConocida
import com.vozclara.app.motores.hablantes.MotorHablantesLocal
import com.vozclara.app.motores.hablantes.PreajusteHablantes
import com.vozclara.app.motores.hablantes.PreajustesHablantes
import com.vozclara.app.motores.hablantes.Solapamiento
import com.vozclara.app.motores.hablantes.TurnoHablante
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.float
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HablantesTest {

    /** Huellas CAM++ reales de los tramos de los audios de prueba (calculadas en el PC con sherpa-onnx 2.0.4). */
    private fun huellas(nombre: String): Pair<List<Pair<Long, Long>>, List<FloatArray>> {
        val texto = javaClass.classLoader!!.getResource("hablantes/$nombre.json")!!.readText()
        val filas = Json.parseToJsonElement(texto) as JsonArray
        val ventanas = filas.map { it.jsonArray[0].jsonPrimitive.long to it.jsonArray[1].jsonPrimitive.long }
        val vectores = filas.map { f -> Agrupador.normalizar(f.jsonArray[2].jsonArray.map { it.jsonPrimitive.float }.toFloatArray()) }
        return ventanas to vectores
    }

    private fun agrupar(nombre: String, modo: ModoUso, a: AjustesHablantes): IntArray {
        val (ventanas, vectores) = huellas(nombre)
        val r = MotorHablantesLocal.agrupar(ventanas, vectores, PreajustesHablantes.resolver(modo, a, 4), emptyList())
        return r.turnos.map { it.hablante }.toIntArray()
    }

    // Verdad: entrevistador (0) — Ana (1) — Carlos (2), tres rondas.
    private val verdad3voces = intArrayOf(0, 0, 1, 2, 0, 1, 2, 0, 1, 2)

    @Test fun tresVocesEquilibradoDaTres() {
        val e = agrupar("conversacion_3voces", ModoUso.MEDIO, AjustesHablantes())
        assertEquals(verdad3voces.toList(), e.toList())
    }

    @Test fun simpleUsaEquilibrado() {
        val e = agrupar("conversacion_3voces", ModoUso.SIMPLE, AjustesHablantes(numero = 2, preajuste = PreajusteHablantes.REDUCIR))
        assertEquals(3, e.distinct().size)
    }

    @Test fun reducirVocesConDosDaDos() {
        val e = agrupar("conversacion_3voces", ModoUso.MEDIO, AjustesHablantes(numero = 2, preajuste = PreajusteHablantes.REDUCIR))
        assertEquals(2, e.distinct().size)
        // Ana (la voz femenina) queda sola.
        assertTrue((0 until e.size).filter { verdad3voces[it] == 1 }.all { e[it] == e[2] })
        assertTrue((0 until e.size).filter { verdad3voces[it] != 1 }.none { e[it] == e[2] })
    }

    @Test fun conRuidoYConEcoSalenTres() {
        assertEquals(3, agrupar("conversacion_ruido_zumbido", ModoUso.MEDIO, AjustesHablantes()).distinct().size)
        // Con eco aparece un grupo «fantasma» de ≈1 s que se une al más parecido.
        assertEquals(3, agrupar("conversacion_reverb", ModoUso.MEDIO, AjustesHablantes()).distinct().size)
    }

    @Test fun rangoMinimoMaximo() {
        val maximo2 = agrupar("conversacion_3voces", ModoUso.AVANZADO, AjustesHablantes(minimo = 1, maximo = 2))
        assertEquals(2, maximo2.distinct().size)
        val minimo4 = agrupar("conversacion_3voces", ModoUso.AVANZADO, AjustesHablantes(minimo = 4, maximo = 6))
        assertEquals(4, minimo4.distinct().size)
    }

    @Test fun preajustesYSensibilidad() {
        assertEquals(0.55f, PreajustesHablantes.umbral(0), 1e-4f)
        assertEquals(0.15f, PreajustesHablantes.umbral(100), 1e-4f)
        assertEquals(0.35f, PreajustesHablantes.resolver(ModoUso.MEDIO, AjustesHablantes(), 4).umbral, 1e-4f)
        val separar = PreajustesHablantes.resolver(ModoUso.MEDIO, AjustesHablantes(preajuste = PreajusteHablantes.SEPARAR), 4)
        val reducir = PreajustesHablantes.resolver(ModoUso.MEDIO, AjustesHablantes(preajuste = PreajusteHablantes.REDUCIR), 4)
        assertTrue(separar.umbral < 0.35f && reducir.umbral > 0.35f)
        assertTrue(separar.turnoMinimoMs < reducir.turnoMinimoMs)
        // La sensibilidad numérica y el rango solo en Avanzado.
        val a = AjustesHablantes(sensibilidad = 100, minimo = 2, maximo = 3)
        assertEquals(0.35f, PreajustesHablantes.resolver(ModoUso.MEDIO, a, 4).umbral, 1e-4f)
        assertNull(PreajustesHablantes.resolver(ModoUso.MEDIO, a, 4).minimo)
        val av = PreajustesHablantes.resolver(ModoUso.AVANZADO, a, 4)
        assertEquals(0.15f, av.umbral, 1e-4f)
        assertEquals(2, av.minimo)
        assertEquals(3, av.maximo)
        // Número fijo: sin rango ni unión de grupos pequeños.
        val fijo = PreajustesHablantes.resolver(ModoUso.AVANZADO, a.copy(numero = 4), 4)
        assertEquals(4, fijo.numFijo)
        assertNull(fijo.minimo)
        assertEquals(0L, fijo.grupoMinimoMs)
    }

    @Test fun agrupadorBasico() {
        val v = listOf(floatArrayOf(1f, 0f), floatArrayOf(0.99f, 0.1f), floatArrayOf(0f, 1f), floatArrayOf(0.1f, 0.99f)).map { Agrupador.normalizar(it) }
        assertEquals(listOf(0, 0, 1, 1), Agrupador.agrupar(v, 0.3f).toList())
        assertEquals(listOf(0, 0, 0, 0), Agrupador.agrupar(v, 0.3f, numFijo = 1).toList())
        assertEquals(4, Agrupador.agrupar(v, 0.3f, numFijo = 10).distinct().size)
        assertEquals(listOf(0), Agrupador.agrupar(v.take(1), 0.3f).toList())
        // Por encima del máximo de huellas se agrupan bloques consecutivos y cada ventana hereda el de su bloque.
        val largo = v + v.reversed()
        assertEquals(listOf(0, 0, 1, 1, 1, 1, 0, 0), Agrupador.agrupar(largo, 0.3f, maxVectores = 4).toList())
        assertEquals(0, Agrupador.agrupar(emptyList(), 0.3f).size)
    }

    @Test fun vocesConocidas() {
        val (ventanas, vectores) = huellas("conversacion_3voces")
        // «Registrada» con los dos primeros turnos de Ana y buscada en todo el audio.
        val ana = Agrupador.centroide(listOf(vectores[2], vectores[5]))
        val r = MotorHablantesLocal.agrupar(ventanas, vectores, PreajustesHablantes.resolver(ModoUso.MEDIO, AjustesHablantes(), 4), listOf(HuellaConocida(7, ana)))
        val grupoAna = r.turnos[2].hablante
        assertEquals(7L, r.hablantes[grupoAna].vozConocidaId)
        assertEquals(1, r.hablantes.count { it.vozConocidaId != null })
        // Sin reconocer voces conocidas.
        val sin = MotorHablantesLocal.agrupar(ventanas, vectores,
            PreajustesHablantes.resolver(ModoUso.MEDIO, AjustesHablantes(reconocerConocidas = false), 4), listOf(HuellaConocida(7, ana)))
        assertTrue(sin.hablantes.all { it.vozConocidaId == null })
        // Una voz ajena no se empareja.
        assertTrue(Agrupador.emparejar(listOf(Agrupador.normalizar(floatArrayOf(1f, 0f))), listOf(1L to Agrupador.normalizar(floatArrayOf(0f, 1f)))).isEmpty())
    }

    private fun palabra(t: String, i: Long, f: Long) = PalabraAsr(t, i, f, 0.9f)

    @Test fun alineaPalabrasYDivideSegmentos() {
        val seg = SegmentoAsr(0, 4000, "Hola, ¿qué tal? Muy bien.", 0.9f, listOf(
            palabra(" Hola,", 0, 500), palabra(" ¿qué", 600, 900), palabra(" tal?", 900, 1400),
            palabra(" Muy", 2000, 2600), palabra(" bien.", 2600, 3500),
        ))
        val turnos = listOf(TurnoHablante(0, 1500, 0), TurnoHablante(1900, 4000, 1))
        val r = AlineadorHablantes.alinear(listOf(seg), turnos)
        assertEquals(2, r.size)
        assertEquals("Hola, ¿qué tal?", r[0].segmento.texto)
        assertEquals(0, r[0].hablante)
        assertEquals("Muy bien.", r[1].segmento.texto)
        assertEquals(1, r[1].hablante)
        assertEquals(0L, r[0].segmento.inicioMs)
        assertEquals(2000L, r[1].segmento.inicioMs)
        assertEquals(4000L, r[1].segmento.finMs)
    }

    @Test fun cambioDeHablanteVaAlFinalDeFrase() {
        // Caso real del móvil (Whisper Base): «Ahora,» empieza 0,8 s antes del turno siguiente.
        val segs = listOf(
            SegmentoAsr(14080, 15700, "artificial. Ahora,", 0.9f, listOf(palabra(" artificial.", 14090, 15120), palabra(" Ahora,", 15170, 15700))),
            SegmentoAsr(15700, 18000, "¿qué opinas?", 0.9f, listOf(palabra(" ¿qué", 16100, 16400), palabra(" opinas?", 16400, 17000))),
        )
        val turnos = listOf(TurnoHablante(9900, 15200, 2), TurnoHablante(16000, 19200, 0))
        val r = AlineadorHablantes.alinear(segs, turnos)
        assertEquals(listOf("artificial.", "Ahora,", "¿qué opinas?"), r.map { it.segmento.texto })
        assertEquals(listOf(2, 0, 0), r.map { it.hablante })
        // Sin final de frase cerca, el cambio no se mueve.
        val sinPunto = AlineadorHablantes.alinear(listOf(SegmentoAsr(0, 4000, "uno dos tres cuatro", 0.9f, listOf(
            palabra(" uno", 0, 900), palabra(" dos", 900, 1900), palabra(" tres", 2000, 2900), palabra(" cuatro", 2900, 4000)))),
            listOf(TurnoHablante(0, 1950, 0), TurnoHablante(1950, 4000, 1)))
        assertEquals(listOf("uno dos", "tres cuatro"), sinPunto.map { it.segmento.texto })
    }

    @Test fun ajusteAFrasesNoBorraUnTurno() {
        // A «Bueno» | B «vale sí. pues» | C «mira»: mover A→B tras «sí.» no puede dejar a B sin palabras.
        val seg = SegmentoAsr(0, 2500, "Bueno vale sí. pues mira", 0.9f, listOf(
            palabra(" Bueno", 0, 400), palabra(" vale", 400, 800), palabra(" sí.", 800, 1200),
            palabra(" pues", 1200, 1600), palabra(" mira", 1600, 2500)))
        val turnos = listOf(TurnoHablante(0, 450, 0), TurnoHablante(450, 1650, 1), TurnoHablante(1650, 2500, 2))
        val r = AlineadorHablantes.alinear(listOf(seg), turnos, turnoMinimoMs = 0)
        assertEquals(listOf(0, 1, 2), r.map { it.hablante })
        assertEquals("pues", r[1].segmento.texto)
    }

    @Test fun turnoCortoSeFundeConElVecino() {
        val seg = SegmentoAsr(0, 3000, "uno dos tres cuatro", 0.9f, listOf(
            palabra(" uno", 0, 700), palabra(" dos", 700, 1400), palabra(" tres", 1400, 1600), palabra(" cuatro", 1600, 3000),
        ))
        // «tres» (200 ms) cae en otro hablante: con turno mínimo de 500 ms vuelve al dominante.
        val turnos = listOf(TurnoHablante(0, 1400, 0), TurnoHablante(1400, 1600, 1), TurnoHablante(1600, 3000, 0))
        val r = AlineadorHablantes.alinear(listOf(seg), turnos, turnoMinimoMs = 500)
        assertEquals(1, r.size)
        assertEquals("uno dos tres cuatro", r[0].segmento.texto)
        val sinFundir = AlineadorHablantes.alinear(listOf(seg), turnos, turnoMinimoMs = 0)
        assertEquals(3, sinFundir.size)
    }

    @Test fun segmentosSinPalabrasYHuecos() {
        val segs = listOf(
            SegmentoAsr(0, 2000, "Primero.", 1f, emptyList()),
            SegmentoAsr(2500, 4000, "Segundo.", 1f, emptyList()),
            SegmentoAsr(9000, 9500, "Lejos.", 1f, emptyList()),
        )
        val turnos = listOf(TurnoHablante(0, 2100, 0), TurnoHablante(2400, 4100, 1))
        val r = AlineadorHablantes.alinear(segs, turnos, turnoMinimoMs = 0)
        assertEquals(listOf(0, 1, 1), r.map { it.hablante })
        assertEquals("Primero.", r[0].segmento.texto)
    }

    @Test fun solapamientoVarios() {
        val turnos = listOf(TurnoHablante(0, 1000, 0), TurnoHablante(400, 1500, 1))
        assertEquals(AlineadorHablantes.VARIOS, AlineadorHablantes.hablanteDe(400, 1000, turnos, Solapamiento.VARIOS))
        assertEquals(0, AlineadorHablantes.hablanteDe(0, 600, turnos, Solapamiento.VARIOS))
        assertEquals(1, AlineadorHablantes.hablanteDe(300, 1200, turnos, Solapamiento.DOMINANTE))
    }

    @Test fun renumeraPorAparicion() {
        val s = SegmentoAsr(0, 1, "x", 1f, emptyList())
        val (r, grupos) = AlineadorHablantes.renumerar(listOf(
            com.vozclara.app.motores.hablantes.SegmentoHablado(s, 2),
            com.vozclara.app.motores.hablantes.SegmentoHablado(s, AlineadorHablantes.VARIOS),
            com.vozclara.app.motores.hablantes.SegmentoHablado(s, 0),
            com.vozclara.app.motores.hablantes.SegmentoHablado(s, 2),
        ))
        assertEquals(listOf(0, AlineadorHablantes.VARIOS, 1, 0), r.map { it.hablante })
        assertEquals(listOf(2, 0), grupos)
    }

    @Test fun unirPalabras() {
        assertEquals("Hola, qué tal", AlineadorHablantes.unir(listOf(palabra(" Hola", 0, 1), palabra(",", 0, 1), palabra("qué", 0, 1), palabra(" tal", 0, 1))))
    }
}
