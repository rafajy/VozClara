package com.vozclara.app.comun

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities

/** Estado de la red para decidir si se puede usar la nube. */
object Red {
    fun hayRed(contexto: Context): Boolean = runCatching {
        val cm = contexto.getSystemService(ConnectivityManager::class.java) ?: return true
        cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    }.getOrDefault(true)

    /** Red de pago por uso (datos móviles, zona Wi‑Fi compartida…). */
    fun esMedida(contexto: Context): Boolean = runCatching {
        contexto.getSystemService(ConnectivityManager::class.java)?.isActiveNetworkMetered == true
    }.getOrDefault(false)

    /** Hay red apta para la nube, respetando «Usar la nube solo con Wi‑Fi». */
    fun nubeDisponible(contexto: Context, soloWifi: Boolean): Boolean =
        hayRed(contexto) && !(soloWifi && esMedida(contexto))
}
