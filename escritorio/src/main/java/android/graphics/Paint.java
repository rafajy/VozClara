package android.graphics;

import android.graphics.pdf.PdfDocument;

/** Sustituto de escritorio de Paint para texto en PDF: tamaño, negrita, color y medida del ancho. */
public class Paint {
    public static final int ANTI_ALIAS_FLAG = 1;
    private float tamano = 12f;
    private Typeface tipo = Typeface.DEFAULT;
    private int color = Color.BLACK;
    public Paint() {}
    public Paint(int flags) {}
    public float getTextSize() { return tamano; }
    public void setTextSize(float t) { tamano = t; }
    public Typeface getTypeface() { return tipo; }
    public Typeface setTypeface(Typeface t) { tipo = t == null ? Typeface.DEFAULT : t; return tipo; }
    public int getColor() { return color; }
    public void setColor(int c) { color = c; }
    public float measureText(String texto) { return PdfDocument.Fuentes.ancho(texto, tipo.isBold(), tamano); }
}
