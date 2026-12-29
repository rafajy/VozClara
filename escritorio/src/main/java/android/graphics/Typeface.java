package android.graphics;

/** Sustituto de escritorio: solo distingue normal y negrita (el PDF usa la fuente sans del sistema). */
public final class Typeface {
    public static final int NORMAL = 0, BOLD = 1, ITALIC = 2, BOLD_ITALIC = 3;
    public static final Typeface SANS_SERIF = new Typeface(NORMAL), DEFAULT = SANS_SERIF, DEFAULT_BOLD = new Typeface(BOLD);
    final int estilo;
    private Typeface(int estilo) { this.estilo = estilo; }
    public static Typeface create(Typeface familia, int estilo) { return new Typeface(estilo); }
    public boolean isBold() { return (estilo & BOLD) != 0; }
}
