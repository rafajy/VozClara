package com.vozclara.escritorio

import com.vozclara.app.datos.bd.OperacionTratamiento
import com.vozclara.app.datos.bd.OrigenAudio
import com.vozclara.app.datos.bd.TratamientoDao
import com.vozclara.app.datos.bd.Trabajo
import com.vozclara.app.tratamiento.Herramienta
import com.vozclara.app.trabajos.ColaTrabajos
import com.vozclara.escritorio.di.Inyector
import com.vozclara.escritorio.ui.EstadoApp
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Fase E3, de punta a punta como en el móvil: la cola de trabajos compartida (ColaTrabajos) encola un tratamiento, el
 * gestor de trabajos del PC ejecuta el TratamientoWorker de Android (creado por el Inyector) y queda la versión tratada.
 */
class ColaTratamientoTest {
    @Test fun tratamientoPorLaCola() = runBlocking {
        val app = EstadoApp()
        try {
            val id = app.importador.importarUno(File("../pruebas/audios/conversacion_ruido_zumbido.wav"), null, OrigenAudio.IMPORTADO)
            val dao = Inyector.obtener(TratamientoDao::class.java)
            dao.insertar(listOf(
                OperacionTratamiento(audioId = id, orden = 0, tipo = Herramienta.ZUMBIDO.name, parametrosJson = Herramienta.valoresAJson(Herramienta.ZUMBIDO.porDefecto)),
                OperacionTratamiento(audioId = id, orden = 1, tipo = Herramienta.GANANCIA.name, parametrosJson = Herramienta.valoresAJson(floatArrayOf(3f))),
            ))
            val cola = Inyector.obtener(ColaTrabajos::class.java)
            cola.encolarTratamiento(id)
            val fin = withTimeout(120_000) { cola.ultimo(id, Trabajo.TIPO_TRATAR).first { it != null && it.estado in setOf(Trabajo.HECHO, Trabajo.ERROR, Trabajo.CANCELADO) } }
            assertEquals(Trabajo.HECHO, fin!!.estado, "trabajo: ${fin.estado} ${fin.error}")
            val v = assertNotNull(dao.version(id))
            assertTrue(v.duracionMs in 40_000..46_000, "duración ${v.duracionMs}")
        } finally {
            app.cerrar()
        }
    }
}
