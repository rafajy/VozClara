package com.vozclara.app.comun

import android.content.res.AssetManager
import java.io.File

/**
 * Versión de escritorio: la biblioteca de sherpa-onnx para Linux abre los modelos por ruta, no desde los assets. Se
 * copian una vez a la caché de la app (~/.cache/VozClara/assets) y se da su ruta absoluta.
 */
object AssetsNativos {
    fun ruta(assets: AssetManager, nombre: String): String? = synchronized(this) {
        runCatching {
            // La versión de la app va en la ruta: al actualizarla se copian de nuevo (y no se usa un modelo antiguo).
            val destino = File(com.vozclara.escritorio.datos.Carpetas.cache, "assets/${com.vozclara.app.BuildConfig.VERSION_NAME}/$nombre")
            if (!destino.isFile) {
                destino.parentFile.mkdirs()
                val tmp = File(destino.path + ".tmp")
                assets.open(nombre).use { i -> tmp.outputStream().use { o -> i.copyTo(o) } }
                if (!tmp.renameTo(destino)) { tmp.delete(); return@runCatching null }
            }
            destino.absolutePath
        }.getOrNull()
    }
}
