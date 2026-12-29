package android.content;

import android.content.res.AssetManager;
import android.content.res.Resources;
import java.io.File;

/**
 * Sustituto de escritorio de android.content.Context, solo con lo que usa el código compartido con Android.
 * Está en Java para que, como en el SDK de Android, sus valores lleguen a Kotlin con tipos de plataforma (p. ej.
 * getSystemService devuelve null: en el PC no hay servicios del sistema de Android y el código compartido lo tolera).
 * Carpetas: filesDir y noBackupFilesDir = ~/.local/share/VozClara; cacheDir = ~/.cache/VozClara.
 */
public class Context {
    private final File filesDir;
    private final File cacheDir;
    private final AssetManager assets = new AssetManager();
    private final Resources resources = new Resources();

    public Context(File filesDir, File cacheDir) { this.filesDir = filesDir; this.cacheDir = cacheDir; }

    public File getFilesDir() { filesDir.mkdirs(); return filesDir; }
    public File getNoBackupFilesDir() { return getFilesDir(); }
    /** Las bases de datos van en la carpeta de datos (vozclara.db). */
    public File getDatabasePath(String nombre) { return new File(getFilesDir(), nombre); }
    public File getCacheDir() { cacheDir.mkdirs(); return cacheDir; }
    /** En el PC no hay difusiones del sistema (batería…): null, como si no hubiera dato. */
    public Intent registerReceiver(Object receptor, IntentFilter filtro) { return null; }
    /** Archivos «externos» de la app: en el PC, la misma carpeta de datos. */
    public File getExternalFilesDir(String tipo) { File f = tipo == null ? getFilesDir() : new File(getFilesDir(), tipo); f.mkdirs(); return f; }
    private final ContentResolver resolver = new ContentResolver();
    public ContentResolver getContentResolver() { return resolver; }
    public AssetManager getAssets() { return assets; }
    public Resources getResources() { return resources; }
    public Context getApplicationContext() { return this; }
    public String getPackageName() { return "com.vozclara.app"; }

    public String getString(int id) { return resources.getString(id); }
    public String getString(int id, Object... args) { return resources.getString(id, args); }

    /** Abre lo que en Android sería otra actividad (enlaces, compartir…): ver AccionesEscritorio. */
    public void startActivity(Intent intent) { com.vozclara.escritorio.sistema.AccionesEscritorio.INSTANCE.abrir(intent); }

    /** En el PC no hay servicios del sistema de Android: null (como un servicio no disponible en Android). */
    public <T> T getSystemService(Class<T> clase) {
        if (clase == android.app.ActivityManager.class) return clase.cast(new android.app.ActivityManager());
        if (clase == android.app.KeyguardManager.class) return clase.cast(new android.app.KeyguardManager());
        if (clase == android.net.ConnectivityManager.class) return clase.cast(new android.net.ConnectivityManager());
        return null;
    }
    public static final String ACTIVITY_SERVICE = "activity";
    public static final String NOTIFICATION_SERVICE = "notification";
    public static final String POWER_SERVICE = "power";
    public static final String AUDIO_SERVICE = "audio";
    public Object getSystemService(String nombre) { return ACTIVITY_SERVICE.equals(nombre) ? new android.app.ActivityManager() : null; }
}
