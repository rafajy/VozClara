package com.vozclara.app

import com.vozclara.app.captura.grabacion.NombresAuto
import com.vozclara.app.comun.Bloqueo
import com.vozclara.app.datos.ajustes.AccionTras
import com.vozclara.app.datos.ajustes.AjustesCopia
import com.vozclara.app.datos.ajustes.AjustesGenerales
import com.vozclara.app.datos.ajustes.AjustesRendimiento
import com.vozclara.app.datos.ajustes.FrecuenciaCopia
import com.vozclara.app.datos.ajustes.MedicionVoz
import com.vozclara.app.datos.ajustes.RepositorioAjustes
import com.vozclara.app.datos.copia.CopiaSeguridad
import com.vozclara.app.motores.asr.PruebaRendimiento
import com.vozclara.app.motores.modelos.CatalogoModelos
import com.vozclara.app.trabajos.Condiciones
import com.vozclara.app.trabajos.FlujoAutomatico
import com.vozclara.app.trabajos.Notificaciones
import com.vozclara.app.trabajos.PasoFlujo
import com.vozclara.app.trabajos.TratamientoWorker
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Calendar

class AjustesFase14Test {
    private fun instante(h: Int, m: Int): Long = Calendar.getInstance().apply {
        set(2026, Calendar.DECEMBER, 16, h, m, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    @Test fun plantillaDeNombres() {
        val t = instante(13, 5)
        assertEquals("Grabación 2026-12-16 13:05", NombresAuto.aplicar("Grabación {fecha} {hora}", t, 1))
        assertEquals("Reunión 3 · 2026-12-16", NombresAuto.aplicar("Reunión {n} · {fecha}", t, 3))
        // Espacios sobrantes fuera; plantilla vacía → fecha y hora.
        assertEquals("Nota 13:05", NombresAuto.aplicar("  Nota   {hora} ", t, 1))
        assertEquals("2026-12-16 13:05", NombresAuto.aplicar("   ", t, 1))
        assertTrue(NombresAuto.aplicar("x".repeat(500), t, 1).length <= NombresAuto.MAX)
    }

    @Test fun pasosDeHacerloTodo() {
        assertEquals(listOf(PasoFlujo.MEJORAR, PasoFlujo.TRANSCRIBIR, PasoFlujo.RESUMIR), FlujoAutomatico.pasosDe(true, true, true))
        assertEquals(listOf(PasoFlujo.TRANSCRIBIR), FlujoAutomatico.pasosDe(false, true, false))
        val resto = listOf(PasoFlujo.TRANSCRIBIR, PasoFlujo.RESUMIR)
        assertEquals(resto, FlujoAutomatico.decodificar(FlujoAutomatico.codificar(resto)))
        // Sin pasos pendientes no se pasa nada al trabajo (la cadena termina).
        assertNull(FlujoAutomatico.codificar(emptyList()))
        assertEquals(emptyList<PasoFlujo>(), FlujoAutomatico.decodificar(null))
        assertEquals(listOf(PasoFlujo.RESUMIR), FlujoAutomatico.decodificar("RARO,RESUMIR"))
    }

    @Test fun bloqueoTrasSalir() {
        assertFalse(Bloqueo.debeBloquear(false, 0, 10 * 60_000))
        // «Enseguida» deja 15 s para elegir un archivo o compartir.
        assertFalse(Bloqueo.debeBloquear(true, 0, 10_000))
        assertTrue(Bloqueo.debeBloquear(true, 0, 16_000))
        assertFalse(Bloqueo.debeBloquear(true, 5, 4 * 60_000))
        assertTrue(Bloqueo.debeBloquear(true, 5, 5 * 60_000))
    }

    @Test fun rutasDeLaCopia() {
        assertEquals("audios/41/original.m4a", CopiaSeguridad.rehacerRuta("audios/7/original.m4a", 7, 41))
        // Un id que solo empieza igual no se toca.
        assertEquals("audios/70/a.wav", CopiaSeguridad.rehacerRuta("audios/70/a.wav", 7, 41))
        assertEquals("", CopiaSeguridad.rehacerRuta("", 7, 41))
        val n = CopiaSeguridad.nombreArchivo(instante(9, 3))
        assertEquals("VozClara_copia_2026-12-16_0903.zip", n)
        // El orden alfabético es el cronológico (para conservar las N últimas).
        assertTrue(CopiaSeguridad.nombreArchivo(instante(9, 3)) < CopiaSeguridad.nombreArchivo(instante(10, 0)))
    }

    @Test fun recomendacionDeRendimiento() {
        val c = CatalogoModelos.desdeTexto(File("src/main/assets/catalogo_modelos.json").readText()).whisper
        val preciso = c.maxBy { it.precision }
        val rapido = c.minBy { it.bytes }
        assertNull(PruebaRendimiento.recomendar(emptyList(), c))
        // El preciso va lento: se recomienda el rápido.
        val lento = listOf(MedicionVoz(preciso.id, 1, 0.8f, 4), MedicionVoz(rapido.id, 1, 6f, 4))
        assertEquals(rapido.id, PruebaRendimiento.recomendar(lento, c)?.id)
        // Si el preciso supera 1,5× (la prueba cuenta la mitad: 4× → 2×), gana él; cuenta la medición más reciente.
        val rapidoAhora = lento + MedicionVoz(preciso.id, 2, 4f, 4)
        assertEquals(preciso.id, PruebaRendimiento.recomendar(rapidoAhora, c)?.id)
        // Ninguno llega: el más rápido.
        assertEquals(rapido.id, PruebaRendimiento.recomendar(listOf(MedicionVoz(preciso.id, 1, 0.5f, 4), MedicionVoz(rapido.id, 1, 1f, 4)), c)?.id)
    }

    @Test fun canalesDeAviso() {
        assertEquals(Notificaciones.CANAL_AVISOS_VIBRAR, Notificaciones.canalAvisos(sonido = true, vibrar = true))
        val canales = setOf(
            Notificaciones.canalAvisos(true, true), Notificaciones.canalAvisos(true, false),
            Notificaciones.canalAvisos(false, true), Notificaciones.canalAvisos(false, false),
        )
        assertEquals(4, canales.size)
    }

    @Test fun condicionesDeLosTrabajos() {
        // Sin condiciones: urgente (expedited) y sin restricciones de batería.
        val normal = Condiciones.preparar(OneTimeWorkRequestBuilder<TratamientoWorker>(), AjustesRendimiento()).build()
        assertTrue(normal.workSpec.expedited)
        assertFalse(normal.workSpec.constraints.requiresCharging())
        // Solo cargando: Android no admite esa condición en trabajos urgentes.
        val cargando = Condiciones.preparar(OneTimeWorkRequestBuilder<TratamientoWorker>(), AjustesRendimiento(soloCargando = true, ahorroBateria = true)).build()
        assertFalse(cargando.workSpec.expedited)
        assertTrue(cargando.workSpec.constraints.requiresCharging())
        assertTrue(cargando.workSpec.constraints.requiresBatteryNotLow())
        assertEquals(NetworkType.UNMETERED, Condiciones.redDescargas(AjustesRendimiento(descargasSoloWifi = true)))
        assertEquals(NetworkType.CONNECTED, Condiciones.redDescargas(AjustesRendimiento()))
    }

    @Test fun ajustesNuevosToleranJsonDanadoYVersionesFuturas() {
        assertEquals(AjustesGenerales(), RepositorioAjustes.leerJson("{roto", AjustesGenerales.serializer(), AjustesGenerales()))
        val conCampoNuevo = """{"accionTras":"TODO","campoDelFuturo":1}"""
        assertEquals(AccionTras.TODO, RepositorioAjustes.leerJson(conCampoNuevo, AjustesGenerales.serializer(), AjustesGenerales()).accionTras)
        val c = AjustesCopia(frecuencia = FrecuenciaCopia.SEMANAL, carpeta = "content://x", conservar = 3)
        val texto = Json.encodeToString(AjustesCopia.serializer(), c)
        assertEquals(c, RepositorioAjustes.leerJson(texto, AjustesCopia.serializer(), AjustesCopia()))
    }
}
