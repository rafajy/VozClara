package android.widget;

import android.content.Context;

/** Sustituto de escritorio de Toast: el texto sale como aviso en la ventana (AccionesEscritorio.avisar). */
public final class Toast {
    public static final int LENGTH_SHORT = 0, LENGTH_LONG = 1;
    private final CharSequence texto;
    private Toast(CharSequence texto) { this.texto = texto; }
    public static Toast makeText(Context c, CharSequence texto, int duracion) { return new Toast(texto); }
    public static Toast makeText(Context c, int recurso, int duracion) { return new Toast(c.getString(recurso)); }
    public void show() { com.vozclara.escritorio.sistema.AccionesEscritorio.INSTANCE.getAvisar().invoke(texto.toString()); }
}
