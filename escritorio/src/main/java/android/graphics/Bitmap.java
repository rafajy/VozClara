package android.graphics;

/** Sustituto de escritorio de Bitmap (solo píxeles ARGB en memoria; Compose lo pinta con asImageBitmap()). */
public final class Bitmap {
    public enum Config { ARGB_8888, RGB_565, ALPHA_8 }
    private final int[] pixeles; private final int ancho, alto;
    private Bitmap(int[] pixeles, int ancho, int alto) { this.pixeles = pixeles; this.ancho = ancho; this.alto = alto; }
    public static Bitmap createBitmap(int[] colores, int ancho, int alto, Config c) { return new Bitmap(colores.clone(), ancho, alto); }
    public static Bitmap createBitmap(int ancho, int alto, Config c) { return new Bitmap(new int[ancho * alto], ancho, alto); }
    public int getWidth() { return ancho; }
    public int getHeight() { return alto; }
    public int[] pixeles() { return pixeles; }
    public void setPixel(int x, int y, int color) { pixeles[y * ancho + x] = color; }
    public int getPixel(int x, int y) { return pixeles[y * ancho + x]; }
    public void recycle() {}
}
