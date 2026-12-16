package com.vozclara.app

import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Article
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Subtitles
import androidx.compose.material.icons.outlined.Summarize
import androidx.compose.material.icons.automirrored.rounded.Article
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.Summarize
import androidx.compose.ui.graphics.vector.ImageVector
import kotlinx.serialization.Serializable

// Rutas de navegación con tipos (Navigation Compose + kotlinx.serialization).
@Serializable object RutaInicio
@Serializable object RutaCaptura
@Serializable object RutaTratamiento
@Serializable object RutaTranscripcion
@Serializable object RutaTexto
@Serializable object RutaResumen
@Serializable object RutaGestion
@Serializable object RutaAjustes
@Serializable data class RutaAjustesSeccion(val seccion: String)
@Serializable object RutaBusqueda
@Serializable object RutaChat
@Serializable object RutaTrabajos
@Serializable object RutaPapelera

/** Los 6 destinos de la barra inferior y de la cuadrícula de Inicio (docs/03_DISENO_UI.md). */
enum class Destino(
    val ruta: Any,
    @StringRes val etiqueta: Int,
    @StringRes val titulo: Int,
    @StringRes val subtitulo: Int,
    val iconoSeleccionado: ImageVector,
    val icono: ImageVector,
) {
    GRABAR(RutaCaptura, R.string.destino_grabar, R.string.titulo_grabar, R.string.inicio_sub_grabar, Icons.Rounded.Mic, Icons.Outlined.Mic),
    TRATAR(RutaTratamiento, R.string.destino_tratar, R.string.titulo_tratar, R.string.inicio_sub_tratar, Icons.Rounded.GraphicEq, Icons.Outlined.GraphicEq),
    TRANSCRIBIR(RutaTranscripcion, R.string.destino_transcribir, R.string.titulo_transcribir, R.string.inicio_sub_transcribir, Icons.Rounded.Subtitles, Icons.Outlined.Subtitles),
    TEXTO(RutaTexto, R.string.destino_texto, R.string.titulo_texto, R.string.inicio_sub_texto, Icons.AutoMirrored.Rounded.Article, Icons.AutoMirrored.Outlined.Article),
    RESUMIR(RutaResumen, R.string.destino_resumir, R.string.titulo_resumir, R.string.inicio_sub_resumir, Icons.Rounded.Summarize, Icons.Outlined.Summarize),
    GESTION(RutaGestion, R.string.destino_gestion, R.string.titulo_gestion, R.string.inicio_sub_gestion, Icons.Rounded.LibraryMusic, Icons.Outlined.LibraryMusic),
}
