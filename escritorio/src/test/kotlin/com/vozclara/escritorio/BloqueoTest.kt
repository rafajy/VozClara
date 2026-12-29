package com.vozclara.escritorio

import com.vozclara.escritorio.datos.Carpetas
import com.vozclara.escritorio.sistema.BloqueoEscritorio
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Fase E8: PIN de VozClara en el PC (crear, comprobar, fallos y espera, archivo privado sin el PIN en claro). */
class BloqueoTest {
    @Test fun pinDeLaApp() {
        val archivo = File(Carpetas.datos, ".pin_bloqueo"); archivo.delete()
        val resultados = mutableListOf<Boolean>()
        BloqueoEscritorio.pedir("Desbloquear", "", resultados::add)
        assertTrue(BloqueoEscritorio.peticion.value!!.crear, "sin PIN se pide crearlo")
        assertFalse(BloqueoEscritorio.valido("12a4")); assertFalse(BloqueoEscritorio.valido("123"))
        BloqueoEscritorio.crear("482915")
        assertEquals(listOf(true), resultados)
        assertEquals(null, BloqueoEscritorio.peticion.value)
        val guardado = archivo.readText()
        assertFalse("482915" in guardado, "el PIN no se guarda en claro")
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(archivo.toPath())))

        BloqueoEscritorio.pedir("Desbloquear", "", resultados::add)
        assertFalse(BloqueoEscritorio.peticion.value!!.crear)
        assertFalse(BloqueoEscritorio.comprobar("000000"))
        assertTrue(BloqueoEscritorio.comprobar("482915"))
        assertEquals(listOf(true, true), resultados)

        // 5 fallos seguidos: 30 s de espera, y ni el PIN correcto entra mientras tanto.
        BloqueoEscritorio.pedir("Desbloquear", "", resultados::add)
        repeat(5) { assertFalse(BloqueoEscritorio.comprobar("111111")) }
        assertTrue(BloqueoEscritorio.esperaS() in 25..30)
        assertFalse(BloqueoEscritorio.comprobar("482915"))
        BloqueoEscritorio.cancelar()
        assertEquals(listOf(true, true, false), resultados)
        archivo.delete()
    }
}
