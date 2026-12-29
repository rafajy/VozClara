package android.net;

import java.net.NetworkInterface;
import java.util.Collections;

/**
 * Sustituto de escritorio: hay red si alguna interfaz que no es la local está activa y tiene dirección (Ethernet,
 * Wi‑Fi, VPN…). No distingue redes de pago por uso (en el PC no se oculta el ajuste «solo con Wi‑Fi»: está oculto).
 */
public final class ConnectivityManager {
    public ConnectivityManager() {}

    public Network getActiveNetwork() {
        try {
            for (NetworkInterface i : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (i.isUp() && !i.isLoopback() && i.getInetAddresses().hasMoreElements()) return new Network();
            }
        } catch (Exception e) { return new Network(); }
        return null;
    }

    public NetworkCapabilities getNetworkCapabilities(Network n) { return n == null ? null : new NetworkCapabilities(); }

    public boolean isActiveNetworkMetered() { return false; }
}
