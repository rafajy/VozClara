package com.vozclara.app.comun

import android.content.res.AssetManager

/**
 * Modelos de los assets que abren las bibliotecas nativas (sherpa-onnx). En Android las leen del APK con el
 * AssetManager: [ruta] da null. En el PC (versión de escritorio de este archivo) la biblioteca nativa de Linux no sabe
 * leer los assets: se copian a un archivo y [ruta] da su ruta absoluta.
 */
object AssetsNativos {
    @Suppress("UNUSED_PARAMETER")
    fun ruta(assets: AssetManager, nombre: String): String? = null
}
