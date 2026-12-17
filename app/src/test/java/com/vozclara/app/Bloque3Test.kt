package com.vozclara.app

import com.vozclara.app.motores.llm.PeticionLlm
import com.vozclara.app.resumen.Capitulo
import com.vozclara.app.resumen.Capitulos
import com.vozclara.app.resumen.ElementoResumen
import com.vozclara.app.resumen.ExtensionResumen
import com.vozclara.app.resumen.LineaTranscripcion
import com.vozclara.app.resumen.ParcialesGuardados
import com.vozclara.app.resumen.PeticionResumen
import com.vozclara.app.resumen.Prompts
import com.vozclara.app.resumen.Resumidor
import com.vozclara.app.resumen.TipoResumen
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Bloque 3 de rendimiento: notas parciales comunes (R1) y capítulos automáticos. */
class Bloque3Test {
    @get:Rule val tmp = TemporaryFolder()
    private val textos = Prompts.desdeTexto(File("src/main/assets/plantillas_resumen.json").readText())
    private val trozo = listOf(LineaTranscripcion(0, "[00:00] Ana: Hola"), LineaTranscripcion(5000, "[00:05] Luis: Adiós"))

    @Test fun lasNotasParcialesNoDependenDelTipoNiDeLosElementos() {
        val acta = PeticionResumen(tipo = TipoResumen.ACTA.name, plantilla = "reunion", elementos = listOf(ElementoResumen.TAREAS.name))
        val ideas = PeticionResumen(tipo = TipoResumen.IDEAS.name, extension = ExtensionResumen.BREVE.name)
        val capitulos = PeticionResumen(tipo = TipoResumen.CAPITULOS.name)
        val a = Prompts.parcial(textos, acta, trozo, 1, 3, 1150)
        assertEquals(a, Prompts.parcial(textos, ideas, trozo, 1, 3, 1150))
        assertEquals(a, Prompts.parcial(textos, capitulos, trozo, 1, 3, 1150))
        // «Detallado» pide notas más largas: no se comparten con los demás.
        assertNotEquals(a, Prompts.parcial(textos, acta.copy(extension = ExtensionResumen.DETALLADO.name), trozo, 1, 3, 1150))
        assertTrue(a.usuario.contains("Tema [mm:ss]"))
    }

    @Test fun variosTiposSoloGeneranLasPartesUnaVez() = runBlocking {
        val guardados = ParcialesGuardados.deTranscripcion(tmp.root, 4)
        val lineas = (0 until 60).map { LineaTranscripcion(it * 10_000L, "[${it}] " + "palabra ".repeat(40)) }
        var parciales = 0; var finales = 0
        val gen: suspend (PeticionLlm, (String) -> Unit) -> String = { pet, _ ->
            if (pet.usuario.startsWith(textos.final)) { finales++; "final" } else { parciales++; "notas $parciales" }
        }
        for (tipo in listOf(TipoResumen.ACTA, TipoResumen.ESQUEMA, TipoResumen.CAPITULOS)) {
            Resumidor(textos, 2000, guardados, "gemma", gen).resumir(PeticionResumen(tipo = tipo.name), lineas)
        }
        assertTrue(parciales > 1)
        val porTipo = parciales
        // Regenerar (o un cuarto tipo) no repite ninguna parte.
        Resumidor(textos, 2000, guardados, "gemma", gen).resumir(PeticionResumen(tipo = TipoResumen.IDEAS.name), lineas)
        assertEquals(porTipo, parciales)
        assertEquals(4, finales)
        assertTrue(File(tmp.root, ParcialesGuardados.CARPETA + "/t4").isDirectory)
    }

    @Test fun capitulosSinExtensionNiElementos() {
        val p = PeticionResumen(tipo = TipoResumen.CAPITULOS.name, elementos = listOf(ElementoResumen.PUNTOS_CLAVE.name))
        val i = Prompts.instrucciones(textos, p)
        assertTrue(i.contains(textos.tipos.getValue(TipoResumen.CAPITULOS.name)))
        assertFalse(i.contains("Extensión:"))
        assertFalse(i.contains(textos.elementos.getValue(ElementoResumen.PUNTOS_CLAVE.name)))
        assertEquals(900, Prompts.maxSalida(p))
    }

    @Test fun leerCapitulos() {
        val md = """
            Aquí tienes los capítulos:
            - [00:00] Presentaciones
            - [01:30] Presupuesto del proyecto
            2. 03:05 — Calendario
            * **[1:02:10]** Cierre
            - [99:99] Marca imposible
            - [01:30] Repetido
            Texto sin marca
        """.trimIndent()
        assertEquals(
            listOf(Capitulo(0, "Presentaciones"), Capitulo(90_000, "Presupuesto del proyecto"), Capitulo(185_000, "Calendario"),
                Capitulo(3_730_000, "Cierre")),
            Capitulos.leer(md),
        )
        // Los que pasan del final del audio se descartan.
        assertEquals(3, Capitulos.leer(md, duracionMs = 200_000).size)
        val c = Capitulos.leer(md)
        assertEquals(-1, Capitulos.actual(listOf(Capitulo(5_000, "a")), 0))
        assertEquals(1, Capitulos.actual(c, 100_000))
        assertEquals(3, Capitulos.actual(c, 4_000_000))
    }

    @Test fun variosTiposALaVezNoRepitenPartes() = runBlocking {
        // Acta + Esquema + Capítulos pedidos a la vez (en paralelo): el cerrojo por transcripción hace que solo el
        // primero genere cada parte y los demás la lean.
        val guardados = ParcialesGuardados.deTranscripcion(tmp.root, 5)
        val lineas = (0 until 60).map { LineaTranscripcion(it * 10_000L, "[${it}] " + "palabra ".repeat(40)) }
        val parciales = java.util.concurrent.atomic.AtomicInteger()
        val gen: suspend (PeticionLlm, (String) -> Unit) -> String = { pet, _ ->
            kotlinx.coroutines.delay(5)
            if (pet.usuario.startsWith(textos.final)) "final" else "notas ${parciales.incrementAndGet()}"
        }
        val uno = kotlinx.coroutines.coroutineScope {
            listOf(TipoResumen.ACTA, TipoResumen.ESQUEMA, TipoResumen.CAPITULOS).map { tipo ->
                async(kotlinx.coroutines.Dispatchers.Default) {
                    Resumidor(textos, 2000, guardados, "gemma", gen).resumir(PeticionResumen(tipo = tipo.name), lineas)
                }
            }.forEach { it.await() }
            parciales.get()
        }
        // Lo mismo que genera un solo tipo.
        val solo = ParcialesGuardados.deTranscripcion(tmp.root, 6)
        var unTipo = 0
        Resumidor(textos, 2000, solo, "gemma") { pet, _ -> if (pet.usuario.startsWith(textos.final)) "final" else "n${++unTipo}" }
            .resumir(PeticionResumen(tipo = TipoResumen.ACTA.name), lineas)
        assertEquals(unTipo, uno)
    }

    @Test fun capitulosConLaMarcaAlFinalOConMinutosLargos() {
        val md = """
            - Presentaciones [00:00]
            - **Presupuesto** (01:30)
            - [125:10] Tercera hora
        """.trimIndent()
        assertEquals(
            listOf(Capitulo(0, "Presentaciones"), Capitulo(90_000, "Presupuesto"), Capitulo(7_510_000, "Tercera hora")),
            Capitulos.leer(md),
        )
    }
}
