package com.vozclara.escritorio

import com.sun.net.httpserver.HttpServer
import com.vozclara.app.motores.llm.ApisLlm
import com.vozclara.app.motores.llm.PeticionLlm
import com.vozclara.app.motores.nube.Credenciales
import com.vozclara.app.motores.nube.ErrorNube
import com.vozclara.app.motores.nube.GestorNube
import com.vozclara.app.motores.nube.TipoErrorNube
import com.vozclara.escritorio.di.Inyector
import com.vozclara.escritorio.ui.EstadoApp
import kotlinx.coroutines.runBlocking
import java.net.InetSocketAddress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * Fase E7: la nube por el cliente HTTP de Android en el PC, contra un servidor local (sin claves reales ni red): la
 * clave va en la cabecera, la respuesta se lee y un 401 se convierte en «clave no válida» sin copiar la clave.
 */
class NubeTest {
    @Test fun resumenCompatibleOpenAi() = runBlocking {
        val app = EstadoApp()
        val servidor = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        var cabecera: String? = null
        var cuerpo = ""
        servidor.createContext("/v1/chat/completions") { ex ->
            cabecera = ex.requestHeaders.getFirst("Authorization")
            cuerpo = ex.requestBody.readBytes().decodeToString()
            val ok = cabecera == "Bearer clave-de-prueba"
            val r = if (ok) """{"choices":[{"message":{"role":"assistant","content":"Resumen: estand de 10.000 €."}}],"usage":{"prompt_tokens":12,"completion_tokens":7}}"""
            else """{"error":{"message":"Invalid API Key"}}"""
            val b = r.toByteArray()
            ex.sendResponseHeaders(if (ok) 200 else 401, b.size.toLong()); ex.responseBody.use { it.write(b) }
        }
        servidor.start()
        try {
            val groq = Inyector.obtener(GestorNube::class.java).catalogo.resumen.first { it.id == "groq" }
                .copy(endpoint = "http://127.0.0.1:${servidor.address.port}/v1/chat/completions")
            val pet = PeticionLlm(sistema = "Resume en español.", usuario = "Reunión: estand de diez mil euros.")
            val r = ApisLlm.generar(groq, Credenciales("clave-de-prueba"), groq.modelos.first(), pet)
            assertEquals("Resumen: estand de 10.000 €.", r.texto)
            assertEquals(19L, r.tokens)
            assertTrue("\"model\":\"${groq.modelos.first()}\"" in cuerpo && "diez mil euros" in cuerpo, cuerpo)
            val e = assertFailsWith<ErrorNube> { ApisLlm.generar(groq, Credenciales("otra-clave-secreta"), groq.modelos.first(), pet) }
            assertEquals(TipoErrorNube.CLAVE, e.tipo)
            assertTrue("otra-clave-secreta" !in e.message.orEmpty(), "la clave no sale en el error")
        } finally { servidor.stop(0); app.cerrar() }
    }
}
