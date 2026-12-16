package com.vozclara.app.busqueda

import com.vozclara.app.datos.bd.Audio
import com.vozclara.app.datos.bd.BusquedaDao
import com.vozclara.app.resumen.MarkdownResumen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

enum class TipoCoincidencia { NOMBRE, NOTAS, TEXTO, RESUMEN, MARCADOR }

/** Una coincidencia: dónde está, el trozo resaltado y, si lo tiene, el instante del audio. */
data class Coincidencia(
    val tipo: TipoCoincidencia,
    val fragmento: Fragmento,
    val instanteMs: Long? = null,
    /** Tipo de resumen (TipoResumen.name) si [tipo] es RESUMEN. */
    val tipoResumen: String? = null,
)

/** Resultados de un audio. */
data class GrupoBusqueda(val audio: Audio, val coincidencias: List<Coincidencia>)

/**
 * Búsqueda global (E §9.2): nombres y notas de audio, transcripción activa, resúmenes, marcadores y notas, con los
 * índices FTS4 sin acentos. Resultados agrupados por audio: primero los que coinciden por nombre, luego los más recientes.
 */
@Singleton
class BuscadorGlobal @Inject constructor(private val dao: BusquedaDao) {
    suspend fun buscar(texto: String): List<GrupoBusqueda> = withContext(Dispatchers.IO) {
        val consulta = LogicaBusqueda.consulta(texto) ?: return@withContext emptyList()
        val terminos = LogicaBusqueda.terminos(texto)
        val porAudio = LinkedHashMap<Long, MutableList<Coincidencia>>()
        fun anotar(id: Long, c: Coincidencia) { porAudio.getOrPut(id) { ArrayList() } += c }

        val audios = dao.audios(consulta).associateBy { it.id }.toMutableMap()
        audios.values.forEach { a ->
            val rn = LogicaBusqueda.rangos(a.nombre, terminos)
            val enNotas = a.notas.isNotBlank() && LogicaBusqueda.rangos(a.notas, terminos).isNotEmpty()
            if (rn.isNotEmpty() || !enNotas) anotar(a.id, Coincidencia(TipoCoincidencia.NOMBRE, Fragmento(a.nombre, rn)))
            if (enNotas) {
                anotar(a.id, Coincidencia(TipoCoincidencia.NOTAS, LogicaBusqueda.fragmento(a.notas, terminos)))
            }
        }
        dao.segmentos(consulta).forEach { s ->
            anotar(s.audioId, Coincidencia(TipoCoincidencia.TEXTO, LogicaBusqueda.fragmento(s.texto, terminos), s.inicioMs))
        }
        dao.resumenes(consulta).forEach { r ->
            val plano = MarkdownResumen.bloques(r.contenidoMd).joinToString(" ") { it.textoPlano() }
            anotar(r.audioId, Coincidencia(TipoCoincidencia.RESUMEN, LogicaBusqueda.fragmento(plano, terminos), tipoResumen = r.tipo))
        }
        // Marcadores y notas: se exige que estén todas las palabras (como en FTS).
        dao.marcadores().forEach { m ->
            val n = LogicaBusqueda.normalizar(m.nota)
            if (terminos.all { t -> LogicaBusqueda.rangos(n, listOf(t)).isNotEmpty() }) {
                anotar(m.audioId, Coincidencia(TipoCoincidencia.MARCADOR, LogicaBusqueda.fragmento(m.nota, terminos), m.tiempoMs))
            }
        }
        val faltan = porAudio.keys.filter { it !in audios }
        if (faltan.isNotEmpty()) dao.audiosPorId(faltan).forEach { audios[it.id] = it }
        porAudio.mapNotNull { (id, cs) -> audios[id]?.let { GrupoBusqueda(it, ordenar(cs)) } }
            .sortedWith(compareByDescending<GrupoBusqueda> { g -> g.coincidencias.any { it.tipo == TipoCoincidencia.NOMBRE } }
                .thenByDescending { it.audio.creadoEn })
    }

    private fun ordenar(cs: List<Coincidencia>): List<Coincidencia> =
        cs.sortedWith(compareBy<Coincidencia> { it.tipo.ordinal }.thenBy { it.instanteMs ?: 0L })
}
