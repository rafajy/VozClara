package androidx.core.content

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import java.util.concurrent.Executor

/** Sustituto de escritorio de ContextCompat. */
object ContextCompat {
    /** En el PC no hay permisos de Android: todo concedido. */
    @JvmStatic fun checkSelfPermission(contexto: Context, permiso: String): Int = PackageManager.PERMISSION_GRANTED

    /** Los servicios en primer plano de Android no existen en el PC (el trabajo ya corre en el proceso de la app). */
    @JvmStatic fun startForegroundService(contexto: Context, intent: Intent) {}

    @JvmStatic fun getMainExecutor(contexto: Context): Executor = Executor { r -> javax.swing.SwingUtilities.invokeLater(r) }
}

/** Sustituto de escritorio de FileProvider: los archivos se comparten por su ruta. */
object FileProvider {
    @JvmStatic fun getUriForFile(contexto: Context, autoridad: String, archivo: java.io.File): android.net.Uri = android.net.Uri.fromFile(archivo)
}
