package com.vozclara.escritorio

import com.vozclara.app.datos.bd.Audio
import com.vozclara.escritorio.datos.BaseDatosEscritorio
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals

/** La base de datos compartida con Android funciona en el PC (SQLite incluido), con la búsqueda FTS sin acentos. */
class BaseDatosTest {
    @Test fun guardaYBuscaSinAcentos() = runBlocking {
        val dir = Files.createTempDirectory("vozclara-bd").toFile()
        try {
            val bd = BaseDatosEscritorio.abrir(dir.resolve("prueba.db"))
            val id = bd.audioDao().insertar(Audio(nombre = "Canción de prueba", rutaOriginal = "/tmp/x.wav", notas = "reunión"))
            assertEquals(listOf(id), bd.busquedaDao().audios("cancion*").map { it.id })
            assertEquals(listOf(id), bd.busquedaDao().audios("reunion*").map { it.id })
            bd.close()
        } finally { dir.deleteRecursively() }
    }
}
