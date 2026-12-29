package com.vozclara.escritorio

import com.vozclara.app.datos.bd.Audio
import com.vozclara.escritorio.datos.BaseDatosEscritorio
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** La base de datos del PC sigue el esquema de la app Android; y una de otra versión no cierra la app. */
class EsquemaTest {
    private fun esquema(dir: String): Pair<Int, String> {
        val ultimo = File(dir).walkTopDown().filter { it.extension == "json" }.maxBy { it.nameWithoutExtension.toInt() }
        val bd = Json.parseToJsonElement(ultimo.readText()).jsonObject["database"]!!.jsonObject
        return bd["version"]!!.jsonPrimitive.int to bd["identityHash"]!!.jsonPrimitive.content
    }

    @Test fun mismoEsquemaQueAndroid() {
        val android = esquema("../app/schemas")
        val pc = esquema("schemas")
        assertEquals(android.first, BaseDatosEscritorio.VERSION, "Android subió la versión de la base de datos: súbela aquí con su migración")
        assertEquals(android, pc, "El esquema del PC no coincide con el de Android")
    }

    @Test fun unaBaseDeOtraVersionSeAparta() {
        val dir = Files.createTempDirectory("vozclara-esquema").toFile()
        try {
            val archivo = dir.resolve("vozclara.db")
            // Una base de datos «del futuro»: SQLite con user_version 99.
            val bd0 = androidx.sqlite.driver.bundled.BundledSQLiteDriver().open(archivo.path)
            bd0.prepare("PRAGMA user_version = 99").use { it.step() }
            bd0.close()
            val bd = BaseDatosEscritorio.abrir(archivo)
            assertNotNull(BaseDatosEscritorio.apartada)
            assertTrue(BaseDatosEscritorio.apartada!!.exists())
            runBlocking { bd.audioDao().insertar(Audio(nombre = "x", rutaOriginal = "/tmp/x.wav")) }
            bd.close()
        } finally { dir.deleteRecursively() }
    }
}
