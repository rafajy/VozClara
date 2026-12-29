package androidx.core.net

import android.net.Uri

/** Sustitutos de escritorio de las extensiones de androidx.core.net. */
fun String.toUri(): Uri = Uri.parse(this)
fun java.io.File.toUri(): Uri = Uri.fromFile(this)
fun Uri.toFile(): java.io.File = archivo() ?: throw IllegalArgumentException("No es file:// : $this")
