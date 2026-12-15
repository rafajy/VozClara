package com.vozclara.app.gestion

import com.vozclara.app.datos.bd.AudioConEstado
import java.text.Collator
import java.text.Normalizer
import java.util.Locale

/** Las cuatro categorías de estado de un audio (iconos de estado de Gestión). */
enum class CategoriaEstado { TRATADO, TRANSCRITO, HABLANTES, RESUMIDO }

/** Un chip de filtro de estado: «Tratados» = (TRATADO, true), «No tratados» = (TRATADO, false). */
data class FiltroEstado(val categoria: CategoriaEstado, val valor: Boolean)

/** Filtros activos de Gestión. Sin nada marcado equivale al chip «Todos». */
data class Filtros(
    val estados: Set<FiltroEstado> = emptySet(),
    val soloFavoritos: Boolean = false,
    val etiquetas: Set<Long> = emptySet(),
    val texto: String = "",
) {
    /** Sin filtros de chips (la búsqueda de texto va aparte). */
    val todos: Boolean get() = estados.isEmpty() && !soloFavoritos && etiquetas.isEmpty()
}

enum class CampoOrden { FECHA, NOMBRE, DURACION, TAMANO }

data class Orden(val campo: CampoOrden = CampoOrden.FECHA, val ascendente: Boolean = false) {
    fun guardar(): String = "${campo.name}_${if (ascendente) "ASC" else "DESC"}"

    companion object {
        fun leer(texto: String): Orden {
            val campo = CampoOrden.entries.firstOrNull { texto.startsWith(it.name + "_") } ?: return Orden()
            return Orden(campo, texto.endsWith("_ASC"))
        }
    }
}

/**
 * Lógica pura de Gestión (docs/01_ESPECIFICACION.md §8): filtros combinables, búsqueda y orden.
 *
 * Filtros de estado: entre categorías distintas = Y; dentro de la misma categoría, marcar ambos chips = O
 * (es decir, esa categoría no restringe). Favoritos y etiquetas se combinan con Y con el resto;
 * entre varias etiquetas marcadas = O (basta con que el audio tenga una).
 * Búsqueda: sin distinguir mayúsculas ni acentos; todas las palabras deben aparecer en el nombre, las notas o las etiquetas.
 */
object LogicaGestion {

    fun valor(e: AudioConEstado, c: CategoriaEstado): Boolean = when (c) {
        CategoriaEstado.TRATADO -> e.tratado
        CategoriaEstado.TRANSCRITO -> e.transcrito
        CategoriaEstado.HABLANTES -> e.conHablantes
        CategoriaEstado.RESUMIDO -> e.resumido
    }

    /** ¿Cumple [e] los filtros de chips? [etiquetasAudio] son los ids de etiqueta del audio. */
    fun cumpleChips(e: AudioConEstado, etiquetasAudio: Set<Long>, f: Filtros): Boolean {
        for (c in CategoriaEstado.entries) {
            val marcados = f.estados.filter { it.categoria == c }.map { it.valor }.toSet()
            // Ninguno o ambos marcados: la categoría no restringe (ambos = O).
            if (marcados.size == 1 && valor(e, c) != marcados.first()) return false
        }
        if (f.soloFavoritos && !e.audio.favorito) return false
        if (f.etiquetas.isNotEmpty() && f.etiquetas.none { it in etiquetasAudio }) return false
        return true
    }

    private val DIACRITICOS = Regex("\\p{Mn}+")
    private val ESPACIOS = Regex("\\s+")

    fun normalizar(s: String): String =
        Normalizer.normalize(s, Normalizer.Form.NFD).replace(DIACRITICOS, "").lowercase(Locale.ROOT)

    /** ¿Coincide la búsqueda [texto] con el nombre, las notas o los nombres de etiqueta del audio? */
    fun coincideTexto(e: AudioConEstado, nombresEtiquetas: List<String>, texto: String): Boolean {
        val palabras = normalizar(texto).split(ESPACIOS).filter { it.isNotEmpty() }
        if (palabras.isEmpty()) return true
        val donde = normalizar(buildString {
            append(e.audio.nombre); append(' '); append(e.audio.notas)
            nombresEtiquetas.forEach { append(' '); append(it) }
        })
        return palabras.all { it in donde }
    }

    fun comparador(orden: Orden): Comparator<AudioConEstado> {
        val cotejo = Collator.getInstance(Locale.forLanguageTag("es")).apply { strength = Collator.PRIMARY }
        val base: Comparator<AudioConEstado> = when (orden.campo) {
            CampoOrden.FECHA -> compareBy { it.audio.creadoEn }
            CampoOrden.NOMBRE -> Comparator { a, b -> cotejo.compare(a.audio.nombre, b.audio.nombre) }
            CampoOrden.DURACION -> compareBy { it.audio.duracionMs }
            CampoOrden.TAMANO -> compareBy { it.audio.tamanoBytes }
        }
        val dirigido = if (orden.ascendente) base else base.reversed()
        // Desempate estable: el más reciente primero.
        return dirigido.thenByDescending { it.audio.id }
    }

    /**
     * Aplica filtros, búsqueda y orden.
     * [etiquetasPorAudio]: ids de etiqueta de cada audio; [nombresEtiqueta]: nombre de cada etiqueta.
     */
    fun aplicar(
        lista: List<AudioConEstado>,
        etiquetasPorAudio: Map<Long, Set<Long>>,
        nombresEtiqueta: Map<Long, String>,
        filtros: Filtros,
        orden: Orden,
    ): List<AudioConEstado> = lista
        .filter { e ->
            val suyas = etiquetasPorAudio[e.audio.id].orEmpty()
            cumpleChips(e, suyas, filtros) && coincideTexto(e, suyas.mapNotNull { nombresEtiqueta[it] }, filtros.texto)
        }
        .sortedWith(comparador(orden))

    /** Marca o desmarca un chip de estado. */
    fun alternar(f: Filtros, chip: FiltroEstado): Filtros =
        f.copy(estados = if (chip in f.estados) f.estados - chip else f.estados + chip)

    fun alternarEtiqueta(f: Filtros, id: Long): Filtros =
        f.copy(etiquetas = if (id in f.etiquetas) f.etiquetas - id else f.etiquetas + id)

    /** «Todos»: quita todos los chips (mantiene la búsqueda). */
    fun limpiarChips(f: Filtros): Filtros = f.copy(estados = emptySet(), soloFavoritos = false, etiquetas = emptySet())
}
