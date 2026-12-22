package com.vozclara.app.motores

import com.vozclara.app.comun.ModoUso
import com.vozclara.app.motores.asr.AjustesTranscripcion
import com.vozclara.app.motores.asr.Eleccion
import com.vozclara.app.motores.asr.MotorElegido
import com.vozclara.app.motores.asr.MotivoSinNube
import com.vozclara.app.motores.asr.SelectorMotores
import com.vozclara.app.motores.modelos.CalidadAsr
import com.vozclara.app.motores.modelos.CatalogoModelos
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SelectorMotoresTest {
    private val c = CatalogoModelos.desdeTexto(File("src/main/assets/catalogo_modelos.json").readText())
    private fun elegir(modo: ModoUso, a: AjustesTranscripcion, vararg instalados: String) =
        SelectorMotores.elegir(modo, a, c, { it in instalados }, 6)

    @Test fun simpleUsaPredeterminadoOMejorInstalado() {
        val e = elegir(ModoUso.SIMPLE, AjustesTranscripcion(), "ggml-large-v3-turbo-q5_0") as Eleccion.Local
        assertEquals("ggml-large-v3-turbo-q5_0", e.opciones.modelo)
        assertEquals(3, e.opciones.haz)
        assertEquals(6, e.opciones.hilos)
        val otro = elegir(ModoUso.SIMPLE, AjustesTranscripcion(), "ggml-base-q5_1") as Eleccion.Local
        assertEquals("ggml-base-q5_1", otro.opciones.modelo)
        assertEquals(Eleccion.FaltaModelo("ggml-large-v3-turbo-q8_0"), elegir(ModoUso.SIMPLE, AjustesTranscripcion()))
        // Con los dos turbo, el predeterminado (q8_0: 2,3× más rápido en el móvil que q5_0).
        assertEquals("ggml-large-v3-turbo-q8_0", (elegir(ModoUso.SIMPLE, AjustesTranscripcion(), "ggml-large-v3-turbo-q5_0", "ggml-large-v3-turbo-q8_0") as Eleccion.Local).opciones.modelo)
    }

    @Test fun simpleIgnoraParametrosAvanzados() {
        val a = AjustesTranscripcion(quitarMuletillas = true, numerosEnCifras = false, haz = 8, hilos = 2, motor = MotorElegido.NUBE, vocabulario = "ONU")
        val e = elegir(ModoUso.SIMPLE, a, "ggml-large-v3-turbo-q5_0") as Eleccion.Local
        assertFalse(e.opciones.quitarMuletillas)
        assertTrue(e.opciones.numerosEnCifras)
        assertEquals(3, e.opciones.haz)
        assertEquals("ONU", e.opciones.vocabulario)
    }

    @Test fun medioSigueLaCalidad() {
        val a = AjustesTranscripcion(calidad = CalidadAsr.PRECISO, quitarMuletillas = true)
        assertEquals(Eleccion.FaltaModelo("parakeet-ultra-int8"), elegir(ModoUso.MEDIO, a, "ggml-large-v3-turbo-q5_0"))
        val e = elegir(ModoUso.MEDIO, a, "parakeet-ultra-int8") as Eleccion.Local
        assertEquals(5, e.opciones.haz)
        assertTrue(e.opciones.quitarMuletillas)
        assertEquals(Eleccion.NubeNoDisponible(MotivoSinNube.SIN_CLAVES), elegir(ModoUso.MEDIO, a.copy(motor = MotorElegido.NUBE), "parakeet-ultra-int8"))
    }

    @Test fun avanzadoUsaModeloYParametrosExactos() {
        val a = AjustesTranscripcion(modelo = "ggml-large-v3-turbo-q8_0", haz = 2, hilos = 3, temperatura = 0.4f, maxLongitudSegmento = 80)
        val e = elegir(ModoUso.AVANZADO, a, "ggml-large-v3-turbo-q8_0") as Eleccion.Local
        assertEquals("ggml-large-v3-turbo-q8_0", e.opciones.modelo)
        assertEquals(2, e.opciones.haz)
        assertEquals(3, e.opciones.hilos)
        assertEquals(0.4f, e.opciones.temperatura)
        assertEquals(80, e.opciones.maxLongitudSegmento)
    }

    @Test fun medioRespetaElPredeterminadoDeSuCalidad() {
        // «Base» marcado como predeterminado (calidad Rápido): Medio no debe pedir descargar «Small».
        val a = AjustesTranscripcion(modelo = "ggml-base-q5_1", calidad = CalidadAsr.RAPIDO)
        assertEquals("ggml-base-q5_1", (elegir(ModoUso.MEDIO, a, "ggml-base-q5_1") as Eleccion.Local).opciones.modelo)
        // Con Small también descargado se sigue usando el predeterminado.
        assertEquals("ggml-base-q5_1", (elegir(ModoUso.MEDIO, a, "ggml-base-q5_1", "ggml-small-q5_1") as Eleccion.Local).opciones.modelo)
        // Calidad Equilibrado con el predeterminado en Rápido: el de Equilibrado si está; si no, se pide.
        val b = a.copy(calidad = CalidadAsr.EQUILIBRADO)
        assertEquals("ggml-large-v3-turbo-q8_0", (elegir(ModoUso.MEDIO, b, "ggml-base-q5_1", "ggml-large-v3-turbo-q8_0") as Eleccion.Local).opciones.modelo)
        assertEquals(Eleccion.FaltaModelo("ggml-large-v3-turbo-q8_0"), elegir(ModoUso.MEDIO, b, "ggml-base-q5_1"))
        // Quien ya tenía turbo q5_0 lo sigue usando sin que se le pida descargar q8_0.
        assertEquals("ggml-large-v3-turbo-q5_0", (elegir(ModoUso.MEDIO, b, "ggml-large-v3-turbo-q5_0") as Eleccion.Local).opciones.modelo)
    }
}
