package com.vozclara.app.datos.ajustes

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.vozclara.app.captura.AjustesGrabacion
import com.vozclara.app.comun.ModoUso
import com.vozclara.app.comun.TemaApp
import com.vozclara.app.motores.asr.AjustesTranscripcion
import com.vozclara.app.motores.nube.AjustesNube
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

private val Context.almacenAjustes: DataStore<Preferences> by preferencesDataStore(name = "ajustes")

/** Ajustes persistentes de la app. */
data class Ajustes(
    val modoUso: ModoUso = ModoUso.SIMPLE,
    val tema: TemaApp = TemaApp.SISTEMA,
    val colorDinamico: Boolean = true,
    val bienvenidaVista: Boolean = false,
    /** Fase 15: el tutorial se vio o se descartó (deja de ofrecerse en Inicio). */
    val tutorialVisto: Boolean = false,
    val grabacion: AjustesGrabacion = AjustesGrabacion(),
    /** Audio sobre el que trabajan Tratar, Transcribir, Texto y Resumir (§0.2). */
    val audioActivoId: Long? = null,
    /** Laboratorio (solo depuración): «Simular grabación desde archivo». */
    val simulacionActiva: Boolean = false,
    val simulacionUri: String? = null,
    /** Laboratorio: «Aislar voz» experimental en Tratar (no hay modelo de separación voz/fondo; fase 11). */
    val labAislarVoz: Boolean = false,
    /** Días que se conservan los audios en la papelera antes de borrarse solos. */
    val diasPapelera: Int = DIAS_PAPELERA_DEFECTO,
    /** Orden de la lista de Gestión (nombre de `gestion.Orden`). */
    val ordenGestion: String = "",
    /** Opciones de Transcribir y modelo de voz predeterminado. */
    val transcripcion: AjustesTranscripcion = AjustesTranscripcion(),
    /** Proveedores de nube, «Solo servicios gratuitos» y modo solo local (las claves van cifradas aparte). */
    val nube: AjustesNube = AjustesNube(),
    /** Opciones de Resumir (fase 12). */
    val resumen: com.vozclara.app.resumen.AjustesResumen = com.vozclara.app.resumen.AjustesResumen(),
    /** Fase 14: el resto de secciones de Ajustes. */
    val apariencia: AjustesApariencia = AjustesApariencia(),
    val proceso: AjustesProceso = AjustesProceso(),
    val rendimiento: AjustesRendimiento = AjustesRendimiento(),
    val generales: AjustesGenerales = AjustesGenerales(),
    val privacidad: AjustesPrivacidad = AjustesPrivacidad(),
    val copia: AjustesCopia = AjustesCopia(),
    /** Historial de la prueba de rendimiento de voz (las más recientes primero). */
    val mediciones: List<MedicionVoz> = emptyList(),
) {
    companion object {
        const val DIAS_PAPELERA_DEFECTO = 30
        val DIAS_PAPELERA_OPCIONES = listOf(7, 30, 90)
    }
}

@Singleton
class RepositorioAjustes @Inject constructor(@ApplicationContext contexto: Context) {
    private val almacen = contexto.almacenAjustes

    private object Claves {
        val MODO = stringPreferencesKey("modo_uso")
        val TEMA = stringPreferencesKey("tema")
        val DINAMICO = booleanPreferencesKey("color_dinamico")
        val BIENVENIDA = booleanPreferencesKey("bienvenida_vista")
        val TUTORIAL = booleanPreferencesKey("tutorial_visto")
        val GRABACION = stringPreferencesKey("grabacion")
        val AUDIO_ACTIVO = longPreferencesKey("audio_activo")
        val SIMULACION = booleanPreferencesKey("lab_simulacion")
        val SIMULACION_URI = stringPreferencesKey("lab_simulacion_uri")
        val AISLAR_VOZ = booleanPreferencesKey("lab_aislar_voz")
        val DIAS_PAPELERA = androidx.datastore.preferences.core.intPreferencesKey("dias_papelera")
        val ORDEN_GESTION = stringPreferencesKey("orden_gestion")
        val TRANSCRIPCION = stringPreferencesKey("transcripcion")
        val NUBE = stringPreferencesKey("nube")
        val RESUMEN = stringPreferencesKey("resumen")
        val APARIENCIA = stringPreferencesKey("apariencia")
        val PROCESO = stringPreferencesKey("proceso")
        val RENDIMIENTO = stringPreferencesKey("rendimiento")
        val GENERALES = stringPreferencesKey("generales")
        val PRIVACIDAD = stringPreferencesKey("privacidad")
        val COPIA = stringPreferencesKey("copia")
        val MEDICIONES = stringPreferencesKey("mediciones")
    }

    val ajustes: Flow<Ajustes> = almacen.data.map { p -> leer(p) }

    suspend fun cambiarModo(modo: ModoUso) = almacen.edit { it[Claves.MODO] = modo.name }
    suspend fun cambiarTema(tema: TemaApp) = almacen.edit { it[Claves.TEMA] = tema.name }
    suspend fun cambiarColorDinamico(activo: Boolean) = almacen.edit { it[Claves.DINAMICO] = activo }
    suspend fun marcarBienvenidaVista() = almacen.edit { it[Claves.BIENVENIDA] = true }
    suspend fun marcarTutorialVisto() = almacen.edit { it[Claves.TUTORIAL] = true }
    suspend fun cambiarGrabacion(cambio: (AjustesGrabacion) -> AjustesGrabacion) = almacen.edit {
        it[Claves.GRABACION] = json.encodeToString(AjustesGrabacion.serializer(), cambio(leerGrabacion(it[Claves.GRABACION])))
    }
    suspend fun cambiarAudioActivo(id: Long?) = almacen.edit { if (id == null) it.remove(Claves.AUDIO_ACTIVO) else it[Claves.AUDIO_ACTIVO] = id }
    suspend fun cambiarSimulacion(activa: Boolean, uri: String?) = almacen.edit {
        it[Claves.SIMULACION] = activa
        if (uri == null) it.remove(Claves.SIMULACION_URI) else it[Claves.SIMULACION_URI] = uri
    }

    suspend fun cambiarAislarVoz(activa: Boolean) = almacen.edit { it[Claves.AISLAR_VOZ] = activa }

    suspend fun cambiarDiasPapelera(dias: Int) = almacen.edit { it[Claves.DIAS_PAPELERA] = dias }
    suspend fun cambiarOrdenGestion(orden: String) = almacen.edit { it[Claves.ORDEN_GESTION] = orden }
    suspend fun cambiarTranscripcion(cambio: (AjustesTranscripcion) -> AjustesTranscripcion) = almacen.edit {
        it[Claves.TRANSCRIPCION] = json.encodeToString(AjustesTranscripcion.serializer(), cambio(leerTranscripcion(it[Claves.TRANSCRIPCION])))
    }

    suspend fun cambiarResumen(cambio: (com.vozclara.app.resumen.AjustesResumen) -> com.vozclara.app.resumen.AjustesResumen) = almacen.edit {
        it[Claves.RESUMEN] = json.encodeToString(com.vozclara.app.resumen.AjustesResumen.serializer(), cambio(leerResumen(it[Claves.RESUMEN])))
    }

    suspend fun cambiarNube(cambio: (AjustesNube) -> AjustesNube) = almacen.edit {
        it[Claves.NUBE] = json.encodeToString(AjustesNube.serializer(), cambio(leerNube(it[Claves.NUBE])))
    }

    suspend fun cambiarApariencia(c: (AjustesApariencia) -> AjustesApariencia) = editarJson(Claves.APARIENCIA, AjustesApariencia.serializer(), AjustesApariencia(), c)
    suspend fun cambiarProceso(c: (AjustesProceso) -> AjustesProceso) = editarJson(Claves.PROCESO, AjustesProceso.serializer(), AjustesProceso(), c)
    suspend fun cambiarRendimiento(c: (AjustesRendimiento) -> AjustesRendimiento) = editarJson(Claves.RENDIMIENTO, AjustesRendimiento.serializer(), AjustesRendimiento(), c)
    suspend fun cambiarGenerales(c: (AjustesGenerales) -> AjustesGenerales) = editarJson(Claves.GENERALES, AjustesGenerales.serializer(), AjustesGenerales(), c)
    suspend fun cambiarPrivacidad(c: (AjustesPrivacidad) -> AjustesPrivacidad) = editarJson(Claves.PRIVACIDAD, AjustesPrivacidad.serializer(), AjustesPrivacidad(), c)
    suspend fun cambiarCopia(c: (AjustesCopia) -> AjustesCopia) = editarJson(Claves.COPIA, AjustesCopia.serializer(), AjustesCopia(), c)
    suspend fun cambiarMediciones(c: (List<MedicionVoz>) -> List<MedicionVoz>) =
        editarJson(Claves.MEDICIONES, ListSerializer(MedicionVoz.serializer()), emptyList(), c)

    private suspend fun <T> editarJson(clave: Preferences.Key<String>, s: KSerializer<T>, defecto: T, cambio: (T) -> T) = almacen.edit {
        it[clave] = json.encodeToString(s, cambio(leerJson(it[clave], s, defecto)))
    }

    companion object {
        fun leer(p: Preferences): Ajustes = Ajustes(
            modoUso = enumSeguro(p[Claves.MODO], ModoUso.SIMPLE),
            tema = enumSeguro(p[Claves.TEMA], TemaApp.SISTEMA),
            colorDinamico = p[Claves.DINAMICO] ?: true,
            bienvenidaVista = p[Claves.BIENVENIDA] ?: false,
            tutorialVisto = p[Claves.TUTORIAL] ?: false,
            grabacion = leerGrabacion(p[Claves.GRABACION]),
            audioActivoId = p[Claves.AUDIO_ACTIVO],
            simulacionActiva = p[Claves.SIMULACION] ?: false,
            simulacionUri = p[Claves.SIMULACION_URI],
            labAislarVoz = p[Claves.AISLAR_VOZ] ?: false,
            diasPapelera = p[Claves.DIAS_PAPELERA]?.takeIf { it > 0 } ?: Ajustes.DIAS_PAPELERA_DEFECTO,
            ordenGestion = p[Claves.ORDEN_GESTION].orEmpty(),
            transcripcion = leerTranscripcion(p[Claves.TRANSCRIPCION]),
            nube = leerNube(p[Claves.NUBE]),
            resumen = leerResumen(p[Claves.RESUMEN]),
            apariencia = leerJson(p[Claves.APARIENCIA], AjustesApariencia.serializer(), AjustesApariencia()),
            proceso = leerJson(p[Claves.PROCESO], AjustesProceso.serializer(), AjustesProceso()),
            rendimiento = leerJson(p[Claves.RENDIMIENTO], AjustesRendimiento.serializer(), AjustesRendimiento()),
            generales = leerJson(p[Claves.GENERALES], AjustesGenerales.serializer(), AjustesGenerales()),
            privacidad = leerJson(p[Claves.PRIVACIDAD], AjustesPrivacidad.serializer(), AjustesPrivacidad()),
            copia = leerJson(p[Claves.COPIA], AjustesCopia.serializer(), AjustesCopia()),
            mediciones = leerJson(p[Claves.MEDICIONES], ListSerializer(MedicionVoz.serializer()), emptyList()),
        )

        /** Lee un grupo de ajustes en JSON; si está dañado o es de otra versión, usa [defecto]. */
        fun <T> leerJson(texto: String?, s: KSerializer<T>, defecto: T): T =
            texto?.let { runCatching { json.decodeFromString(s, it) }.getOrNull() } ?: defecto

        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }

        /** Lee las opciones de grabación; si el JSON está dañado o es de otra versión, usa los valores por defecto. */
        fun leerGrabacion(texto: String?): AjustesGrabacion =
            texto?.let { runCatching { json.decodeFromString(AjustesGrabacion.serializer(), it) }.getOrNull() } ?: AjustesGrabacion()

        fun leerTranscripcion(texto: String?): AjustesTranscripcion =
            texto?.let { runCatching { json.decodeFromString(AjustesTranscripcion.serializer(), it) }.getOrNull() } ?: AjustesTranscripcion()

        fun leerResumen(texto: String?): com.vozclara.app.resumen.AjustesResumen =
            texto?.let { runCatching { json.decodeFromString(com.vozclara.app.resumen.AjustesResumen.serializer(), it) }.getOrNull() }
                ?: com.vozclara.app.resumen.AjustesResumen()

        fun leerNube(texto: String?): AjustesNube =
            texto?.let { runCatching { json.decodeFromString(AjustesNube.serializer(), it) }.getOrNull() } ?: AjustesNube()

        inline fun <reified E : Enum<E>> enumSeguro(texto: String?, defecto: E): E =
            enumValues<E>().firstOrNull { it.name == texto } ?: defecto
    }
}
