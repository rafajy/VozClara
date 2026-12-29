package com.vozclara.escritorio.datos

import android.content.Context
import com.vozclara.app.datos.archivos.ArchivosAudio
import java.io.File

/**
 * En el PC los archivos de audio los gestiona la misma clase que en Android (ArchivosAudio, compartida), con la carpeta
 * de datos de Linux como `files/`: `audios/<id>/original.<ext>`, `onda_original.bin`… y rutas relativas en la base de datos.
 */
typealias ArchivosEscritorio = ArchivosAudio

/** ArchivosAudio sobre [raiz] (pruebas: una carpeta temporal). */
fun ArchivosEscritorio(raiz: File = Carpetas.datos): ArchivosAudio = ArchivosAudio(Context(raiz, Carpetas.cache))
