package android.app;

import android.content.Context;

/** Sustituto de escritorio: la ventana de VozClara como «actividad» (lo que pide el bloqueo de la app). */
public class Activity extends Context {
    public Activity(Context base) { super(base.getFilesDir(), base.getCacheDir()); }
    public java.util.concurrent.Executor getMainExecutor() { return javax.swing.SwingUtilities::invokeLater; }
    public void finish() {}
}
