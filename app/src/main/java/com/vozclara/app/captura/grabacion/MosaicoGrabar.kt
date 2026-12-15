package com.vozclara.app.captura.grabacion

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.vozclara.app.MainActivity
import com.vozclara.app.R
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/**
 * Mosaico de ajustes rápidos «Grabar». Sin grabación: abre VozClara y empieza a grabar (Android exige que el
 * servicio de micrófono se inicie con la app visible). Grabando: para y guarda la grabación.
 */
@AndroidEntryPoint
class MosaicoGrabar : TileService() {
    @Inject lateinit var control: ControlGrabacion

    override fun onStartListening() {
        super.onStartListening()
        val t = qsTile ?: return
        val activa = control.activa
        t.state = if (activa) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        t.label = getString(if (activa) R.string.mosaico_parar else R.string.mosaico_grabar)
        t.subtitle = if (activa) getString(R.string.notif_grabando) else null
        t.updateTile()
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    override fun onClick() {
        super.onClick()
        if (control.activa) {
            ServicioGrabacion.enviar(this, ServicioGrabacion.ACCION_PARAR)
            return
        }
        val intent = Intent(this, MainActivity::class.java)
            .setAction(MainActivity.ACCION_GRABAR)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }
}
