package com.vozclara.app.trabajos

import android.content.Context
import com.vozclara.app.R
import com.vozclara.app.motores.nube.CambioProveedor
import com.vozclara.app.motores.nube.ErrorNube
import com.vozclara.app.motores.nube.TipoErrorNube

/** Mensajes en español de los fallos y cambios de proveedor de nube (compartidos por los trabajos). */
object MensajesNube {
    fun mensaje(c: Context, e: ErrorNube): String {
        val nombre = e.proveedor?.nombre ?: c.getString(R.string.nube_el_servicio)
        return when (e.tipo) {
            TipoErrorNube.CLAVE -> c.getString(R.string.nube_error_clave, nombre)
            TipoErrorNube.CUPO -> c.getString(R.string.nube_error_cupo)
            TipoErrorNube.CREDITO -> c.getString(R.string.nube_error_credito, nombre)
            TipoErrorNube.RED -> c.getString(R.string.nube_error_red)
            TipoErrorNube.SERVIDOR -> c.getString(R.string.nube_error_servidor, nombre)
            TipoErrorNube.GRANDE -> c.getString(R.string.nube_error_grande, nombre)
            TipoErrorNube.LIMITE -> c.getString(R.string.nube_error_limite)
            TipoErrorNube.SOLO_LOCAL -> c.getString(R.string.nube_error_solo_local)
            TipoErrorNube.PETICION, TipoErrorNube.RESPUESTA ->
                c.getString(R.string.nube_error_peticion, nombre, e.codigo.takeIf { it > 0 }?.toString() ?: "—")
        }
    }

    /** «Groq ha agotado el cupo de hoy; uso Mistral». */
    fun cambio(c: Context, k: CambioProveedor, hayLocal: Boolean = true): String {
        val motivo = when (k.motivo) {
            TipoErrorNube.CUPO -> c.getString(R.string.nube_motivo_cupo, k.de.nombre)
            TipoErrorNube.CREDITO -> c.getString(R.string.nube_motivo_credito, k.de.nombre)
            TipoErrorNube.CLAVE -> c.getString(R.string.nube_motivo_clave, k.de.nombre)
            TipoErrorNube.LIMITE -> c.getString(R.string.nube_motivo_limite, k.de.nombre)
            else -> c.getString(R.string.nube_motivo_fallo, k.de.nombre)
        }
        val siguiente = k.a?.nombre?.let { c.getString(R.string.nube_cambio_a, it) }
            ?: if (hayLocal) c.getString(R.string.nube_cambio_local) else return motivo
        return "$motivo; $siguiente"
    }
}
