package com.vozclara.escritorio

import android.content.Context
import com.vozclara.app.datos.bd.Audio
import com.vozclara.app.datos.bd.OperacionTratamiento
import com.vozclara.app.datos.bd.OrigenAudio
import com.vozclara.app.motores.audio.LectorWav
import com.vozclara.app.motores.mejora.MotorMejoraVoz
import com.vozclara.app.motores.modelos.GestorModelos
import com.vozclara.app.reproductor.ControlReproductor
import com.vozclara.app.tratamiento.Herramienta
import com.vozclara.app.tratamiento.MotorTratamiento
import com.vozclara.escritorio.datos.ArchivosEscritorio
import com.vozclara.escritorio.datos.BaseDatosEscritorio
import com.vozclara.escritorio.reproductor.ReproductorEscritorio
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import kotlin.math.log10
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** El motor de tratamiento de Android (compartido) renderiza en el PC: DSP en C++ x86_64 y mejora por IA (GTCRN). */
class TratamientoTest {
    private fun rms(f: File, desde: Long = 0, n: Long = Long.MAX_VALUE): Double {
        var s = 0.0; var k = 0L
        LectorWav.abrir(f)!!.leer(desde) { m, cnt, _, _ -> for (i in 0 until cnt) { s += m[i] * m[i].toDouble(); k++ }; k < n }
        return sqrt(s / k.coerceAtLeast(1))
    }

    @Test fun renderGananciaRuidoEIa() = runBlocking {
        val dir = Files.createTempDirectory("vozclara-tratar").toFile()
        val bd = BaseDatosEscritorio.abrir(File(dir, "v.db"))
        val archivos = ArchivosEscritorio(File(dir, "datos"))
        val contexto = Context(File(dir, "datos"), File(dir, "cache"))
        val modelos = GestorModelos(contexto)
        val motor = MotorTratamiento(contexto, archivos, bd.tratamientoDao(), ControlReproductor(ReproductorEscritorio(), archivos), MotorMejoraVoz(contexto, modelos))
        val origen = File("../pruebas/audios/conversacion_ruido_zumbido.wav")
        val id = bd.audioDao().insertar(Audio(nombre = "ruido", rutaOriginal = "", duracionMs = 0, formato = "WAV", frecuencia = 0, canales = 0,
            tamanoBytes = origen.length(), creadoEn = 0, origen = OrigenAudio.IMPORTADO))
        val destino = File(archivos.carpeta(id).apply { mkdirs() }, "original.wav")
        origen.copyTo(destino)
        bd.audioDao().cambiarRuta(id, archivos.relativa(destino))
        val audio = bd.audioDao().obtener(id)!!

        fun op(h: Herramienta, orden: Int, valores: FloatArray = h.porDefecto) =
            OperacionTratamiento(audioId = id, orden = orden, tipo = h.name, parametrosJson = Herramienta.valoresAJson(valores))
        bd.tratamientoDao().insertar(listOf(op(Herramienta.ZUMBIDO, 0), op(Herramienta.VOZ_IA, 1), op(Herramienta.GANANCIA, 2, floatArrayOf(6f))))

        val v = motor.render(audio, { _, _ -> }, { false })
        assertNotNull(v)
        val tratado = motor.archivoVersion(v)
        assertTrue(tratado.isFile && tratado.length() > 1000)
        assertTrue(kotlin.math.abs(v.duracionMs - (LectorWav.abrir(destino)!!.let { it.tramas * 1000 / it.frecuencia })) < 30, "duración ${v.duracionMs}")
        assertTrue(motor.ondaVersion(id, v.firmaCadena).isFile)
        // El ruido de fondo (la ventana de 0,5 s más silenciosa del original) baja claramente, descontando los +6 dB.
        val fs = LectorWav.abrir(destino)!!.frecuencia.toLong()
        val ventana = fs / 2
        val total = LectorWav.abrir(destino)!!.tramas
        val quieta = (0 until total / ventana).minBy { rms(destino, it * ventana, ventana) } * ventana
        val antes = 20 * log10(rms(destino, quieta, ventana)); val despues = 20 * log10(rms(tratado, quieta, ventana)) - 6
        assertTrue(despues < antes - 6, "ruido: antes $antes dB, después $despues dB")

        // Sin operaciones: se borra la versión tratada.
        bd.tratamientoDao().borrarTodas(id)
        assertNull(motor.render(audio, { _, _ -> }, { false }))
        assertEquals(0, bd.tratamientoDao().versiones(id).size)
        bd.close()
    }
}
