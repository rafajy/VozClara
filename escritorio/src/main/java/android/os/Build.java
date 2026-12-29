package android.os;

/**
 * Sustituto de escritorio de Build. SDK_INT es el de la última versión de Android que conoce el código compartido, para
 * que tome las ramas modernas (las API que llama ahí tienen su sustituto de escritorio o no se usan en el PC).
 */
public final class Build {
    private Build() {}
    public static final String MANUFACTURER = System.getProperty("os.name", "Linux");
    public static final String MODEL = "PC " + System.getProperty("os.arch", "x86_64");
    public static final String BRAND = "Linux";
    public static final String DEVICE = "pc";
    public static final String[] SUPPORTED_ABIS = new String[] {"x86_64"};
    public static final class VERSION {
        public static final int SDK_INT = 36;
        public static final String RELEASE = System.getProperty("os.version", "");
    }
    public static final class VERSION_CODES {
        public static final int Q = 29, R = 30, S = 31, S_V2 = 32, TIRAMISU = 33, UPSIDE_DOWN_CAKE = 34, VANILLA_ICE_CREAM = 35, BAKLAVA = 36;
    }
}
