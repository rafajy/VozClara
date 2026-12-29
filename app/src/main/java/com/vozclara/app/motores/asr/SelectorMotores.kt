package com.vozclara.app.motores.asr

import com.vozclara.app.comun.ModoUso
import com.vozclara.app.motores.modelos.CalidadAsr
import com.vozclara.app.motores.modelos.Catalogo
import com.vozclara.app.motores.modelos.CatalogoModelos
import com.vozclara.app.motores.nube.AjustesNube
import com.vozclara.app.motores.nube.CatalogoNube
import com.vozclara.app.motores.nube.EstadoUso
import com.vozclara.app.motores.nube.LogicaCupos
import com.vozclara.app.motores.nube.Proveedor
import com.vozclara.app.motores.nube.TipoProveedor

/** Por qué no se puede usar la nube ahora mismo. */
enum class MotivoSinNube { SOLO_LOCAL, SIN_CLAVES, AGOTADOS, SIN_RED }

/** Resultado de elegir motor y modelo para una transcripción. */
sealed interface Eleccion {
    data class Local(val opciones: OpcionesAsr) : Eleccion
    /** Nube con la cadena de proveedores de `opciones.nube` (y respaldo local si `opciones.modelo` está descargado). */
    data class Nube(val opciones: OpcionesAsr) : Eleccion
    /** Falta el modelo [modeloId]: hay que descargarlo (o elegir otra calidad). */
    data class FaltaModelo(val modeloId: String) : Eleccion
    /** Se pidió la nube y no se puede usar por [motivo]. */
    data class NubeNoDisponible(val motivo: MotivoSinNube) : Eleccion
}

/** Lo que el selector necesita saber de la nube. */
data class ContextoNube(
    val catalogo: CatalogoNube = CatalogoNube(0, "", emptyList()),
    val ajustes: AjustesNube = AjustesNube(),
    /** Proveedores con clave (y cuenta si la necesitan). */
    val configurados: Set<String> = emptySet(),
    val usos: Map<String, EstadoUso> = emptyMap(),
    val hayRed: Boolean = true,
    val duracionMs: Long = 0,
)

/**
 * Elige motor y modelo según el modo de uso, los ajustes, las claves, los cupos y la red (lógica pura, con tests).
 * - Local. Simple: el modelo predeterminado si está descargado; si no, el mejor descargado. Medio: el descargado de la
 *   calidad elegida. Avanzado: el modelo exacto si se eligió.
 * - Automático (y siempre en Simple): local si hay modelo y el audio dura como mucho [LOCAL_HASTA_MS] o no hay red;
 *   si no, la nube por orden (GRATIS → CRÉDITO GRATIS → DE PAGO si se permite). Sin nube disponible, local.
 * - Nube: la cadena de proveedores disponibles, o el proveedor exacto elegido en Avanzado.
 */
object SelectorMotores {
    /** Audios de hasta 15 min se hacen en local en «Automático» si hay modelo (más largos, mejor en la nube). */
    const val LOCAL_HASTA_MS = 15 * 60_000L

    fun elegir(
        modo: ModoUso, a: AjustesTranscripcion, catalogo: Catalogo, instalado: (String) -> Boolean, hilosAuto: Int,
        nube: ContextoNube = ContextoNube(),
        conHablantes: Boolean = false,
    ): Eleccion {
        val numHablantes = if (conHablantes && modo != ModoUso.SIMPLE) a.hablantes.numero.takeIf { it in 1..10 } else null
        val local = elegirLocal(modo, a, catalogo, instalado, hilosAuto, nube.duracionMs).let {
            if (it is Eleccion.Local) Eleccion.Local(it.opciones.copy(conHablantes = conHablantes, numHablantes = numHablantes)) else it
        }
        val motor = if (modo == ModoUso.SIMPLE) MotorElegido.AUTOMATICO else a.motor
        if (motor == MotorElegido.LOCAL) return local
        val n = nube.ajustes
        val exacto = n.proveedor.takeIf { modo == ModoUso.AVANZADO && motor == MotorElegido.NUBE }
        val permitidos = ordenar(nube.catalogo, n).filter { it.id in nube.configurados }.let { l -> if (exacto != null) l.filter { it.id == exacto } else l }
        // Con hablantes van primero los proveedores que los reconocen (los demás: hablantes en el móvil después).
        val cadena = permitidos.filter { !LogicaCupos.agotado(it, nube.usos[it.id] ?: EstadoUso()) }
            .let { l -> if (conHablantes) l.sortedBy { if (it.hablantes) 0 else 1 } else l }
        val sinNube: MotivoSinNube? = when {
            n.soloLocal -> MotivoSinNube.SOLO_LOCAL
            permitidos.isEmpty() -> MotivoSinNube.SIN_CLAVES
            cadena.isEmpty() -> MotivoSinNube.AGOTADOS
            !nube.hayRed -> MotivoSinNube.SIN_RED
            else -> null
        }
        val modeloLocal = (local as? Eleccion.Local)?.opciones?.modelo
        fun enNube(): Eleccion {
            val base = (local as? Eleccion.Local)?.opciones ?: opcionesComunes(modo, a).copy(conHablantes = conHablantes, numHablantes = numHablantes)
            return Eleccion.Nube(
                base.copy(
                    modelo = modeloLocal.orEmpty(),
                    nube = cadena.map { it.id },
                    modelosNube = cadena.associate { it.id to (n.modelos[it.id]?.takeIf { m -> m.isNotBlank() } ?: it.modelos.first()) },
                    respaldoLocal = exacto == null,
                ),
            )
        }
        return when (motor) {
            MotorElegido.NUBE -> if (sinNube != null) Eleccion.NubeNoDisponible(sinNube) else enNube()
            else -> when {
                sinNube == null && (modeloLocal == null || nube.duracionMs > LOCAL_HASTA_MS) -> enNube()
                else -> local
            }
        }
    }

    /** Proveedores en orden de preferencia: por tipo (GRATIS, CRÉDITO, PAGO si se permite) y, dentro, el orden del usuario. */
    fun ordenar(catalogo: CatalogoNube, n: AjustesNube): List<Proveedor> {
        val posicion = { p: Proveedor -> n.orden.indexOf(p.id).let { if (it < 0) Int.MAX_VALUE else it } }
        return catalogo.transcripcion
            .filter { !(n.soloGratis && it.tipo == TipoProveedor.PAGO) }
            .withIndex()
            .sortedWith(compareBy({ it.value.tipo.ordinal }, { posicion(it.value) }, { it.index }))
            .map { it.value }
    }

    /** Desde esta duración, «Equilibrado» transcribe con haz 1 (búsqueda codiciosa): más rápido, casi igual de preciso. */
    const val HAZ_1_DESDE_MS = 30 * 60_000L

    /** Corrección 16: modelos que se pueden fusionar con el elegido (4 en total: el tiempo se suma). */
    const val MAX_FUSION = 3

    /** Haz automático según la calidad del modelo (también para cada modelo de la fusión). */
    fun hazAuto(calidad: CalidadAsr, duracionMs: Long): Int = when (calidad) {
        CalidadAsr.RAPIDO -> 1
        CalidadAsr.EQUILIBRADO -> if (duracionMs > HAZ_1_DESDE_MS) 1 else 3
        CalidadAsr.PRECISO -> 5
    }

    private fun elegirLocal(
        modo: ModoUso, a: AjustesTranscripcion, catalogo: Catalogo, instalado: (String) -> Boolean, hilosAuto: Int, duracionMs: Long,
    ): Eleccion {
        val predeterminado = a.modelo ?: CatalogoModelos.predeterminado(catalogo).id
        val modelo: String = when (modo) {
            ModoUso.SIMPLE -> when {
                // Bloque 4: Parakeet (≈10–18× más rápido que turbo, precisión parecida en español) si está descargado y
                // no se eligió otro modelo en Ajustes ni hay vocabulario propio (Parakeet no usa el prompt de whisper).
                a.modelo == null && a.vocabulario.isBlank() && catalogo.whisper.any { it.preferido && instalado(it.id) } ->
                    catalogo.whisper.first { it.preferido && instalado(it.id) }.id
                instalado(predeterminado) -> predeterminado
                else -> catalogo.whisper.filter { instalado(it.id) && (it.esWhisper || a.vocabulario.isBlank()) }
                    .maxByOrNull { it.precision }?.id
                    ?: catalogo.whisper.filter { instalado(it.id) }.maxByOrNull { it.precision }?.id ?: predeterminado
            }
            // Medio: el predeterminado de Ajustes si es de la calidad elegida y está descargado; si no, cualquier
            // modelo descargado de esa calidad; si no hay ninguno, el recomendado para esa calidad (se pedirá descargarlo).
            ModoUso.MEDIO -> {
                // Con vocabulario propio se prefiere Whisper (Parakeet no lo usa) si hay alguno de esa calidad descargado.
                val todosDeCalidad = catalogo.whisper.filter { it.calidad == a.calidad }
                val deCalidad = if (a.vocabulario.isNotBlank() && todosDeCalidad.any { it.esWhisper && instalado(it.id) })
                    todosDeCalidad.filter { it.esWhisper } else todosDeCalidad
                val recomendado = CatalogoModelos.paraCalidad(catalogo, a.calidad)?.id?.takeIf { id -> deCalidad.any { it.id == id } }
                    ?: deCalidad.firstOrNull { it.predeterminado }?.id ?: deCalidad.firstOrNull()?.id
                when {
                    a.modelo != null && deCalidad.any { it.id == a.modelo } && instalado(a.modelo) -> a.modelo
                    recomendado != null && instalado(recomendado) -> recomendado
                    else -> deCalidad.firstOrNull { instalado(it.id) }?.id ?: recomendado ?: predeterminado
                }
            }
            ModoUso.AVANZADO -> a.modelo ?: CatalogoModelos.paraCalidad(catalogo, a.calidad)?.id ?: predeterminado
        }
        if (!instalado(modelo)) return Eleccion.FaltaModelo(modelo)
        val calidad = catalogo.whisper.firstOrNull { it.id == modelo }?.calidad ?: CalidadAsr.EQUILIBRADO
        val hazAuto = hazAuto(calidad, duracionMs)
        val avanzado = modo == ModoUso.AVANZADO
        return Eleccion.Local(
            opcionesComunes(modo, a).copy(
                modelo = modelo,
                haz = if (avanzado && a.haz > 0) a.haz.coerceIn(1, 8) else hazAuto,
                hazManual = avanzado && a.haz > 0,
                temperatura = if (avanzado) a.temperatura.coerceIn(0f, 1f) else 0f,
                umbralNoVoz = if (avanzado) a.umbralNoVoz.coerceIn(0f, 1f) else 0.6f,
                hilos = if (a.hilos > 0) a.hilos.coerceIn(1, 16) else hilosAuto, // Ajustes › Rendimiento (todos los modos)
                maxLongitudSegmento = if (avanzado) a.maxLongitudSegmento.coerceIn(0, 500) else 0,
                // Corrección 16: fusión solo en Avanzado, con modelos de grabación descargados distintos del base.
                fusion = if (avanzado) a.fusion.distinct().filter { id -> id != modelo && instalado(id) && catalogo.whisper.any { it.id == id } }
                    .take(MAX_FUSION) else emptyList(),
            ),
        )
    }

    /** Opciones que no dependen del motor. El vocabulario es del usuario, no un parámetro: se aplica en todos los modos. */
    private fun opcionesComunes(modo: ModoUso, a: AjustesTranscripcion) = OpcionesAsr(
        modelo = "",
        vocabulario = a.vocabulario,
        quitarMuletillas = modo != ModoUso.SIMPLE && a.quitarMuletillas,
        numerosEnCifras = modo == ModoUso.SIMPLE || a.numerosEnCifras,
        usarTratado = modo == ModoUso.SIMPLE || a.usarTratado,
    )
}
