package com.vozclara.escritorio.ui

import androidx.compose.runtime.Composable
import com.vozclara.app.comun.TemaApp
import com.vozclara.app.comun.tema.TemaVozClara
import com.vozclara.app.datos.ajustes.AjustesApariencia

/**
 * El tema de la app Android (compartido). Con [colorDinamico], los colores salen del acento del escritorio (KDE), como
 * Material You en el móvil; si no, la paleta de VozClara o el acento elegido en Ajustes › Apariencia.
 */
@Composable
fun TemaEscritorio(tema: TemaApp, apariencia: AjustesApariencia, colorDinamico: Boolean = false, contenido: @Composable () -> Unit) =
    TemaVozClara(tema = tema, colorDinamico = colorDinamico, apariencia = apariencia, contenido = contenido)
