package android.database;

/** Sustituto de escritorio de Cursor (lo que usan el ContentResolver y la copia de seguridad). */
public interface Cursor extends java.io.Closeable {
    int FIELD_TYPE_NULL = 0, FIELD_TYPE_INTEGER = 1, FIELD_TYPE_FLOAT = 2, FIELD_TYPE_STRING = 3, FIELD_TYPE_BLOB = 4;
    boolean moveToFirst();
    boolean moveToNext();
    int getColumnIndex(String nombre);
    default int getColumnIndexOrThrow(String nombre) { int i = getColumnIndex(nombre); if (i < 0) throw new IllegalArgumentException(nombre); return i; }
    int getColumnCount();
    String getColumnName(int i);
    int getType(int i);
    String getString(int i);
    long getLong(int i);
    int getInt(int i);
    double getDouble(int i);
    byte[] getBlob(int i);
    boolean isNull(int i);
    int getCount();
    @Override void close();
}
