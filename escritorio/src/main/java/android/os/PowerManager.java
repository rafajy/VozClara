package android.os;

/** Solo para compilar el código compartido (en el PC, Context.getSystemService devuelve null y no se usa). */
public final class PowerManager {
    public static final int THERMAL_STATUS_NONE = 0;
    public static final int THERMAL_STATUS_SEVERE = 3;
    private PowerManager() {}
    public int getCurrentThermalStatus() { return THERMAL_STATUS_NONE; }
    public boolean isInteractive() { return true; }
    public float getThermalHeadroom(int segundos) { return Float.NaN; }
    public boolean isPowerSaveMode() { return false; }
    public boolean isIgnoringBatteryOptimizations(String paquete) { return true; }
}
