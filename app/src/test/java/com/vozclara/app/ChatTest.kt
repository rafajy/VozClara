package com.vozclara.app

import com.vozclara.app.chat.PromptsChat
import com.vozclara.app.chat.TurnoChat
import com.vozclara.app.resumen.LineaTranscripcion
import com.vozclara.app.resumen.Prompts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ChatTest {
    private val textos = PromptsChat.desdeTexto(File("src/main/assets/chat.json").readText())

    /** 60 líneas de relleno (≈2.400 tokens) con un tema concreto en la línea 40. */
    private fun largo(): List<LineaTranscripcion> = (0 until 60).map { i ->
        val ms = i * 30_000L
        val texto = if (i == 40) "Acordamos revisar el presupuesto de marketing antes del viernes."
        else "Seguimos comentando cosas generales de la jornada y otros asuntos sin importancia número $i, " +
            "con bastante texto para ocupar espacio en la transcripción y que no quepa entera."
        LineaTranscripcion(ms, "${Prompts.marca(ms)} $texto")
    }

    @Test fun siCabeSeEnviaEntera() {
        val l = largo().take(5)
        assertEquals(l, PromptsChat.contexto(l, "¿de qué se habla?", 10_000))
    }

    @Test fun eligeElTrozoRelacionadoConLaPregunta() {
        val ctx = PromptsChat.contexto(largo(), "¿Qué pasa con los presupuestos?", 600)
        assertTrue(ctx.any { "presupuesto" in it.texto })
        assertTrue(ctx.sumOf { Prompts.tokens(it.texto) + 1 } <= 620)
    }

    @Test fun alPrincipioIncluyeElPrimerTrozo() {
        val ctx = PromptsChat.contexto(largo(), "¿De qué se habla al principio?", 600)
        assertEquals("[00:00]", ctx.first().texto.take(7))
    }

    @Test fun alFinalIncluyeElUltimoTrozoYMarcaElSalto() {
        val l = largo()
        val ctx = PromptsChat.contexto(l, "¿Cómo termina la reunión? ¿Y el presupuesto?", 1_200)
        assertEquals(l.last(), ctx.last())
        assertTrue(ctx.any { it.texto == PromptsChat.SALTO })
        // En orden de tiempo.
        val tiempos = ctx.filter { it.texto != PromptsChat.SALTO }.map { it.inicioMs }
        assertEquals(tiempos.sorted(), tiempos)
    }

    @Test fun clavesSinPalabrasVacias() {
        assertEquals(listOf("presu", "marke"), PromptsChat.claves("¿Qué se dice del presupuesto de marketing?"))
    }

    @Test fun peticionConMarcasHistorialYPregunta() {
        val l = largo().take(3)
        val p = PromptsChat.peticion(textos, l, completa = true, listOf(TurnoChat(true, "Hola"), TurnoChat(false, "Buenas [00:30]")), "¿Y luego?")
        assertTrue(p.sistema.contains("[mm:ss]"))
        assertTrue(p.usuario.contains("[00:00]") && p.usuario.contains("Usuario: Hola") && p.usuario.contains("Asistente: Buenas"))
        assertTrue(p.usuario.trimEnd().endsWith("¿Y luego?"))
        assertFalse(p.usuario.contains(textos.parcial))
        assertTrue(PromptsChat.peticion(textos, l, completa = false, emptyList(), "x").usuario.startsWith(textos.parcial))
    }

    @Test fun historialLimitado() {
        val muchos = (1..20).map { TurnoChat(it % 2 == 1, "turno$it") }
        val p = PromptsChat.peticion(textos, emptyList(), true, muchos, "?")
        assertFalse(p.usuario.contains("turno14"))
        assertTrue(p.usuario.contains("turno15") && p.usuario.contains("turno20"))
    }
}
