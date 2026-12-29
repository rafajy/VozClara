package android.graphics;

/** Sustituto de escritorio: el lienzo de una página de PDF (solo texto). */
public class Canvas {
    public interface Destino { void texto(String texto, float x, float y, Paint pincel); }
    private final Destino destino;
    public Canvas(Destino destino) { this.destino = destino; }
    public void drawText(String texto, float x, float y, Paint pincel) { destino.texto(texto, x, y, pincel); }
}
