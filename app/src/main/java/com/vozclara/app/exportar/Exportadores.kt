package com.vozclara.app.exportar

import com.vozclara.app.datos.bd.Segmento
import com.vozclara.app.texto.Bloque
import com.vozclara.app.texto.Documento
import com.vozclara.app.texto.Edicion
import com.vozclara.app.texto.Parrafos
import java.io.OutputStream
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Formatos de exportación del texto (docs/02_ARQUITECTURA.md › Exportación). */
enum class FormatoExport(val extension: String, val mime: String) {
    TXT("txt", "text/plain"),
    MD("md", "text/markdown"),
    DOCX("docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
    PDF("pdf", "application/pdf"),
    SRT("srt", "application/x-subrip"),
    VTT("vtt", "text/vtt"),
}

data class OpcionesExport(val conHablantes: Boolean = true, val conTiempos: Boolean = false)

/**
 * Lo que se exporta: título, una línea de datos (fecha · duración) ya formateada, y el documento.
 * [desconocido] es el nombre que se usa para un turno sin hablante.
 */
data class ContenidoExport(val titulo: String, val subtitulo: String, val documento: Documento, val desconocido: String) {
    /** Turnos (con hablantes) o párrafos (sin ellos). */
    fun bloques(o: OpcionesExport): List<Bloque> =
        if (o.conHablantes && documento.conHablantes) Parrafos.turnos(documento.segmentos, documento.hablantes)
        else Parrafos.agrupar(documento.segmentos)

    fun nombre(b: Bloque): String = b.hablante?.nombre ?: desconocido
}

/** Exportadores de texto plano, Markdown, DOCX, SRT y VTT (lógica pura; el PDF está en [EscritorPdf]). */
object Exportadores {
    fun txt(c: ContenidoExport, o: OpcionesExport): String = buildString {
        append(c.titulo).append('\n')
        if (c.subtitulo.isNotEmpty()) append(c.subtitulo).append('\n')
        val turnos = o.conHablantes && c.documento.conHablantes
        for (b in c.bloques(o)) {
            append('\n')
            if (o.conTiempos) append('[').append(tiempoCorto(b.inicioMs)).append("] ")
            if (turnos) append(c.nombre(b)).append(": ")
            append(b.texto).append('\n')
        }
    }

    fun md(c: ContenidoExport, o: OpcionesExport): String = buildString {
        append("# ").append(escaparMd(c.titulo)).append('\n')
        if (c.subtitulo.isNotEmpty()) append('\n').append('_').append(escaparMd(c.subtitulo)).append("_\n")
        val turnos = o.conHablantes && c.documento.conHablantes
        for (b in c.bloques(o)) {
            append('\n')
            if (turnos) {
                append("**").append(escaparMd(c.nombre(b))).append("**")
                if (o.conTiempos) append(" · `").append(tiempoCorto(b.inicioMs)).append('`')
                append("  \n")
            } else if (o.conTiempos) append('`').append(tiempoCorto(b.inicioMs)).append("` ")
            append(escaparMd(b.texto)).append('\n')
        }
    }

    private fun escaparMd(t: String): String = buildString {
        t.forEachIndexed { i, ch ->
            if (ch in "\\`*_[]<>|" || (i == 0 && ch in "#+-=>")) append('\\')
            append(ch)
        }
    }

    // ── DOCX (OOXML mínimo hecho a mano) ──

    fun docx(c: ContenidoExport, o: OpcionesExport, salida: OutputStream) {
        val turnos = o.conHablantes && c.documento.conHablantes
        val cuerpo = StringBuilder()
        cuerpo.append(parrafo(run(c.titulo, negrita = true, medioPuntos = 36), espacioDespues = 120))
        if (c.subtitulo.isNotEmpty()) cuerpo.append(parrafo(run(c.subtitulo, color = "666666", medioPuntos = 20), espacioDespues = 240))
        for (b in c.bloques(o)) {
            val cabecera = StringBuilder()
            if (turnos) cabecera.append(run(c.nombre(b), negrita = true))
            if (o.conTiempos) cabecera.append(run((if (turnos) "  " else "") + tiempoCorto(b.inicioMs), color = "666666", medioPuntos = 18))
            if (turnos) {
                cuerpo.append(parrafo(cabecera.toString(), espacioDespues = 0, conSiguiente = true))
                cuerpo.append(parrafo(run(b.texto), espacioDespues = 200))
            } else {
                if (o.conTiempos) cabecera.append(run(" "))
                cuerpo.append(parrafo(cabecera.toString() + run(b.texto), espacioDespues = 200))
            }
        }
        val documento = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body>$cuerpo<w:sectPr><w:pgSz w:w="11906" w:h="16838"/><w:pgMar w:top="1134" w:right="1134" w:bottom="1134" w:left="1134" w:header="709" w:footer="709" w:gutter="0"/></w:sectPr></w:body></w:document>"""
        ZipOutputStream(salida).use { z ->
            fun entrada(nombre: String, texto: String) { z.putNextEntry(ZipEntry(nombre)); z.write(texto.toByteArray()); z.closeEntry() }
            entrada("[Content_Types].xml", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/><Override PartName="/docProps/core.xml" ContentType="application/vnd.openxmlformats-package.core-properties+xml"/></Types>""")
            entrada("_rels/.rels", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/><Relationship Id="rId2" Type="http://schemas.openxmlformats.org/package/2006/relationships/metadata/core-properties" Target="docProps/core.xml"/></Relationships>""")
            entrada("docProps/core.xml", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<cp:coreProperties xmlns:cp="http://schemas.openxmlformats.org/package/2006/metadata/core-properties" xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:title>${xml(c.titulo)}</dc:title><dc:language>es-ES</dc:language></cp:coreProperties>""")
            entrada("word/document.xml", documento)
        }
    }

    private fun parrafo(runs: String, espacioDespues: Int, conSiguiente: Boolean = false): String =
        "<w:p><w:pPr>${if (conSiguiente) "<w:keepNext/>" else ""}<w:spacing w:after=\"$espacioDespues\"/></w:pPr>$runs</w:p>"

    private fun run(t: String, negrita: Boolean = false, color: String? = null, medioPuntos: Int = 22): String {
        val pr = buildString {
            append("<w:rPr>")
            if (negrita) append("<w:b/>")
            if (color != null) append("<w:color w:val=\"$color\"/>")
            append("<w:sz w:val=\"$medioPuntos\"/><w:lang w:val=\"es-ES\"/></w:rPr>")
        }
        return "<w:r>$pr<w:t xml:space=\"preserve\">${xml(t)}</w:t></w:r>"
    }

    /** Escapa XML y quita los caracteres que XML 1.0 no admite. */
    fun xml(t: String): String = buildString {
        for (ch in t) when {
            ch == '&' -> append("&amp;")
            ch == '<' -> append("&lt;")
            ch == '>' -> append("&gt;")
            ch == '"' -> append("&quot;")
            ch == '\t' || ch == '\n' || ch == '\r' -> append(' ')
            ch < ' ' || ch == '￾' || ch == '￿' -> Unit
            else -> append(ch)
        }
    }

    // ── Subtítulos ──

    /** Una línea de subtítulo: tiempos, líneas de texto (≤ 2 de ≤ 42 caracteres) y hablante si empieza turno. */
    data class Subtitulo(val inicioMs: Long, val finMs: Long, val lineas: List<String>, val hablante: String? = null)

    const val MAX_CARACTERES = 42
    const val MAX_LINEAS = 2
    const val MAX_MS = 7_000L

    /** Parte los segmentos en subtítulos de ≤ 2 líneas de ≤ 42 caracteres y ≤ 7 s, sin solaparse. */
    fun subtitulos(c: ContenidoExport, o: OpcionesExport): List<Subtitulo> {
        val turnos = o.conHablantes && c.documento.conHablantes
        val res = ArrayList<Subtitulo>()
        var hablanteAnterior: Long? = -1
        for (s in c.documento.segmentos) {
            if (s.texto.isBlank()) continue
            val nombre = if (turnos && s.hablanteId != hablanteAnterior) (c.documento.hablante(s.hablanteId)?.nombre ?: c.desconocido) else null
            hablanteAnterior = s.hablanteId
            var primero = true
            // El nombre («Ana: ») va delante de la primera línea en SRT: cuenta para los 42 caracteres.
            for ((ini, fin, palabras) in trocear(s, nombre?.let { "$it: " }.orEmpty())) {
                val texto = palabras.joinToString(" ")
                val prefijo = if (primero) nombre?.let { "$it: " }.orEmpty() else ""
                val lineas = envolver(prefijo + texto)?.takeIf { it[0].startsWith(prefijo) && it[0].length > prefijo.length }
                    ?.let { ls -> listOf(ls[0].removePrefix(prefijo)) + ls.drop(1) } ?: envolver(texto)
                res += Subtitulo(ini, fin, lineas ?: listOf(texto), if (primero) nombre else null)
                primero = false
            }
        }
        // Sin solapes y con una duración mínima razonable.
        for (i in res.indices) {
            val sig = res.getOrNull(i + 1)?.inicioMs
            var fin = res[i].finMs
            if (sig != null && fin > sig) fin = sig
            if (fin <= res[i].inicioMs) fin = res[i].inicioMs + 1
            res[i] = res[i].copy(finMs = fin)
        }
        return res
    }

    private data class Trozo(val inicioMs: Long, val finMs: Long, val palabras: List<String>)

    private data class PalabraT(val texto: String, val inicioMs: Long, val finMs: Long)

    /** Palabras del segmento con tiempos (los de la transcripción o, si no hay, repartidos por longitud). */
    private fun palabrasConTiempo(s: Segmento): List<PalabraT> {
        val propias = Edicion.palabras(s).filter { it.texto.isNotBlank() }
        val textos = s.texto.split(' ').filter { it.isNotEmpty() }
        if (propias.size == textos.size && propias.isNotEmpty()) {
            return textos.mapIndexed { i, t -> PalabraT(t, propias[i].inicioMs.coerceIn(s.inicioMs, s.finMs), propias[i].finMs.coerceIn(s.inicioMs, s.finMs)) }
        }
        val total = textos.sumOf { it.length + 1 }.coerceAtLeast(1)
        var t = s.inicioMs
        val dur = (s.finMs - s.inicioMs).coerceAtLeast(0)
        return textos.mapIndexed { i, p ->
            val f = if (i == textos.lastIndex) s.finMs else t + dur * (p.length + 1) / total
            PalabraT(p, t, f).also { t = f }
        }
    }

    private fun trocear(s: Segmento, prefijo: String): List<Trozo> {
        val ps = palabrasConTiempo(s)
        val res = ArrayList<Trozo>()
        var actual = ArrayList<PalabraT>()
        for (p in ps) {
            if (actual.isNotEmpty()) {
                val texto = (if (res.isEmpty()) prefijo else "") + (actual.map { it.texto } + p.texto).joinToString(" ")
                val demasiado = envolver(texto) == null || p.finMs - actual.first().inicioMs > MAX_MS
                // Mejor cortar tras un signo de puntuación si el trozo ya va por la mitad.
                val pausaNatural = actual.last().texto.last() in ".?!;:" && actual.sumOf { it.texto.length + 1 } > MAX_CARACTERES
                if (demasiado || pausaNatural) {
                    res += Trozo(actual.first().inicioMs, actual.last().finMs, actual.map { it.texto }); actual = ArrayList()
                }
            }
            actual += p
        }
        if (actual.isNotEmpty()) res += Trozo(actual.first().inicioMs, actual.last().finMs, actual.map { it.texto })
        if (res.isNotEmpty()) {
            // El primero empieza con el segmento y el último acaba con él, sin pasar de 7 s.
            res[0] = res[0].copy(inicioMs = maxOf(s.inicioMs, res[0].finMs - MAX_MS))
            val u = res.last()
            res[res.lastIndex] = u.copy(finMs = minOf(maxOf(s.finMs, u.inicioMs + 1), u.inicioMs + MAX_MS))
        }
        return res
    }

    /** Reparte [texto] en ≤ 2 líneas de ≤ 42 caracteres (lo más equilibradas posible); null si no cabe. */
    fun envolver(texto: String): List<String>? {
        if (texto.length <= MAX_CARACTERES) return listOf(texto)
        if (texto.length > MAX_CARACTERES * MAX_LINEAS + 1) return null
        val mitad = texto.length / 2
        val espacios = texto.indices.filter { texto[it] == ' ' }
        val corte = espacios.filter { it <= MAX_CARACTERES && texto.length - it - 1 <= MAX_CARACTERES }.minByOrNull { kotlin.math.abs(it - mitad) }
            ?: return if (espacios.isEmpty()) listOf(texto) else null
        return listOf(texto.substring(0, corte), texto.substring(corte + 1))
    }

    fun srt(c: ContenidoExport, o: OpcionesExport): String = buildString {
        subtitulos(c, o).forEachIndexed { i, s ->
            append(i + 1).append('\n')
            append(tiempoSub(s.inicioMs, ',')).append(" --> ").append(tiempoSub(s.finMs, ',')).append('\n')
            val lineas = if (s.hablante != null) listOf("${s.hablante}: ${s.lineas.first()}") + s.lineas.drop(1) else s.lineas
            lineas.forEach { append(it).append('\n') }
            append('\n')
        }
    }

    fun vtt(c: ContenidoExport, o: OpcionesExport): String = buildString {
        append("WEBVTT\n\n")
        var voz: String? = null
        subtitulos(c, o).forEach { s ->
            if (s.hablante != null) voz = s.hablante
            append(tiempoSub(s.inicioMs, '.')).append(" --> ").append(tiempoSub(s.finMs, '.')).append('\n')
            val texto = s.lineas.joinToString("\n") { vttTexto(it) }
            val v = voz
            if (o.conHablantes && c.documento.conHablantes && v != null) append("<v ").append(vttTexto(v)).append('>')
            append(texto).append("\n\n")
        }
    }

    private fun vttTexto(t: String) = t.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("-->", "--&gt;")

    /** «00:01:02,345» (SRT) o «00:01:02.345» (VTT). */
    fun tiempoSub(ms: Long, separador: Char): String {
        val v = ms.coerceAtLeast(0)
        return String.format(Locale.ROOT, "%02d:%02d:%02d%c%03d", v / 3_600_000, (v / 60_000) % 60, (v / 1000) % 60, separador, v % 1000)
    }

    /** «4:05» o «1:02:03». */
    fun tiempoCorto(ms: Long): String {
        val s = (ms / 1000).coerceAtLeast(0)
        val h = s / 3600; val m = (s % 3600) / 60; val seg = s % 60
        return if (h > 0) String.format(Locale.ROOT, "%d:%02d:%02d", h, m, seg) else String.format(Locale.ROOT, "%d:%02d", m, seg)
    }
}
