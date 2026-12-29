package android.content;

import android.net.Uri;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Sustituto de escritorio de Intent: guarda acción, datos, tipo y extras. Context.startActivity lo traduce a algo propio
 * del PC (abrir un enlace con el navegador, mostrar un archivo compartido en su carpeta, copiar un texto…).
 */
public class Intent {
    public static final String ACTION_MAIN = "android.intent.action.MAIN";
    public static final String ACTION_VIEW = "android.intent.action.VIEW";
    public static final String ACTION_SEND = "android.intent.action.SEND";
    public static final String ACTION_SEND_MULTIPLE = "android.intent.action.SEND_MULTIPLE";
    public static final String ACTION_CHOOSER = "android.intent.action.CHOOSER";
    public static final String ACTION_BATTERY_CHANGED = "android.intent.action.BATTERY_CHANGED";
    public static final String ACTION_OPEN_DOCUMENT = "android.intent.action.OPEN_DOCUMENT";
    public static final String ACTION_CREATE_DOCUMENT = "android.intent.action.CREATE_DOCUMENT";
    public static final String EXTRA_STREAM = "android.intent.extra.STREAM";
    public static final String EXTRA_TEXT = "android.intent.extra.TEXT";
    public static final String EXTRA_SUBJECT = "android.intent.extra.SUBJECT";
    public static final String EXTRA_TITLE = "android.intent.extra.TITLE";
    public static final String EXTRA_INTENT = "android.intent.extra.INTENT";
    public static final String CATEGORY_OPENABLE = "android.intent.category.OPENABLE";
    public static final int FLAG_GRANT_READ_URI_PERMISSION = 1;
    public static final int FLAG_GRANT_WRITE_URI_PERMISSION = 2;
    public static final int FLAG_ACTIVITY_NEW_TASK = 0x10000000;
    public static final int FLAG_ACTIVITY_SINGLE_TOP = 0x20000000;
    public static final int FLAG_ACTIVITY_CLEAR_TOP = 0x04000000;
    public static final int FLAG_IMMUTABLE = 0x04000000;
    public static final int FLAG_UPDATE_CURRENT = 0x08000000;

    private String action;
    private Uri data;
    private String type;
    private ClipData clipData;
    private final Map<String, Object> extras = new LinkedHashMap<>();

    public Intent() {}
    public Intent(String action) { this.action = action; }
    public Intent(String action, Uri data) { this.action = action; this.data = data; }
    public Intent(Context contexto, Class<?> clase) {}
    public Intent(Intent otro) { this.action = otro.action; this.data = otro.data; this.type = otro.type; this.extras.putAll(otro.extras); }

    public String getAction() { return action; }
    public Intent setAction(String a) { action = a; return this; }
    public Uri getData() { return data; }
    public Intent setData(Uri d) { data = d; return this; }
    public String getType() { return type; }
    public Intent setType(String t) { type = t; return this; }
    public Intent setDataAndType(Uri d, String t) { data = d; type = t; return this; }
    public Intent addFlags(int f) { return this; }
    public Intent setFlags(int f) { return this; }
    public Intent addCategory(String c) { return this; }
    public Intent setPackage(String p) { return this; }
    public ClipData getClipData() { return clipData; }
    public void setClipData(ClipData c) { clipData = c; }
    public Intent putExtra(String k, String v) { extras.put(k, v); return this; }
    public Intent putExtra(String k, CharSequence v) { extras.put(k, v); return this; }
    public Intent putExtra(String k, android.os.Parcelable v) { extras.put(k, v); return this; }
    public Intent putExtra(String k, Uri v) { extras.put(k, v); return this; }
    public Intent putExtra(String k, Intent v) { extras.put(k, v); return this; }
    public Intent putExtra(String k, long v) { extras.put(k, v); return this; }
    public Intent putExtra(String k, int v) { extras.put(k, v); return this; }
    public Intent putExtra(String k, boolean v) { extras.put(k, v); return this; }
    public Intent putExtra(String k, String[] v) { extras.put(k, v); return this; }
    public Intent putParcelableArrayListExtra(String k, ArrayList<? extends android.os.Parcelable> v) { extras.put(k, v); return this; }
    public Object extra(String k) { return extras.get(k); }
    public String getStringExtra(String k) { Object v = extras.get(k); return v == null ? null : v.toString(); }
    public long getLongExtra(String k, long def) { Object v = extras.get(k); return v instanceof Number ? ((Number) v).longValue() : def; }
    public int getIntExtra(String k, int def) { Object v = extras.get(k); return v instanceof Number ? ((Number) v).intValue() : def; }
    public boolean getBooleanExtra(String k, boolean def) { Object v = extras.get(k); return v instanceof Boolean ? (Boolean) v : def; }

    public static Intent createChooser(Intent objetivo, CharSequence titulo) {
        Intent i = new Intent(ACTION_CHOOSER); i.putExtra(EXTRA_INTENT, objetivo); i.putExtra(EXTRA_TITLE, titulo); return i;
    }
}
