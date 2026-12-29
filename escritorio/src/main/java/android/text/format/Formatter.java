package android.text.format;

import android.content.Context;

/** Sustituto de escritorio: tamaños como «7,6 MB» (Formato.tamano). */
public final class Formatter {
    private Formatter() {}
    public static String formatShortFileSize(Context contexto, long bytes) { return com.vozclara.app.comun.Formato.INSTANCE.tamano(bytes); }
    public static String formatFileSize(Context contexto, long bytes) { return com.vozclara.app.comun.Formato.INSTANCE.tamano(bytes); }
}
