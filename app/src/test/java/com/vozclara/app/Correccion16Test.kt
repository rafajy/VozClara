package com.vozclara.app

import com.vozclara.app.comun.ModoUso
import com.vozclara.app.motores.asr.AjustesTranscripcion
import com.vozclara.app.motores.asr.ContextoNube
import com.vozclara.app.motores.asr.Eleccion
import com.vozclara.app.motores.asr.FusionTranscripciones
import com.vozclara.app.motores.asr.OpcionesAsr
import com.vozclara.app.motores.asr.SegmentoAsr
import com.vozclara.app.motores.asr.SelectorMotores
import com.vozclara.app.motores.laboratorio.MatrizErrores
import com.vozclara.app.motores.modelos.CatalogoModelos
import com.vozclara.app.trabajos.ColaTrabajos
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Corrección 16: transcripción fusionada de varios modelos. */
class Correccion16Test {

    private fun seg(i: Long, f: Long, t: String) = SegmentoAsr(i, f, t, 1f, emptyList())

    @Test fun ganaLaPalabraQueMasSeRepite() {
        // El base se equivoca («pato») y los otros dos coinciden: gana «gato», con la forma escrita del base en el resto.
        val r = FusionTranscripciones.fusionarTextos(
            listOf("El pato come pescado.", "el gato come pescado", "el gato come pescado"), listOf(0.9f, 0.5f, 0.4f))
        assertEquals("El gato come pescado.", r)
    }

    @Test fun conEmpateGanaElDeMasPeso() {
        assertEquals("Vamos a la playa", FusionTranscripciones.fusionarTextos(listOf("vamos a la playa", "vamos a la plaza"), listOf(0.9f, 0.5f)))
        assertEquals("Vamos a la plaza", FusionTranscripciones.fusionarTextos(listOf("vamos a la playa", "vamos a la plaza"), listOf(0.4f, 0.5f)))
    }

    @Test fun palabrasQueFaltanYSobran() {
        // Al base le falta «mucho» (los otros dos lo dicen) y otro añade «eh» (solo él): entra la primera, no la segunda.
        val r = FusionTranscripciones.fusionarTextos(
            listOf("me gusta el cine", "me gusta mucho el cine", "me gusta mucho eh el cine"), listOf(0.9f, 0.5f, 0.4f))
        assertEquals("Me gusta mucho el cine", r)
    }

    @Test fun lasPalabrasEnInglesSeCambianPorLasDeOtroModelo() {
        // Whisper a veces traduce: «thank» se cambia por «gracias» y «you», que el otro no dijo, se quita.
        val r = FusionTranscripciones.fusionarTextos(listOf("Hola, thank you por venir.", "hola, gracias por venir"), listOf(0.9f, 0.5f))
        assertEquals("Hola, gracias por venir.", r)
        // Un préstamo que dicen todos se queda.
        assertEquals("Lo vi en el show", FusionTranscripciones.fusionarTextos(listOf("lo vi en el show", "lo vi en el show"), listOf(0.9f, 0.5f)))
        assertTrue(FusionTranscripciones.esExtranjera("the"))
        assertTrue(FusionTranscripciones.esExtranjera("meeting"))
        for (p in listOf("no", "me", "he", "son", "come", "a", "id", "lee", "cree", "hoy", "muy", "creo", "chico"))
            assertFalse(p, FusionTranscripciones.esExtranjera(p))
    }

    @Test fun conUnSoloModeloExtraDesempataElBase() {
        // Revisión c33: el otro modelo, aunque pese lo mismo o más, no añade palabras sueltas que el base no dijo.
        assertEquals("Vamos a la playa", FusionTranscripciones.fusionarTextos(listOf("vamos a la playa", "vamos vamos a la playa eh"), listOf(0.8f, 0.8f)))
        assertEquals("Vamos a la playa", FusionTranscripciones.fusionarTextos(listOf("vamos a la playa", "vamos a la playa eh"), listOf(0.6f, 0.9f)))
        // Y lo que dijo el base no se pierde porque el otro no lo dijera.
        assertEquals("Vamos ya a la playa", FusionTranscripciones.fusionarTextos(listOf("vamos ya a la playa", "vamos a la playa"), listOf(0.6f, 0.9f)))
    }

    @Test fun losPrestamosQueDiceLaMayoriaSeQuedan() {
        // «WhatsApp» lo dicen 2 de 3: se queda aunque el tercero dijera otra cosa o nada.
        assertEquals("Te escribo por WhatsApp", FusionTranscripciones.fusionarTextos(
            listOf("te escribo por WhatsApp", "te escribo por WhatsApp", "te escribo por guasa"), listOf(0.8f, 0.8f, 0.9f)))
        assertEquals("Mira la web", FusionTranscripciones.fusionarTextos(
            listOf("mira la web", "mira la web", "mira la"), listOf(0.8f, 0.8f, 0.9f)))
    }

    @Test fun losSegmentosConservanSusTiempos() {
        val base = listOf(seg(0, 2_000, "Hola a todos."), seg(2_000, 5_000, "Empezamos la reunion de hoy."))
        val b = listOf(seg(0, 5_000, "Hola a todos. Empezamos la reunión de hoy."))
        val c = listOf(seg(100, 1_900, "hola a todos"), seg(2_100, 4_900, "empezamos la reunión de hoy"))
        val r = FusionTranscripciones.fusionarSegmentos(base, 0.9f, listOf(b to 0.5f, c to 0.4f))
        assertEquals(2, r.size)
        assertEquals(0L to 2_000L, r[0].inicioMs to r[0].finMs)
        assertEquals("Hola a todos.", r[0].texto)
        // «reunion» (sin tilde) del base pierde frente a «reunión» de los otros dos.
        assertEquals("Empezamos la reunión de hoy.", r[1].texto)
        assertEquals(2_000L to 5_000L, r[1].inicioMs to r[1].finMs)
    }

    @Test fun sinOtrosModelosQuedaIgual() {
        val base = listOf(seg(0, 1_000, "Prueba."))
        assertEquals(base, FusionTranscripciones.fusionarSegmentos(base, 1f, emptyList()))
    }

    @Test fun matrizDeErrores() {
        val m = MatrizErrores.de(listOf("A", "B", "C"), listOf("uno dos tres cuatro", "uno dos tres cuatro", "uno dos seis cuatro"))
        assertEquals(null, m.errores[0][0])
        assertEquals(0f, m.errores[0][1]!!, 1e-6f)
        assertEquals(0.25f, m.errores[0][2]!!, 1e-6f)
        assertEquals(0.25f, m.errores[2][0]!!, 1e-6f)
        // Media de cada columna frente a los demás: A y B coinciden más con el resto que C.
        val medias = m.medias()
        assertEquals(0.125f, medias[0]!!, 1e-6f)
        assertEquals(0.25f, medias[2]!!, 1e-6f)
    }

    private val c = CatalogoModelos.desdeTexto(File("src/main/assets/catalogo_modelos.json").readText())

    @Test fun laFusionSoloEnAvanzadoYConModelosDescargados() {
        val ids = c.whisper.map { it.id }
        val base = ids[0]
        val a = AjustesTranscripcion(modelo = base, fusion = listOf(base, ids[1], "no-existe", ids[2], ids[3], ids[4]))
        fun opciones(modo: ModoUso, instalados: Set<String>) =
            (SelectorMotores.elegir(modo, a, c, { it in instalados }, 4, ContextoNube()) as Eleccion.Local).opciones
        val todos = ids.toSet()
        // Avanzado: sin el base ni los que no existen, como mucho 3.
        assertEquals(listOf(ids[1], ids[2], ids[3]), opciones(ModoUso.AVANZADO, todos).fusion)
        // Sin descargar no entra.
        assertEquals(listOf(ids[2], ids[3], ids[4]), opciones(ModoUso.AVANZADO, todos - ids[1]).fusion)
        // En Medio no hay fusión.
        assertTrue(opciones(ModoUso.MEDIO, todos).fusion.isEmpty())
        // Las opciones guardadas la conservan (la reanudación y el nombre de la transcripción la leen de ahí).
        val o = OpcionesAsr(modelo = base, fusion = listOf(ids[1]))
        assertEquals(o.fusion, ColaTrabajos.leerOpciones(ColaTrabajos.escribirOpciones(o)).fusion)
    }
}
