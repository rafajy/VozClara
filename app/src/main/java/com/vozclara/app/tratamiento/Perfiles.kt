package com.vozclara.app.tratamiento

import android.content.Context
import androidx.annotation.StringRes
import com.vozclara.app.R
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/** Un paso de un perfil: herramienta (nombre de [Herramienta]) y sus valores. */
@Serializable
data class PasoPerfil(val herramienta: String, val valores: List<Float>, val detalle: String = "")

/** Perfil de tratamiento: cadena de herramientas que se aplica de una vez como un grupo (E §4 › Perfiles). */
@Serializable
data class Perfil(
    val id: String,
    /** Nombre del perfil propio (en los predefinidos se usa [nombreRes]). */
    val nombre: String = "",
    val pasos: List<PasoPerfil>,
    @kotlinx.serialization.Transient @StringRes val nombreRes: Int = 0,
    @kotlinx.serialization.Transient @StringRes val descripcionRes: Int = 0,
) {
    val predefinido: Boolean get() = nombreRes != 0

    /** Pasos con herramienta conocida y valores completos (los de otra versión de la app se ignoran o completan). */
    fun operaciones(): List<Pair<Herramienta, FloatArray>> = pasos.mapNotNull { p ->
        Herramienta.de(p.herramienta)?.let { h -> h to Herramienta.completar(h, p.valores.toFloatArray()) }
    }
}

/** Archivo de exportación de perfiles («Exportar» / «Importar»). */
@Serializable
data class ArchivoPerfiles(val formato: String = FORMATO, val version: Int = 1, val perfiles: List<Perfil>) {
    companion object { const val FORMATO = "vozclara-perfiles" }
}

object PerfilesPredefinidos {
    private fun p(h: Herramienta, nivel: Int) = PasoPerfil(h.name, h.niveles[nivel].valores.toList())
    private fun v(h: Herramienta, vararg valores: Float) = PasoPerfil(h.name, valores.toList())
    private val normalizar = p(Herramienta.NORMALIZAR, 0)

    val todos: List<Perfil> = listOf(
        Perfil("entrevista", pasos = listOf(p(Herramienta.PASO_ALTO, 0), p(Herramienta.VOZ_IA, 0), p(Herramienta.COMPRESOR, 0), normalizar),
            nombreRes = R.string.perfil_entrevista, descripcionRes = R.string.perfil_entrevista_d),
        Perfil("reunion", pasos = listOf(p(Herramienta.PASO_ALTO, 1), p(Herramienta.VOZ_IA, 1), p(Herramienta.REVERB, 0), p(Herramienta.REALCE, 1),
            p(Herramienta.COMPRESOR, 1), normalizar), nombreRes = R.string.perfil_reunion, descripcionRes = R.string.perfil_reunion_d),
        Perfil("clase", pasos = listOf(p(Herramienta.PASO_ALTO, 1), p(Herramienta.VOZ_IA, 1), p(Herramienta.REVERB, 1), p(Herramienta.REALCE, 1),
            p(Herramienta.COMPRESOR, 1), normalizar), nombreRes = R.string.perfil_clase, descripcionRes = R.string.perfil_clase_d),
        Perfil("llamada", pasos = listOf(p(Herramienta.PASO_ALTO, 1), p(Herramienta.VOZ_IA, 0), p(Herramienta.REALCE, 2), p(Herramienta.COMPRESOR, 1), normalizar),
            nombreRes = R.string.perfil_llamada, descripcionRes = R.string.perfil_llamada_d),
        Perfil("exterior", pasos = listOf(p(Herramienta.PASO_ALTO, 2), p(Herramienta.VOZ_IA, 2), p(Herramienta.DEESSER, 0), p(Herramienta.COMPRESOR, 0), normalizar),
            nombreRes = R.string.perfil_exterior, descripcionRes = R.string.perfil_exterior_d),
        Perfil("podcast", pasos = listOf(p(Herramienta.PASO_ALTO, 0), p(Herramienta.VOZ_IA, 0), p(Herramienta.DEESSER, 1), p(Herramienta.COMPRESOR, 1),
            p(Herramienta.REALCE, 0), normalizar), nombreRes = R.string.perfil_podcast, descripcionRes = R.string.perfil_podcast_d),
        Perfil("lejana", pasos = listOf(p(Herramienta.PASO_ALTO, 1), p(Herramienta.VOZ_IA, 1), p(Herramienta.REALCE, 2), p(Herramienta.COMPRESOR, 2), normalizar),
            nombreRes = R.string.perfil_lejana, descripcionRes = R.string.perfil_lejana_d),
        Perfil("antigua", pasos = listOf(p(Herramienta.CLICS, 1), v(Herramienta.ZUMBIDO, 0f, 4f, 30f), p(Herramienta.PASO_ALTO, 1), p(Herramienta.PASO_BAJO, 1),
            p(Herramienta.RUIDO, 1), normalizar), nombreRes = R.string.perfil_antigua, descripcionRes = R.string.perfil_antigua_d),
    )

    fun de(id: String): Perfil? = todos.firstOrNull { it.id == id }
}

/** Perfiles propios del usuario, en `files/perfiles.json`. */
@Singleton
class AlmacenPerfiles @Inject constructor(@ApplicationContext private val contexto: Context) {
    private val archivo: File get() = File(contexto.filesDir, "perfiles.json")
    private val cerrojo = Mutex()
    private val _propios = MutableStateFlow<List<Perfil>?>(null)

    /** Se lee del disco la primera vez que se pide (fuera del hilo principal). */
    suspend fun propios(): StateFlow<List<Perfil>?> {
        if (_propios.value == null) cerrojo.withLock { if (_propios.value == null) _propios.value = withContext(Dispatchers.IO) { leer() } }
        return _propios.asStateFlow()
    }

    private fun leer(): List<Perfil> = runCatching { decodificar(archivo.readText()) }.getOrDefault(emptyList())

    private suspend fun guardar(cambio: (List<Perfil>) -> List<Perfil>) = cerrojo.withLock {
        val actual = _propios.value ?: withContext(Dispatchers.IO) { leer() }
        val nuevo = cambio(actual)
        withContext(Dispatchers.IO) {
            val tmp = File(archivo.parentFile, "perfiles.json.tmp")
            tmp.writeText(codificar(nuevo))
            if (!tmp.renameTo(archivo)) { tmp.copyTo(archivo, overwrite = true); tmp.delete() }
        }
        _propios.value = nuevo
    }

    suspend fun anadir(nombre: String, pasos: List<PasoPerfil>): Perfil {
        val p = Perfil(id = "propio-" + UUID.randomUUID().toString().take(8), nombre = nombre.trim().take(60), pasos = pasos)
        guardar { it + p }
        return p
    }

    suspend fun renombrar(id: String, nombre: String) = guardar { l -> l.map { if (it.id == id) it.copy(nombre = nombre.trim().take(60)) else it } }
    suspend fun borrar(id: String) = guardar { l -> l.filterNot { it.id == id } }

    /** Añade los perfiles de un archivo exportado (con id nuevo). Devuelve cuántos. */
    suspend fun importar(texto: String, nombrePorDefecto: String): Int {
        val nuevos = decodificar(texto).filter { it.operaciones().isNotEmpty() }
            .map { it.copy(id = "propio-" + UUID.randomUUID().toString().take(8), nombre = it.nombre.ifBlank { nombrePorDefecto }.take(60)) }
        if (nuevos.isNotEmpty()) guardar { it + nuevos }
        return nuevos.size
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true; prettyPrint = true; encodeDefaults = true }

        fun codificar(perfiles: List<Perfil>): String = json.encodeToString(ArchivoPerfiles.serializer(), ArchivoPerfiles(perfiles = perfiles))

        /** Lee un archivo de perfiles; lanza si no lo es. */
        fun decodificar(texto: String): List<Perfil> {
            val a = json.decodeFromString(ArchivoPerfiles.serializer(), texto)
            require(a.formato == ArchivoPerfiles.FORMATO)
            return a.perfiles
        }
    }
}
