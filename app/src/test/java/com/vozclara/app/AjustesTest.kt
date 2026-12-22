package com.vozclara.app

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import com.vozclara.app.ajustes.SeccionAjustes
import com.vozclara.app.comun.ModoUso
import com.vozclara.app.comun.TemaApp
import com.vozclara.app.comun.alMenos
import com.vozclara.app.datos.ajustes.RepositorioAjustes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AjustesTest {
    @Test
    fun valoresPorDefecto() {
        val a = RepositorioAjustes.leer(emptyPreferences())
        assertEquals(ModoUso.SIMPLE, a.modoUso)
        assertEquals(TemaApp.SISTEMA, a.tema)
        assertTrue(a.colorDinamico)
        assertFalse(a.bienvenidaVista)
    }

    @Test
    fun leeValoresGuardados() {
        val p = preferencesOf(
            stringPreferencesKey("modo_uso") to "AVANZADO",
            stringPreferencesKey("tema") to "OSCURO",
            booleanPreferencesKey("color_dinamico") to false,
            booleanPreferencesKey("bienvenida_vista") to true,
        )
        val a = RepositorioAjustes.leer(p)
        assertEquals(ModoUso.AVANZADO, a.modoUso)
        assertEquals(TemaApp.OSCURO, a.tema)
        assertFalse(a.colorDinamico)
        assertTrue(a.bienvenidaVista)
    }

    @Test
    fun valorDesconocidoVuelveAlDefecto() {
        val a = RepositorioAjustes.leer(preferencesOf(stringPreferencesKey("modo_uso") to "EXPERTO"))
        assertEquals(ModoUso.SIMPLE, a.modoUso)
    }

    @Test
    fun ordenDeModos() {
        assertTrue(ModoUso.AVANZADO.alMenos(ModoUso.MEDIO))
        assertTrue(ModoUso.MEDIO.alMenos(ModoUso.MEDIO))
        assertFalse(ModoUso.SIMPLE.alMenos(ModoUso.MEDIO))
    }

    @Test
    fun hayTreceSeccionesDeAjustes() {
        // Corrección 11: + Laboratorio de modelos.
        assertEquals(13, SeccionAjustes.entries.size)
        assertEquals(SeccionAjustes.APARIENCIA, SeccionAjustes.desde("NO_EXISTE"))
    }

    @Test
    fun hayDestinosParaLasSeisFunciones() {
        assertEquals(6, Destino.entries.size)
    }
}
