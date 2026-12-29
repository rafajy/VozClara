package com.vozclara.escritorio

import android.content.Context
import com.vozclara.app.motores.nube.AlmacenClaves
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Revisión E3: claves de nube (persistencia, permisos, sin pérdida) y textos con formato como en Android. */
class ClavesYTextosTest {
    @Test fun clavesCifradasPersistenYNoSePierden() {
        val dir = Files.createTempDirectory("vozclara-claves").toFile()
        val ctx = Context(File(dir, "datos"), File(dir, "cache"))
        AlmacenClaves(ctx).guardar("groq", "gsk_prueba_123")
        assertEquals("gsk_prueba_123", AlmacenClaves(ctx).leer("groq"))
        val json = File(ctx.filesDir, "claves_nube.json")
        assertTrue("gsk_prueba_123" !in json.readText(), "la clave no puede estar en claro")
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(json.toPath())))
        val maestra = File(ctx.noBackupFilesDir, ".clave_nube")
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(maestra.toPath())))
        // Clave maestra ilegible: no se sustituye (la guardada sigue ahí para cuando vuelva a leerse).
        val buena = maestra.readText()
        maestra.writeText("dañada")
        val a = AlmacenClaves(ctx)
        assertNull(a.leer("groq"))
        maestra.writeText(buena)
        assertEquals("gsk_prueba_123", AlmacenClaves(ctx).leer("groq"))
        // Sin clave maestra: lo guardado ya no se puede recuperar; se descarta y se puede guardar de nuevo.
        maestra.delete()
        val b = AlmacenClaves(ctx)
        b.guardar("groq", "gsk_nueva")
        assertEquals("gsk_nueva", AlmacenClaves(ctx).leer("groq"))
        dir.deleteRecursively()
    }

    @Test fun textosConFormatoComoAndroid() {
        val f = android.content.res.Resources.Companion::formatoAndroid
        assertEquals("Saturación: 0,3 %", f("Saturación: %1\$.1f %%", arrayOf(0.3)))
        assertEquals("3 audios", f("%d audios", arrayOf(3)))
        assertEquals("1,5 s", f("%1\$.1f s", arrayOf(1.5)))
    }
}
