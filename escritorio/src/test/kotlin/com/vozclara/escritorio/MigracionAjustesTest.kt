package com.vozclara.escritorio

import androidx.datastore.preferences.almacenPreferencias
import androidx.datastore.preferences.cerrarPreferencias
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.vozclara.app.comun.ModoUso
import com.vozclara.escritorio.datos.Carpetas
import com.vozclara.escritorio.datos.RepositorioAjustesEscritorio
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

/** Los ajustes guardados por E1–E2 (otras claves) pasan al formato de Android sin perder nada. */
class MigracionAjustesTest {
    @Test fun ajustesViejosAlFormatoDeAndroid() = runBlocking {
        cerrarPreferencias()
        java.io.File(Carpetas.ajustes, "ajustes.preferences_pb").delete()
        java.io.File(Carpetas.ajustes, "escritorio.preferences_pb").delete()
        almacenPreferencias("ajustes").edit { p ->
            p[stringPreferencesKey("modo")] = "AVANZADO"
            p[intPreferencesKey("acento")] = 3
            p[floatPreferencesKey("escala_texto")] = 1.2f
            p[booleanPreferencesKey("alto_contraste")] = true
            p[stringPreferencesKey("grabacion")] = """{"calidad":"ALTA","dispositivo":"Micro USB","canales":2}"""
        }
        RepositorioAjustesEscritorio.migrar()
        val contexto = android.content.Context(Carpetas.datos, Carpetas.cache)
        val a = RepositorioAjustesEscritorio(contexto).ajustes.first()
        assertEquals(ModoUso.AVANZADO, a.modo)
        assertEquals(3, a.apariencia.acento)
        assertEquals(1.2f, a.apariencia.escalaTexto)
        assertEquals(true, a.apariencia.altoContraste)
        assertFalse(a.colorDinamico, "con un acento elegido, sin color dinámico")
        assertEquals("Micro USB", a.grabacion.dispositivo)
        assertEquals(2, a.grabacion.canales)
        val p = almacenPreferencias("ajustes").data.first()
        assertNull(p[stringPreferencesKey("modo")])
        assertNull(p[intPreferencesKey("acento")])
        // Una segunda vez no cambia nada.
        RepositorioAjustesEscritorio.migrar()
        assertEquals(ModoUso.AVANZADO, RepositorioAjustesEscritorio(contexto).ajustes.first().modo)
        cerrarPreferencias()
        // No dejar estos ajustes a las demás pruebas (comparten la carpeta de datos de prueba).
        java.io.File(Carpetas.ajustes, "ajustes.preferences_pb").delete()
        java.io.File(Carpetas.ajustes, "escritorio.preferences_pb").delete()
        Unit
    }
}
