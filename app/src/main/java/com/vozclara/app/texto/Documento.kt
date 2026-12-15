package com.vozclara.app.texto

import com.vozclara.app.datos.bd.Hablante
import com.vozclara.app.datos.bd.Segmento
import com.vozclara.app.motores.asr.PalabraAsr
import com.vozclara.app.motores.hablantes.ColoresHablantes
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * Contenido editable de una transcripción: sus segmentos y hablantes. Todas las operaciones de la pantalla Texto
 * (editar, reemplazar, renombrar, unir, reasignar, dividir) son funciones puras Documento → Documento, así
 * deshacer/rehacer es guardar la instantánea anterior. Un hablante nuevo lleva un id ≤ 0 hasta que se guarda.
 */
data class Documento(val segmentos: List<Segmento>, val hablantes: List<Hablante>) {
    fun hablante(id: Long?): Hablante? = id?.let { i -> hablantes.firstOrNull { it.id == i } }
    val conHablantes: Boolean get() = hablantes.isNotEmpty() && segmentos.any { it.hablanteId != null }
}

/** Una coincidencia de la búsqueda: caracteres [inicio, fin) del texto del segmento [segmentoId]. */
data class Coincidencia(val segmentoId: Long, val inicio: Int, val fin: Int)

/** Turno de un hablante (o párrafo, sin hablantes): segmentos seguidos. */
data class Bloque(val hablante: Hablante?, val segmentos: List<Segmento>) {
    val inicioMs: Long get() = segmentos.firstOrNull()?.inicioMs ?: 0
    val finMs: Long get() = segmentos.lastOrNull()?.finMs ?: 0
    val texto: String get() = segmentos.joinToString(" ") { it.texto.trim() }.trim()
}

object Parrafos {
    /** Turnos: segmentos seguidos del mismo hablante (un turno muy largo se parte en una pausa ≥ 1,5 s). */
    fun turnos(segmentos: List<Segmento>, hablantes: List<Hablante>): List<Bloque> {
        val porId = hablantes.associateBy { it.id }
        val res = ArrayList<Bloque>()
        var actual = ArrayList<Segmento>()
        var hablanteActual: Hablante? = null
        var largo = 0
        var finAnterior = -1L
        for (s in segmentos) {
            val h = s.hablanteId?.let { porId[it] }
            val partir = largo > 900 && finAnterior >= 0 && s.inicioMs - finAnterior >= 1500
            if (actual.isNotEmpty() && (h?.id != hablanteActual?.id || partir)) {
                res += Bloque(hablanteActual, actual); actual = ArrayList(); largo = 0
            }
            if (actual.isEmpty()) hablanteActual = h
            actual += s; largo += s.texto.length + 1
            finAnterior = s.finMs
        }
        if (actual.isNotEmpty()) res += Bloque(hablanteActual, actual)
        return res
    }

    /** Párrafos: nuevo tras una pausa ≥ 1,5 s o cuando pasa de ~600 caracteres y acaba en punto. */
    fun agrupar(segmentos: List<Segmento>): List<Bloque> {
        val res = ArrayList<Bloque>()
        var actual = ArrayList<Segmento>()
        var largo = 0
        var finAnterior = -1L
        for (s in segmentos) {
            if (s.texto.isBlank()) continue
            val pausa = finAnterior >= 0 && s.inicioMs - finAnterior >= 1500
            val ultimo = actual.lastOrNull()?.texto?.trimEnd()?.lastOrNull()
            val largoYPunto = largo > 600 && ultimo in listOf('.', '?', '!')
            if (actual.isNotEmpty() && (pausa || largoYPunto)) { res += Bloque(null, actual); actual = ArrayList(); largo = 0 }
            actual += s; largo += s.texto.length + 1
            finAnterior = s.finMs
        }
        if (actual.isNotEmpty()) res += Bloque(null, actual)
        return res
    }
}

object Edicion {
    private val json = Json { ignoreUnknownKeys = true }
    private val serializador = ListSerializer(PalabraAsr.serializer())

    fun palabras(s: Segmento): List<PalabraAsr> =
        runCatching { json.decodeFromString(serializador, s.palabrasJson) }.getOrDefault(emptyList())

    private fun codificar(p: List<PalabraAsr>): String = json.encodeToString(serializador, p)

    /**
     * Cambia el texto de un segmento conservando sus tiempos. Si el número de palabras no cambia, cada palabra
     * conserva su tiempo (y su probabilidad si no se tocó); si cambia, se reparten por longitud dentro del segmento.
     */
    fun editar(d: Documento, segmentoId: Long, nuevo: String): Documento {
        val limpio = nuevo.replace(Regex("\\s+"), " ").trim()
        return d.copy(segmentos = d.segmentos.map { s -> if (s.id == segmentoId && s.texto.trim() != limpio) conTexto(s, limpio) else s })
    }

    private fun conTexto(s: Segmento, texto: String): Segmento {
        val viejas = palabras(s)
        val nuevas = texto.split(' ').filter { it.isNotEmpty() }
        val palabras = when {
            viejas.isEmpty() -> emptyList()
            viejas.size == nuevas.size -> viejas.zip(nuevas).mapIndexed { i, (v, n) ->
                val t = if (i == 0) n else " $n"
                if (v.texto.trim() == n) v.copy(texto = t) else v.copy(texto = t, prob = 1f)
            }
            else -> repartir(nuevas, s.inicioMs, s.finMs)
        }
        return s.copy(texto = texto, palabrasJson = codificar(palabras), confianza = if (palabras.isEmpty()) 1f else s.confianza)
    }

    private fun repartir(palabras: List<String>, ini: Long, fin: Long): List<PalabraAsr> {
        val total = palabras.sumOf { it.length }.coerceAtLeast(1)
        var t = ini
        val dur = (fin - ini).coerceAtLeast(0)
        return palabras.mapIndexed { i, p ->
            val f = if (i == palabras.lastIndex) fin else t + dur * p.length / total
            PalabraAsr(if (i == 0) p else " $p", t, f, 1f).also { t = f }
        }
    }

    /** Coincidencias de [consulta] (sin distinguir mayúsculas si [mayusculas] es false) en el orden del texto. */
    fun buscar(d: Documento, consulta: String, mayusculas: Boolean = false): List<Coincidencia> {
        if (consulta.isEmpty()) return emptyList()
        val res = ArrayList<Coincidencia>()
        for (s in d.segmentos) {
            var desde = 0
            while (true) {
                val i = s.texto.indexOf(consulta, desde, ignoreCase = !mayusculas)
                if (i < 0) break
                res += Coincidencia(s.id, i, i + consulta.length)
                desde = i + consulta.length
            }
        }
        return res
    }

    /** Reemplaza todas las coincidencias (o solo [solo]). Devuelve el documento y cuántas se cambiaron. */
    fun reemplazar(d: Documento, consulta: String, por: String, mayusculas: Boolean = false, solo: Coincidencia? = null): Pair<Documento, Int> {
        if (consulta.isEmpty()) return d to 0
        var n = 0
        val segs = d.segmentos.map { s ->
            if (solo != null && s.id != solo.segmentoId) return@map s
            val texto = if (solo != null) {
                if (s.texto.regionMatches(solo.inicio, consulta, 0, consulta.length, ignoreCase = !mayusculas)) {
                    n++; s.texto.substring(0, solo.inicio) + por + s.texto.substring(solo.fin)
                } else s.texto
            } else {
                val veces = Regex(Regex.escape(consulta), if (mayusculas) emptySet() else setOf(RegexOption.IGNORE_CASE)).findAll(s.texto).count()
                n += veces
                if (veces > 0) s.texto.replace(consulta, por, ignoreCase = !mayusculas) else s.texto
            }
            if (texto != s.texto) conTexto(s, texto.replace(Regex("\\s+"), " ").trim()) else s
        }
        return d.copy(segmentos = segs) to n
    }

    fun renombrar(d: Documento, hablanteId: Long, nombre: String): Documento {
        val limpio = nombre.trim().take(60)
        if (limpio.isEmpty()) return d
        return d.copy(hablantes = d.hablantes.map { if (it.id == hablanteId) it.copy(nombre = limpio) else it })
    }

    fun cambiarColor(d: Documento, hablanteId: Long, argb: Int): Documento =
        d.copy(hablantes = d.hablantes.map { if (it.id == hablanteId) it.copy(colorArgb = argb) else it })

    /** Une [origen] en [destino]: sus segmentos pasan a [destino] y [origen] desaparece. */
    fun unir(d: Documento, origen: Long, destino: Long): Documento {
        if (origen == destino || d.hablante(destino) == null) return d
        return d.copy(
            segmentos = d.segmentos.map { if (it.hablanteId == origen) it.copy(hablanteId = destino) else it },
            hablantes = d.hablantes.filter { it.id != origen },
        )
    }

    /** Asigna un segmento a otro hablante (null = [nuevo hablante][hablanteNuevo]). */
    fun reasignar(d: Documento, segmentoId: Long, hablanteId: Long?, transcripcionId: Long, nombrar: (Int) -> String = { "H$it" }): Documento {
        val (doc, id) = destino(d, hablanteId, transcripcionId, nombrar)
        return quitarSinUso(doc.copy(segmentos = doc.segmentos.map { if (it.id == segmentoId) it.copy(hablanteId = id) else it }))
    }

    /**
     * Divide el turno que contiene [segmentoId]: desde ese segmento hasta el final del turno pasan a [hablanteId]
     * (null = un hablante nuevo).
     */
    fun dividirTurno(d: Documento, segmentoId: Long, hablanteId: Long?, transcripcionId: Long, nombrar: (Int) -> String = { "H$it" }): Documento {
        val i = d.segmentos.indexOfFirst { it.id == segmentoId }
        if (i < 0) return d
        val original = d.segmentos[i].hablanteId
        var fin = i
        while (fin + 1 < d.segmentos.size && d.segmentos[fin + 1].hablanteId == original) fin++
        val (doc, id) = destino(d, hablanteId, transcripcionId, nombrar)
        return quitarSinUso(doc.copy(segmentos = doc.segmentos.mapIndexed { j, s -> if (j in i..fin) s.copy(hablanteId = id) else s }))
    }

    private fun destino(d: Documento, hablanteId: Long?, transcripcionId: Long, nombrar: (Int) -> String): Pair<Documento, Long> {
        if (hablanteId != null) return d to hablanteId
        val nuevo = hablanteNuevo(d, transcripcionId, nombrar)
        return d.copy(hablantes = d.hablantes + nuevo) to nuevo.id
    }

    /** «Hablante N» con el siguiente número libre, el siguiente color y un id provisional ≤ 0. */
    fun hablanteNuevo(d: Documento, transcripcionId: Long, nombrar: (Int) -> String): Hablante {
        val usados = d.hablantes.mapNotNull { Regex("^H(\\d+)$").find(it.etiqueta)?.groupValues?.get(1)?.toIntOrNull() }
        val n = maxOf(usados.maxOrNull() ?: 0, d.hablantes.count { !it.varios }) + 1
        val id = minOf(0L, d.hablantes.minOfOrNull { it.id } ?: 0L) - 1
        return Hablante(
            id = id, transcripcionId = transcripcionId, etiqueta = "H$n", nombre = nombrar(n),
            colorArgb = ColoresHablantes.color(n - 1), orden = (d.hablantes.maxOfOrNull { it.orden } ?: -1) + 1,
        )
    }

    /** Quita los hablantes nuevos (sin guardar) que se han quedado sin segmentos. */
    private fun quitarSinUso(d: Documento): Documento {
        val usados = d.segmentos.mapNotNull { it.hablanteId }.toSet()
        return d.copy(hablantes = d.hablantes.filter { it.id > 0 || it.id in usados })
    }

    /** Rangos de caracteres de palabras con probabilidad < [umbral] (todo el segmento si no hay palabras y su confianza es baja). */
    fun bajaConfianza(s: Segmento, umbral: Float = UMBRAL_CONFIANZA): List<IntRange> {
        val ps = palabras(s)
        if (ps.isEmpty()) return if (s.confianza < umbral && s.texto.isNotEmpty()) listOf(s.texto.indices) else emptyList()
        val res = ArrayList<IntRange>()
        var cursor = 0
        for (p in ps) {
            val t = p.texto.trim()
            if (t.isEmpty()) continue
            val i = s.texto.indexOf(t, cursor)
            if (i < 0) continue
            if (p.prob < umbral) res += i until i + t.length
            cursor = i + t.length
        }
        return res
    }

    const val UMBRAL_CONFIANZA = 0.5f
}

/** Pila de deshacer/rehacer de instantáneas (máximo [maximo]; las listas sin cambios se comparten entre instantáneas). */
class Historial<T>(private val maximo: Int = 20) {
    private val atras = ArrayDeque<T>()
    private val adelante = ArrayDeque<T>()
    val puedeDeshacer: Boolean get() = atras.isNotEmpty()
    val puedeRehacer: Boolean get() = adelante.isNotEmpty()

    /** Apunta el estado [anterior] a un cambio (borra lo que se podía rehacer). */
    fun apuntar(anterior: T) {
        atras.addLast(anterior)
        if (atras.size > maximo) atras.removeFirst()
        adelante.clear()
    }

    fun deshacer(actual: T): T? = atras.removeLastOrNull()?.also { adelante.addLast(actual) }
    fun rehacer(actual: T): T? = adelante.removeLastOrNull()?.also { atras.addLast(actual) }
    fun vaciar() { atras.clear(); adelante.clear() }
}

/** Estadísticas del texto: palabras, duración, palabras por minuto y reparto del tiempo de habla por hablante. */
data class Estadisticas(
    val palabras: Int,
    val duracionMs: Long,
    val habladoMs: Long,
    val palabrasMinuto: Int,
    /** Hablante → fracción (0–1) del tiempo de habla, de mayor a menor. */
    val reparto: List<Pair<Hablante, Float>>,
) {
    companion object {
        fun de(d: Documento, duracionAudioMs: Long): Estadisticas {
            val palabras = d.segmentos.sumOf { s -> s.texto.split(' ').count { it.any(Char::isLetterOrDigit) } }
            val duracion = duracionAudioMs.takeIf { it > 0 } ?: d.segmentos.maxOfOrNull { it.finMs } ?: 0
            val hablado = d.segmentos.sumOf { (it.finMs - it.inicioMs).coerceAtLeast(0) }
            val base = if (hablado > 0) hablado else duracion
            val ppm = if (base > 0) (palabras * 60_000L / base).toInt() else 0
            val porHablante = d.segmentos.filter { it.hablanteId != null }.groupBy { it.hablanteId }
                .mapNotNull { (id, segs) -> d.hablante(id)?.let { h -> h to segs.sumOf { (it.finMs - it.inicioMs).coerceAtLeast(0) } } }
            val total = porHablante.sumOf { it.second }.coerceAtLeast(1)
            val reparto = porHablante.map { (h, ms) -> h to ms.toFloat() / total }.sortedByDescending { it.second }
            return Estadisticas(palabras, duracion, hablado, ppm, reparto)
        }
    }
}

/** Trozo de una comparación entre dos versiones: igual, solo en la primera (quitado) o solo en la segunda (añadido). */
data class TrozoDiferencia(val tipo: Tipo, val texto: String) {
    enum class Tipo { IGUAL, QUITADO, AÑADIDO }
}

object Diferencias {
    /** Diferencias palabra a palabra entre [a] y [b] (algoritmo de Myers, O((N+M)·D)); palabras iguales sin mirar mayúsculas ni puntuación. */
    fun palabras(a: String, b: String, maxD: Int = 1000): List<TrozoDiferencia> {
        val x = a.split(Regex("\\s+")).filter { it.isNotEmpty() }
        val y = b.split(Regex("\\s+")).filter { it.isNotEmpty() }
        fun clave(p: String) = p.lowercase().filter { it.isLetterOrDigit() }
        val kx = x.map(::clave); val ky = y.map(::clave)
        val n = x.size; val m = y.size
        val max = minOf(n + m, maxD)
        val off = max + 1
        val v = IntArray(2 * max + 3)
        val trazas = ArrayList<IntArray>()
        var fin = -1
        loop@ for (d in 0..max) {
            trazas += v.copyOf()
            var k = -d
            while (k <= d) {
                var i = if (k == -d || (k != d && v[off + k - 1] < v[off + k + 1])) v[off + k + 1] else v[off + k - 1] + 1
                var j = i - k
                while (i < n && j < m && kx[i] == ky[j]) { i++; j++ }
                v[off + k] = i
                if (i >= n && j >= m) { fin = d; break@loop }
                k += 2
            }
        }
        if (fin < 0) return listOf(TrozoDiferencia(TrozoDiferencia.Tipo.QUITADO, a), TrozoDiferencia(TrozoDiferencia.Tipo.AÑADIDO, b))
        // Reconstrucción hacia atrás.
        val pasos = ArrayList<Pair<TrozoDiferencia.Tipo, String>>()
        var i = n; var j = m
        for (d in fin downTo 1) {
            val vd = trazas[d]
            val k = i - j
            val kPrev = if (k == -d || (k != d && vd[off + k - 1] < vd[off + k + 1])) k + 1 else k - 1
            val iPrev = vd[off + kPrev]; val jPrev = iPrev - kPrev
            while (i > iPrev && j > jPrev) { i--; j--; pasos += TrozoDiferencia.Tipo.IGUAL to y[j] }
            if (i == iPrev) { j--; pasos += TrozoDiferencia.Tipo.AÑADIDO to y[j] } else { i--; pasos += TrozoDiferencia.Tipo.QUITADO to x[i] }
        }
        while (i > 0 && j > 0) { i--; j--; pasos += TrozoDiferencia.Tipo.IGUAL to y[j] }
        // Juntar palabras seguidas del mismo tipo.
        val res = ArrayList<TrozoDiferencia>()
        for ((tipo, p) in pasos.asReversed()) {
            val ult = res.lastOrNull()
            if (ult != null && ult.tipo == tipo) res[res.lastIndex] = ult.copy(texto = ult.texto + " " + p) else res += TrozoDiferencia(tipo, p)
        }
        return res
    }
}
