package com.vozclara.escritorio.datos

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.almacenPreferencias
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.vozclara.app.captura.AjustesGrabacion
import com.vozclara.app.comun.ModoUso
import com.vozclara.app.comun.TemaApp
import com.vozclara.app.datos.ajustes.AjustesApariencia
import com.vozclara.app.datos.ajustes.AjustesGenerales
import com.vozclara.app.datos.ajustes.RepositorioAjustes
import com.vozclara.escritorio.captura.AjustesGrabacionEscritorio
import com.vozclara.escritorio.captura.CalidadGrabacion
import com.vozclara.escritorio.captura.FormatoGrabacion
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.serialization.json.Json

/** Lo que usa la ventana del PC de los ajustes (vista de los ajustes de la app Android más los propios del PC). */
data class AjustesEscritorio(
    val modo: ModoUso = ModoUso.SIMPLE,
    val tema: TemaApp = TemaApp.SISTEMA,
    /** En el PC, «color dinámico» es el color de acento del escritorio (KDE). */
    val colorDinamico: Boolean = true,
    val apariencia: AjustesApariencia = AjustesApariencia(),
    val bienvenidaVista: Boolean = false,
    val audioActivoId: Long? = null,
    val grabacion: AjustesGrabacionEscritorio = AjustesGrabacionEscritorio(),
    val generales: AjustesGenerales = AjustesGenerales(),
)

/**
 * Ajustes del PC (fase E3): una sola fuente, la de la app Android (RepositorioAjustes, en ~/.config/VozClara/
 * ajustes.preferences_pb), que comparten las pantallas de Android y la ventana. Lo que solo existe en el PC (el
 * dispositivo de captura) va aparte, en escritorio.preferences_pb. [migrar] pasa los ajustes guardados por las
 * versiones E1–E2 (otras claves) al formato de Android.
 */
class RepositorioAjustesEscritorio(contexto: Context) {
    val android = RepositorioAjustes(contexto)
    private val escritorio: DataStore<Preferences> = almacenPreferencias("escritorio")

    val ajustes: Flow<AjustesEscritorio> = combine(android.ajustes, escritorio.data) { a, e ->
        AjustesEscritorio(
            modo = a.modoUso, tema = a.tema, colorDinamico = a.colorDinamico, apariencia = a.apariencia,
            bienvenidaVista = a.bienvenidaVista, audioActivoId = a.audioActivoId,
            grabacion = deAndroid(a.grabacion, e[DISPOSITIVO]), generales = a.generales,
        )
    }

    suspend fun cambiarAudioActivo(id: Long?) = android.cambiarAudioActivo(id)
    suspend fun cambiarGenerales(cambio: (AjustesGenerales) -> AjustesGenerales) = android.cambiarGenerales(cambio)
    suspend fun cambiarModo(m: ModoUso) = android.cambiarModo(m)
    suspend fun cambiarTema(t: TemaApp) = android.cambiarTema(t)
    suspend fun cambiarColorDinamico(activo: Boolean) = android.cambiarColorDinamico(activo)
    suspend fun cambiarApariencia(cambio: (AjustesApariencia) -> AjustesApariencia) = android.cambiarApariencia(cambio)
    suspend fun marcarBienvenidaVista() = android.marcarBienvenidaVista()

    /** Cambio atómico de la grabación: los campos comunes van a Android; el dispositivo, a los ajustes del PC. */
    suspend fun cambiarGrabacion(cambio: (AjustesGrabacionEscritorio) -> AjustesGrabacionEscritorio) {
        var dispositivo: String? = null
        escritorio.edit { e ->
            android.cambiarGrabacion { g ->
                val nuevo = cambio(deAndroid(g, e[DISPOSITIVO]))
                dispositivo = nuevo.dispositivo
                aAndroid(g, nuevo)
            }
            if (dispositivo == null) e.remove(DISPOSITIVO) else e[DISPOSITIVO] = dispositivo!!
        }
    }

    companion object {
        private val DISPOSITIVO = stringPreferencesKey("dispositivo")

        fun deAndroid(g: AjustesGrabacion, dispositivo: String?) = AjustesGrabacionEscritorio(
            calidad = CalidadGrabacion.valueOf(g.calidad.name), dispositivo = dispositivo, gananciaManual = g.gananciaManual,
            gananciaDb = g.gananciaDb, pararPorSilencio = g.pararPorSilencio, formato = FormatoGrabacion.valueOf(g.formato.name),
            frecuencia = g.frecuencia, bits = g.bits, canales = g.canales, umbralSilencioDb = g.umbralSilencioDb,
            minutosSilencio = g.minutosSilencio, vivo = g.vivo,
        )

        fun aAndroid(g: AjustesGrabacion, e: AjustesGrabacionEscritorio) = g.copy(
            calidad = com.vozclara.app.captura.CalidadGrabacion.valueOf(e.calidad.name), gananciaManual = e.gananciaManual,
            gananciaDb = e.gananciaDb, pararPorSilencio = e.pararPorSilencio,
            formato = com.vozclara.app.captura.FormatoGrabacion.valueOf(e.formato.name), frecuencia = e.frecuencia, bits = e.bits,
            canales = e.canales, umbralSilencioDb = e.umbralSilencioDb, minutosSilencio = e.minutosSilencio, vivo = e.vivo,
        )

        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

        /**
         * Ajustes de las versiones E1–E2 (mismo archivo, otras claves): «modo» → «modo_uso»; el acento y demás de
         * apariencia, en claves sueltas → JSON «apariencia» (con acento elegido, sin color dinámico); el dispositivo de
         * captura del JSON «grabacion» → ajustes del PC. Se hace una vez, antes de abrir RepositorioAjustes.
         */
        suspend fun migrar() {
            val ajustes = almacenPreferencias("ajustes")
            val escritorio = almacenPreferencias("escritorio")
            val viejoModo = stringPreferencesKey("modo")
            val acento = intPreferencesKey("acento"); val escala = floatPreferencesKey("escala_texto")
            val compacta = booleanPreferencesKey("compacta"); val reducir = booleanPreferencesKey("reducir_animaciones")
            val contraste = booleanPreferencesKey("alto_contraste")
            var dispositivo: String? = null
            ajustes.edit { p ->
                p[viejoModo]?.let { m -> if (p[stringPreferencesKey("modo_uso")] == null) p[stringPreferencesKey("modo_uso")] = m; p.remove(viejoModo) }
                if (p[acento] != null || p[escala] != null || p[compacta] != null || p[reducir] != null || p[contraste] != null) {
                    val a = AjustesApariencia(
                        acento = p[acento] ?: 0, escalaTexto = p[escala] ?: 1f, compacta = p[compacta] ?: false,
                        reducirAnimaciones = p[reducir] ?: false, altoContraste = p[contraste] ?: false,
                    )
                    p[stringPreferencesKey("apariencia")] = json.encodeToString(AjustesApariencia.serializer(), a)
                    if (a.acento > 0) p[booleanPreferencesKey("color_dinamico")] = false
                    listOf(acento, escala, compacta, reducir, contraste).forEach { p.remove(it) }
                }
                p[stringPreferencesKey("grabacion")]?.let { t ->
                    dispositivo = runCatching { json.decodeFromString(AjustesGrabacionEscritorio.serializer(), t) }.getOrNull()?.dispositivo
                }
            }
            dispositivo?.let { d -> escritorio.edit { e -> if (e[DISPOSITIVO] == null) e[DISPOSITIVO] = d } }
        }
    }
}
