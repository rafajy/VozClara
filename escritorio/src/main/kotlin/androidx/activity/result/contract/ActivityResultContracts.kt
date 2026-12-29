package androidx.activity.result.contract

import android.net.Uri
import androidx.core.net.toUri
import com.vozclara.escritorio.captura.ImportadorEscritorio
import com.vozclara.escritorio.recursos.Res
import com.vozclara.escritorio.recursos.esc_dialogo_abrir
import com.vozclara.escritorio.recursos.esc_dialogo_carpeta
import com.vozclara.escritorio.recursos.esc_dialogo_guardar
import com.vozclara.escritorio.sistema.SelectorArchivos
import org.jetbrains.compose.resources.getString

/**
 * Sustituto de escritorio de ActivityResultContract: en vez de abrir otra actividad, [resolver] abre el diálogo del
 * escritorio correspondiente (se llama fuera del hilo de la interfaz) y devuelve el resultado.
 */
abstract class ActivityResultContract<I, O> {
    abstract suspend fun resolver(entrada: I): O
}

object ActivityResultContracts {
    /** Extensiones de archivo que aceptan unos tipos MIME (vacío: cualquier archivo). */
    internal fun extensiones(tipos: Array<String>): Set<String> {
        if (tipos.any { it == "*/*" || it == "application/octet-stream" }) return emptySet()
        return buildSet {
            for (t in tipos) when {
                t.startsWith("audio/") || t.startsWith("video/") || t == "application/ogg" -> addAll(ImportadorEscritorio.EXTENSIONES)
                t == "application/json" -> add("json")
                t == "text/plain" -> addAll(listOf("txt", "md"))
                t == "application/zip" || t == "application/x-zip-compressed" -> add("zip")
                else -> android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(t)?.let(::add)
            }
        }
    }

    class OpenDocument : ActivityResultContract<Array<String>, Uri?>() {
        override suspend fun resolver(entrada: Array<String>): Uri? =
            SelectorArchivos.elegirUno(getString(Res.string.esc_dialogo_abrir), extensiones(entrada))?.toUri()
    }

    class OpenMultipleDocuments : ActivityResultContract<Array<String>, List<Uri>>() {
        override suspend fun resolver(entrada: Array<String>): List<Uri> =
            SelectorArchivos.elegirVarios(getString(Res.string.esc_dialogo_abrir), extensiones(entrada)).map { it.toUri() }
    }

    /** Como en Android, se puede heredar para cambiar el tipo en [createIntent] (en el PC solo informa del tipo). */
    open class CreateDocument(private val tipo: String) : ActivityResultContract<String, Uri?>() {
        open fun createIntent(context: android.content.Context, input: String): android.content.Intent =
            android.content.Intent(android.content.Intent.ACTION_CREATE_DOCUMENT).setType(tipo).putExtra(android.content.Intent.EXTRA_TITLE, input)

        override suspend fun resolver(entrada: String): Uri? =
            SelectorArchivos.guardarComo(getString(Res.string.esc_dialogo_guardar), entrada)?.toUri()
    }

    class OpenDocumentTree : ActivityResultContract<Uri?, Uri?>() {
        override suspend fun resolver(entrada: Uri?): Uri? =
            SelectorArchivos.elegirCarpeta(getString(Res.string.esc_dialogo_carpeta), entrada?.archivo() ?: java.io.File(System.getProperty("user.home")))?.toUri()
    }

    /** En el PC no hay permisos que pedir: todos concedidos. */
    class RequestMultiplePermissions : ActivityResultContract<Array<String>, Map<String, Boolean>>() {
        override suspend fun resolver(entrada: Array<String>): Map<String, Boolean> = entrada.associateWith { true }
    }

    class RequestPermission : ActivityResultContract<String, Boolean>() {
        override suspend fun resolver(entrada: String): Boolean = true
    }
}
