package android.net;

/** Solo para compilar el código compartido (ver ConnectivityManager). */
public final class NetworkCapabilities {
    public static final int NET_CAPABILITY_INTERNET = 12;
    public static final int NET_CAPABILITY_NOT_METERED = 11;
    public static final int TRANSPORT_WIFI = 1;
    public static final int TRANSPORT_CELLULAR = 0;
    private NetworkCapabilities() {}
    public boolean hasCapability(int c) { return true; }
    public boolean hasTransport(int t) { return false; }
}
