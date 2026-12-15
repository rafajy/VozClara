package com.vozclara.app.datos.ajustes

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.vozclara.app.comun.ModoUso
import com.vozclara.app.comun.TemaApp
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.almacenAjustes: DataStore<Preferences> by preferencesDataStore(name = "ajustes")

/** Ajustes persistentes de la app. */
data class Ajustes(
    val modoUso: ModoUso = ModoUso.SIMPLE,
    val tema: TemaApp = TemaApp.SISTEMA,
    val colorDinamico: Boolean = true,
    val bienvenidaVista: Boolean = false,
)

@Singleton
class RepositorioAjustes @Inject constructor(@ApplicationContext contexto: Context) {
    private val almacen = contexto.almacenAjustes

    private object Claves {
        val MODO = stringPreferencesKey("modo_uso")
        val TEMA = stringPreferencesKey("tema")
        val DINAMICO = booleanPreferencesKey("color_dinamico")
        val BIENVENIDA = booleanPreferencesKey("bienvenida_vista")
    }

    val ajustes: Flow<Ajustes> = almacen.data.map { p -> leer(p) }

    suspend fun cambiarModo(modo: ModoUso) = almacen.edit { it[Claves.MODO] = modo.name }
    suspend fun cambiarTema(tema: TemaApp) = almacen.edit { it[Claves.TEMA] = tema.name }
    suspend fun cambiarColorDinamico(activo: Boolean) = almacen.edit { it[Claves.DINAMICO] = activo }
    suspend fun marcarBienvenidaVista() = almacen.edit { it[Claves.BIENVENIDA] = true }

    companion object {
        fun leer(p: Preferences): Ajustes = Ajustes(
            modoUso = enumSeguro(p[Claves.MODO], ModoUso.SIMPLE),
            tema = enumSeguro(p[Claves.TEMA], TemaApp.SISTEMA),
            colorDinamico = p[Claves.DINAMICO] ?: true,
            bienvenidaVista = p[Claves.BIENVENIDA] ?: false,
        )

        inline fun <reified E : Enum<E>> enumSeguro(texto: String?, defecto: E): E =
            enumValues<E>().firstOrNull { it.name == texto } ?: defecto
    }
}
