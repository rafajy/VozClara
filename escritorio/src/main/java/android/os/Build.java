package android.os;

/**
 * Sustituto de escritorio de Build. SDK_INT es el de la última versión de Android que conoce el código compartido, para
 * que tome las ramas modernas (las API que llama ahí tienen su sustituto de escritorio o no se usan en el PC).
 */
public final class Build {
    private Build() {}
    /** Fabricante y modelo del equipo (DMI de Linux), o «Linux PC». */
    public static final String MANUFACTURER = leer("/sys/class/dmi/id/sys_vendor", "Linux");
    public static final String MODEL = leer("/sys/class/dmi/id/product_name", "PC " + System.getProperty("os.arch", "x86_64"));
    private static String leer(String ruta, String porDefecto) {
        try { String t = new String(java.nio.file.Files.readAllBytes(java.nio.file.Paths.get(ruta))).trim(); return t.isEmpty() ? porDefecto : t; }
        catch (Exception e) { return porDefecto; }
    }
    /** Nombre del sistema (os-release: «MX Linux 25.3…»). */
    static String sistema() {
        try {
            for (String l : java.nio.file.Files.readAllLines(java.nio.file.Paths.get("/etc/os-release")))
                if (l.startsWith("PRETTY_NAME=")) return l.substring(12).replace("\"", "") + " · Linux " + System.getProperty("os.version", "");
        } catch (Exception e) { }
        return "Linux " + System.getProperty("os.version", "");
    }
    public static final String BRAND = "Linux";
    public static final String DEVICE = "pc";
    public static final String[] SUPPORTED_ABIS = new String[] {"x86_64"};
    public static final class VERSION {
        public static final int SDK_INT = 36;
        public static final String RELEASE = sistema();
    }
    public static final class VERSION_CODES {
        public static final int Q = 29, R = 30, S = 31, S_V2 = 32, TIRAMISU = 33, UPSIDE_DOWN_CAKE = 34, VANILLA_ICE_CREAM = 35, BAKLAVA = 36;
    }
}
