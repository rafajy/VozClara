package android.graphics;

/** Sustituto de escritorio (colores ARGB como enteros). */
public final class Color {
    public static final int BLACK = 0xFF000000, WHITE = 0xFFFFFFFF, TRANSPARENT = 0, GRAY = 0xFF888888;
    private Color() {}
    public static int rgb(int r, int g, int b) { return 0xFF000000 | (r << 16) | (g << 8) | b; }
    public static int argb(int a, int r, int g, int b) { return (a << 24) | (r << 16) | (g << 8) | b; }
    public static int parseColor(String s) { long v = Long.parseLong(s.substring(1), 16); return s.length() == 7 ? (int) (0xFF000000L | v) : (int) v; }
}
