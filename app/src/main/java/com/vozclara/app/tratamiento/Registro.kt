package com.vozclara.app.tratamiento

import com.vozclara.app.datos.bd.OperacionTratamiento

/**
 * Registro de cambios (E §4 › Registro): deshacer individual o en grupo sin descolocar los tramos de las operaciones
 * posteriores. El tramo de una operación está en la línea de tiempo que dejan las activas anteriores; si se quita (o
 * se desactiva) una que cambió la duración, los tramos posteriores pasan a la línea de tiempo sin ella, y al volver a
 * activarla, a la línea con ella.
 */
object Registro {
    /** Tipo de grupo según su id: perfil («perfil:<nombre>:<id>»), «Mejorar automáticamente» o cadena de Avanzado. */
    sealed interface Grupo {
        data class DePerfil(val nombre: String) : Grupo
        data object Automatico : Grupo
        data object Cadena : Grupo
    }

    fun idPerfil(nombre: String, sufijo: String) = "perfil:" + nombre.replace(':', ' ') + ":" + sufijo

    fun grupo(id: String?): Grupo? = when {
        id == null -> null
        id.startsWith("perfil:") -> Grupo.DePerfil(id.removePrefix("perfil:").substringBeforeLast(':'))
        id.startsWith("auto-") -> Grupo.Automatico
        else -> Grupo.Cadena
    }

    /**
     * Operaciones (de las que quedan) cuyo tramo cambia al quitar o desactivar [quitar]. Se deshacen de la última a la
     * primera: cada una solo afecta a las que van después de ella.
     */
    fun tramosAlQuitar(ops: List<OperacionTratamiento>, quitar: Set<Long>): List<OperacionTratamiento> {
        val orden = ops.sortedBy { it.orden }
        val quitadas = orden.filter { it.id in quitar && it.activa && it.cambiaDuracion }.reversed()
        if (quitadas.isEmpty()) return emptyList()
        return orden.filter { it.id !in quitar && it.tramoInicioMs != null && it.tramoFinMs != null }.mapNotNull { op ->
            var tramo: Pair<Long, Long>? = op.tramoInicioMs!! to op.tramoFinMs!!
            for (k in quitadas) {
                if (k.orden >= op.orden) continue
                tramo = tramo?.let { (a, b) -> MapaCadena.reubicar(MapaTiempos.deJson(k.quitadosJson), a, b) }
            }
            val t = tramo ?: (op.tramoInicioMs to op.tramoInicioMs + 1)
            if (t.first == op.tramoInicioMs && t.second == op.tramoFinMs) null else op.copy(tramoInicioMs = t.first, tramoFinMs = t.second)
        }
    }

    /** Operaciones posteriores cuyo tramo cambia al volver a activar [op] (con el mapa de tiempos de su último render). */
    fun tramosAlActivar(ops: List<OperacionTratamiento>, op: OperacionTratamiento): List<OperacionTratamiento> {
        if (!op.cambiaDuracion) return emptyList()
        val mapa = MapaTiempos.deJson(op.quitadosJson)
        return ops.filter { it.orden > op.orden && it.id != op.id && it.tramoInicioMs != null && it.tramoFinMs != null }.mapNotNull { o ->
            val a = mapa.aSalida(o.tramoInicioMs!!)
            val b = mapa.aSalida(o.tramoFinMs!!).coerceAtLeast(a + 1)
            if (a == o.tramoInicioMs && b == o.tramoFinMs) null else o.copy(tramoInicioMs = a, tramoFinMs = b)
        }
    }

    /**
     * Tramo de [op] en la línea de tiempo de la vista para resaltarlo: en la tratada, pasado por ella y las renderizadas
     * posteriores que cambian la duración; en la original, deshecho por las anteriores. Null si es todo el audio.
     */
    fun tramoEnVista(op: OperacionTratamiento, renderizadas: List<OperacionTratamiento>, tratada: Boolean): Pair<Long, Long>? {
        var a = op.tramoInicioMs ?: return null
        var b = op.tramoFinMs ?: return null
        val i = renderizadas.indexOfFirst { it.id == op.id }
        if (tratada) {
            if (i < 0) return a to b
            for (o in renderizadas.drop(i)) {
                if (!o.cambiaDuracion) continue
                val m = MapaTiempos.deJson(o.quitadosJson); a = m.aSalida(a); b = m.aSalida(b)
            }
        } else {
            val anteriores = if (i < 0) renderizadas.filter { it.orden < op.orden } else renderizadas.take(i)
            for (o in anteriores.reversed()) {
                if (!o.cambiaDuracion) continue
                val m = MapaTiempos.deJson(o.quitadosJson); a = m.aEntrada(a); b = m.aEntrada(b)
            }
        }
        return if (b > a) a to b else null
    }
}
