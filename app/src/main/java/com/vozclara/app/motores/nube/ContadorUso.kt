package com.vozclara.app.motores.nube

import com.vozclara.app.datos.bd.SumaUso
import com.vozclara.app.datos.bd.UsoDao
import com.vozclara.app.datos.bd.UsoProveedor
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Contador de uso por proveedor y día (UTC, cuando se renuevan los cupos de la mayoría), guardado en Room.
 * También respeta el límite de peticiones por minuto antes de enviar (ventana deslizante en memoria).
 */
@Singleton
class ContadorUso @Inject constructor(private val dao: UsoDao) {
    private val recientes = HashMap<String, ArrayDeque<Long>>()
    private val mutex = Mutex()
    /** Pausas temporales por límite por minuto u hora (en memoria): proveedor → instante hasta el que no se usa. */
    private val pausas = java.util.concurrent.ConcurrentHashMap<String, Long>()
    /** Audio enviado en la última hora (instante, ms de audio) para el límite `audioSegHora`. */
    private val audioHora = HashMap<String, ArrayDeque<Pair<Long, Long>>>()

    fun pausar(proveedor: String, hastaMs: Long) { pausas.merge(proveedor, hastaMs, ::maxOf) }

    /** Instante hasta el que el proveedor está en pausa, o null si se puede usar ya. */
    fun pausadoHasta(proveedor: String): Long? = pausas[proveedor]?.takeIf { it > System.currentTimeMillis() }

    /**
     * Si enviar [audioMs] más pasaría del límite por hora, devuelve el instante en que habrá sitio; si no, null.
     * Solo cuenta lo enviado desde que se abrió la app (los cupos por hora se renuevan solos).
     */
    @Synchronized
    fun esperaPorHora(proveedor: String, limiteS: Int?, audioMs: Long): Long? {
        if (limiteS == null) return null
        val cola = audioHora.getOrPut(proveedor) { ArrayDeque() }
        val ahora = System.currentTimeMillis()
        while (cola.isNotEmpty() && ahora - cola.first().first >= 3_600_000) cola.removeFirst()
        if (cola.sumOf { it.second } + audioMs <= limiteS * 1000L) return null
        return (cola.firstOrNull()?.first ?: ahora) + 3_600_000
    }

    @Synchronized
    private fun anotarHora(proveedor: String, audioMs: Long) {
        audioHora.getOrPut(proveedor) { ArrayDeque() }.addLast(System.currentTimeMillis() to audioMs)
    }

    suspend fun registrar(proveedor: String, peticiones: Int, audioMs: Long, tokens: Long = 0) {
        val d = dia()
        dao.asegurar(proveedor, d)
        dao.sumar(proveedor, d, peticiones, audioMs, tokens)
        if (audioMs > 0) anotarHora(proveedor, audioMs)
    }

    suspend fun marcarAgotado(proveedor: String) {
        val d = dia()
        dao.asegurar(proveedor, d)
        dao.marcarAgotado(proveedor, d, true)
    }

    suspend fun estado(proveedor: String): EstadoUso {
        val delMes = dao.leerDesde(mes()).filter { it.proveedor == proveedor }
        return aEstado(delMes.firstOrNull { it.dia == dia() }, delMes, dao.total(proveedor))
    }

    suspend fun estados(): Map<String, EstadoUso> {
        val filas = dao.leerDesde(mes())
        return filas.map { it.proveedor }.toSet().associateWith { estado(it) }
    }

    /** Estado de todos los proveedores (para Ajustes y Transcribir), que se actualiza solo. */
    fun observar(): Flow<Map<String, EstadoUso>> = combine(dao.observarDesde(mes()), dao.observarTotales()) { filasMes, totales ->
        val ids = filasMes.map { it.proveedor }.toSet() + totales.map { it.proveedor }
        val hoy = dia()
        ids.associateWith { id ->
            val delMes = filasMes.filter { it.proveedor == id }
            val total = totales.firstOrNull { it.proveedor == id }?.audioMs ?: 0
            aEstado(delMes.firstOrNull { it.dia == hoy }, delMes, SumaUso(0, total, 0))
        }
    }

    /** Espera lo necesario para no pasar de [porMinuto] peticiones en 60 s y anota la petición. */
    suspend fun esperarTurno(proveedor: String, porMinuto: Int?) {
        if (porMinuto == null || porMinuto <= 0) return
        while (true) {
            val espera = mutex.withLock {
                val cola = recientes.getOrPut(proveedor) { ArrayDeque() }
                val ahora = System.currentTimeMillis()
                while (cola.isNotEmpty() && ahora - cola.first() >= 60_000) cola.removeFirst()
                if (cola.size < porMinuto) { cola.addLast(ahora); 0L } else 60_000 - (ahora - cola.first()) + 50
            }
            if (espera <= 0) return
            delay(espera)
        }
    }

    private fun aEstado(hoy: UsoProveedor?, delMes: List<UsoProveedor>, total: SumaUso) = EstadoUso(
        dia = SumaUso(hoy?.peticiones ?: 0, hoy?.audioMs ?: 0, hoy?.tokens ?: 0),
        mes = SumaUso(delMes.sumOf { it.peticiones }, delMes.sumOf { it.audioMs }, delMes.sumOf { it.tokens }),
        total = total,
        agotadoHoy = hoy?.agotado == true,
    )

    companion object {
        private val DIA = DateTimeFormatter.ofPattern("yyyy-MM-dd").withZone(ZoneOffset.UTC)
        fun dia(): String = DIA.format(Instant.now())
        fun mes(): String = dia().substring(0, 7)
    }
}
