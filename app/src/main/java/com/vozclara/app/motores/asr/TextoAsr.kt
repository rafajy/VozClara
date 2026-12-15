package com.vozclara.app.motores.asr

import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction

/** Utilidades de texto de la transcripción: palabras desde fichas, muletillas y números. Lógica pura (con tests). */
object TextoAsr {

    /** Une las fichas de whisper en palabras: una ficha que empieza por espacio abre palabra; el resto (y la puntuación) se pegan. */
    fun palabras(
        bytes: ByteArray, fines: IntArray, inicios: LongArray, finesMs: LongArray, probs: FloatArray, desplazamientoMs: Long = 0,
    ): List<PalabraAsr> {
        val res = ArrayList<PalabraAsr>()
        var desde = 0
        var inicioPalabra = -1
        var bytesInicio = 0
        var suma = 0f
        var n = 0
        fun cerrar(hasta: Int, fichaFinal: Int) {
            if (inicioPalabra < 0) return
            val texto = utf8(bytes, bytesInicio, hasta)
            if (texto.isNotBlank()) {
                res += PalabraAsr(texto, inicios[inicioPalabra] + desplazamientoMs, finesMs[fichaFinal] + desplazamientoMs, suma / n)
            }
            inicioPalabra = -1; suma = 0f; n = 0
        }
        for (k in fines.indices) {
            val fin = fines[k]
            val empiezaConEspacio = fin > desde && bytes[desde] == ' '.code.toByte()
            if (empiezaConEspacio || inicioPalabra < 0) {
                if (inicioPalabra >= 0) cerrar(desde, k - 1)
                inicioPalabra = k; bytesInicio = desde
            }
            suma += probs[k]; n++
            desde = fin
        }
        if (fines.isNotEmpty()) cerrar(desde, fines.size - 1)
        return res
    }

    /** Decodifica UTF-8 sustituyendo secuencias rotas (una ficha puede partir un carácter). */
    fun utf8(b: ByteArray, desde: Int = 0, hasta: Int = b.size): String =
        Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPLACE).onUnmappableCharacter(CodingErrorAction.REPLACE)
            .decode(ByteBuffer.wrap(b, desde, hasta - desde)).toString()

    /** Texto de un segmento a partir de sus palabras (cada palabra lleva su espacio inicial). */
    fun unir(palabras: List<PalabraAsr>): String = normalizarEspacios(palabras.joinToString("") { it.texto })

    private val MULETILLA = Regex("^(e+h+|e{2,}|e+m+|m{2,}|h+m+|a+h+|u+m+)$", RegexOption.IGNORE_CASE)

    fun esMuletilla(palabra: String): Boolean = MULETILLA.matches(palabra.trim().trim { !it.isLetter() })

    /**
     * Quita muletillas (eh, em, mmm, hmm, ah…) y arregla la puntuación que quede colgando.
     * Si la muletilla llevaba un signo de cierre de frase, este pasa a la palabra anterior.
     */
    fun quitarMuletillas(palabras: List<PalabraAsr>): List<PalabraAsr> {
        val res = ArrayList<PalabraAsr>()
        var mayusculaPendiente = false
        for (p in palabras) {
            if (esMuletilla(p.texto)) {
                val cierre = p.texto.trim().lastOrNull()?.takeIf { it in ".?!" }
                if (cierre != null && res.isNotEmpty() && res.last().texto.trim().lastOrNull()?.isLetterOrDigit() == true) {
                    res[res.size - 1] = res.last().copy(texto = res.last().texto.trimEnd(',') + cierre)
                }
                // Si abría frase, la siguiente palabra hereda la mayúscula.
                val abria = res.isEmpty() || res.last().texto.trim().lastOrNull() in listOf('.', '?', '!')
                if (p.texto.trim().firstOrNull()?.isUpperCase() == true && abria) mayusculaPendiente = true
                continue
            }
            var t = p.texto
            if (mayusculaPendiente) {
                t = t.replaceFirstChar { if (it == ' ') it else it }.let { s ->
                    val i = s.indexOfFirst { it.isLetter() }
                    if (i >= 0) s.substring(0, i) + s[i].uppercaseChar() + s.substring(i + 1) else s
                }
                mayusculaPendiente = false
            }
            // «, eh,» deja una coma doble: «hola, eh, qué tal» → «hola, qué tal».
            if (t.trim().firstOrNull() == ',' && res.isNotEmpty() && res.last().texto.endsWith(",")) t = t.replaceFirst(",", "")
            res += p.copy(texto = t)
        }
        return res
    }

    fun normalizarEspacios(t: String): String = t
        .replace(Regex("\\s+"), " ")
        .replace(Regex(" ([,.;:?!…])"), "$1")
        .replace(Regex(",{2,}"), ",")
        .trim()

    // ── Números en letras ──

    private val UNIDADES = arrayOf(
        "cero", "uno", "dos", "tres", "cuatro", "cinco", "seis", "siete", "ocho", "nueve", "diez", "once", "doce", "trece",
        "catorce", "quince", "dieciséis", "diecisiete", "dieciocho", "diecinueve", "veinte", "veintiuno", "veintidós",
        "veintitrés", "veinticuatro", "veinticinco", "veintiséis", "veintisiete", "veintiocho", "veintinueve",
    )
    private val DECENAS = arrayOf("", "", "", "treinta", "cuarenta", "cincuenta", "sesenta", "setenta", "ochenta", "noventa")
    private val CENTENAS = arrayOf(
        "", "ciento", "doscientos", "trescientos", "cuatrocientos", "quinientos", "seiscientos", "setecientos", "ochocientos", "novecientos",
    )

    /** 0 ≤ n < 1 000 000 000 en letras («ciento veintitrés mil cuatrocientos cincuenta y seis»). */
    fun enLetras(n: Long): String {
        require(n in 0 until 1_000_000_000)
        if (n == 0L) return "cero"
        val millones = n / 1_000_000
        val miles = (n / 1000) % 1000
        val resto = n % 1000
        val partes = ArrayList<String>()
        if (millones > 0) partes += if (millones == 1L) "un millón" else apocopar(menorDeMil(millones.toInt())) + " millones"
        if (miles > 0) partes += if (miles == 1L) "mil" else apocopar(menorDeMil(miles.toInt())) + " mil"
        if (resto > 0) partes += menorDeMil(resto.toInt())
        return partes.joinToString(" ")
    }

    private fun apocopar(s: String): String = when {
        s.endsWith("veintiuno") -> s.removeSuffix("veintiuno") + "veintiún"
        s.endsWith("uno") -> s.removeSuffix("uno") + "un"
        else -> s
    }

    private fun menorDeMil(n: Int): String {
        if (n == 100) return "cien"
        val c = n / 100
        val r = n % 100
        val partes = ArrayList<String>()
        if (c > 0) partes += CENTENAS[c]
        if (r > 0) partes += if (r < 30) UNIDADES[r] else DECENAS[r / 10] + if (r % 10 > 0) " y " + UNIDADES[r % 10] else ""
        return partes.joinToString(" ")
    }

    private val NUMERO_SUELTO = Regex("(?<![\\d.,:/])\\d{1,9}(?![\\d:/]|[.,]\\d)")

    /** Pasa a letras los números enteros sueltos (no horas, decimales, fechas ni cifras con separadores). */
    fun numerosALetras(texto: String): String = NUMERO_SUELTO.replace(texto) { m -> enLetras(m.value.toLong()) }
}
