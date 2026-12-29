package android.net;

/** Solo para compilar el código compartido: en el PC Context.getSystemService devuelve null y se supone que hay red. */
public final class ConnectivityManager {
    private ConnectivityManager() {}
    public Network getActiveNetwork() { return null; }
    public NetworkCapabilities getNetworkCapabilities(Network n) { return null; }
    public boolean isActiveNetworkMetered() { return false; }
}
