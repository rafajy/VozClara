package com.vozclara.escritorio.datos

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import com.vozclara.app.datos.ajustes.AjustesGenerales
import com.vozclara.escritorio.captura.AjustesGrabacionEscritorio
import kotlinx.serialization.json.Json
import androidx.datastore.preferences.core.stringPreferencesKey
import com.vozclara.app.comun.ModoUso
import com.vozclara.app.comun.TemaApp
import com.vozclara.app.datos.ajustes.AjustesApariencia
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import okio.Path.Companion.toOkioPath
import java.io.File

/** Ajustes del PC que ya se usan (crecen en cada fase E). */
data class AjustesEscritorio(
    val modo: ModoUso = ModoUso.SIMPLE,
    val tema: TemaApp = TemaApp.SISTEMA,
    val apariencia: AjustesApariencia = AjustesApariencia(),
    val bienvenidaVista: Boolean = false,
    val audioActivoId: Long? = null,
    val grabacion: AjustesGrabacionEscritorio = AjustesGrabacionEscritorio(),
    val generales: AjustesGenerales = AjustesGenerales(),
)

/** Ajustes guardados con DataStore (Preferences) en ~/.config/VozClara/ajustes.preferences_pb. */
class RepositorioAjustesEscritorio(archivo: File, ambito: CoroutineScope) {
    private val almacen: DataStore<Preferences> = PreferenceDataStoreFactory.createWithPath(scope = ambito) {
        archivo.parentFile?.mkdirs(); archivo.toOkioPath()
    }

    val ajustes: Flow<AjustesEscritorio> = almacen.data.map { p ->
        AjustesEscritorio(
            modo = p[MODO]?.let { n -> ModoUso.entries.firstOrNull { it.name == n } } ?: ModoUso.SIMPLE,
            tema = p[TEMA]?.let { n -> TemaApp.entries.firstOrNull { it.name == n } } ?: TemaApp.SISTEMA,
            apariencia = apariencia(p),
            bienvenidaVista = p[BIENVENIDA] ?: false,
            audioActivoId = p[AUDIO_ACTIVO],
            grabacion = p[GRABACION]?.let { runCatching { json.decodeFromString(AjustesGrabacionEscritorio.serializer(), it) }.getOrNull() }
                ?: AjustesGrabacionEscritorio(),
            generales = p[GENERALES]?.let { runCatching { json.decodeFromString(AjustesGenerales.serializer(), it) }.getOrNull() }
                ?: AjustesGenerales(),
        )
    }

    suspend fun cambiarAudioActivo(id: Long?) { almacen.edit { if (id == null) it.remove(AUDIO_ACTIVO) else it[AUDIO_ACTIVO] = id } }

    /** Cambios atómicos de bloques guardados como JSON (como en Android). */
    suspend fun cambiarGrabacion(cambio: (AjustesGrabacionEscritorio) -> AjustesGrabacionEscritorio) {
        almacen.edit {
            val actual = it[GRABACION]?.let { t -> runCatching { json.decodeFromString(AjustesGrabacionEscritorio.serializer(), t) }.getOrNull() }
                ?: AjustesGrabacionEscritorio()
            it[GRABACION] = json.encodeToString(AjustesGrabacionEscritorio.serializer(), cambio(actual))
        }
    }

    suspend fun cambiarGenerales(cambio: (AjustesGenerales) -> AjustesGenerales) {
        almacen.edit {
            val actual = it[GENERALES]?.let { t -> runCatching { json.decodeFromString(AjustesGenerales.serializer(), t) }.getOrNull() }
                ?: AjustesGenerales()
            it[GENERALES] = json.encodeToString(AjustesGenerales.serializer(), cambio(actual))
        }
    }

    private fun apariencia(p: Preferences) = AjustesApariencia(
        acento = p[ACENTO] ?: 0,
        escalaTexto = p[ESCALA] ?: 1f,
        compacta = p[COMPACTA] ?: false,
        reducirAnimaciones = p[REDUCIR_ANIMACIONES] ?: false,
        altoContraste = p[ALTO_CONTRASTE] ?: false,
    )

    suspend fun cambiarModo(m: ModoUso) { almacen.edit { it[MODO] = m.name } }
    suspend fun cambiarTema(t: TemaApp) { almacen.edit { it[TEMA] = t.name } }
    /** Cambio atómico: [cambio] se aplica sobre lo guardado (dos cambios seguidos no se pisan). */
    suspend fun cambiarApariencia(cambio: (AjustesApariencia) -> AjustesApariencia) {
        almacen.edit {
            val a = cambio(apariencia(it))
            it[ACENTO] = a.acento; it[ESCALA] = a.escalaTexto; it[COMPACTA] = a.compacta
            it[REDUCIR_ANIMACIONES] = a.reducirAnimaciones; it[ALTO_CONTRASTE] = a.altoContraste
        }
    }
    suspend fun marcarBienvenidaVista() { almacen.edit { it[BIENVENIDA] = true } }

    private companion object {
        val MODO = stringPreferencesKey("modo")
        val TEMA = stringPreferencesKey("tema")
        val ACENTO = intPreferencesKey("acento")
        val ESCALA = floatPreferencesKey("escala_texto")
        val COMPACTA = booleanPreferencesKey("compacta")
        val REDUCIR_ANIMACIONES = booleanPreferencesKey("reducir_animaciones")
        val ALTO_CONTRASTE = booleanPreferencesKey("alto_contraste")
        val BIENVENIDA = booleanPreferencesKey("bienvenida_vista")
        val AUDIO_ACTIVO = longPreferencesKey("audio_activo")
        val GRABACION = stringPreferencesKey("grabacion")
        val GENERALES = stringPreferencesKey("generales")
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    }
}
