package android.database;

import java.util.List;

/** Cursor sobre filas en memoria (ContentResolver de escritorio y consultas de la copia de seguridad). */
public final class CursorLista implements Cursor {
    private final String[] columnas;
    private final List<Object[]> filas;
    private int pos = -1;
    public CursorLista(String[] columnas, List<Object[]> filas) { this.columnas = columnas; this.filas = filas; }
    @Override public boolean moveToFirst() { pos = 0; return !filas.isEmpty(); }
    @Override public boolean moveToNext() { pos++; return pos < filas.size(); }
    @Override public int getColumnIndex(String nombre) { for (int i = 0; i < columnas.length; i++) if (columnas[i].equals(nombre)) return i; return -1; }
    @Override public int getColumnCount() { return columnas.length; }
    @Override public String getColumnName(int i) { return columnas[i]; }
    private Object valor(int i) { return filas.get(pos)[i]; }
    @Override public int getType(int i) {
        Object v = valor(i);
        if (v == null) return FIELD_TYPE_NULL;
        if (v instanceof Long || v instanceof Integer) return FIELD_TYPE_INTEGER;
        if (v instanceof Double || v instanceof Float) return FIELD_TYPE_FLOAT;
        if (v instanceof byte[]) return FIELD_TYPE_BLOB;
        return FIELD_TYPE_STRING;
    }
    @Override public String getString(int i) { Object v = valor(i); return v == null ? null : v.toString(); }
    @Override public long getLong(int i) { Object v = valor(i); return v instanceof Number ? ((Number) v).longValue() : v == null ? 0L : Long.parseLong(v.toString()); }
    @Override public int getInt(int i) { return (int) getLong(i); }
    @Override public double getDouble(int i) { Object v = valor(i); return v instanceof Number ? ((Number) v).doubleValue() : v == null ? 0.0 : Double.parseDouble(v.toString()); }
    @Override public byte[] getBlob(int i) { Object v = valor(i); return v instanceof byte[] ? (byte[]) v : v == null ? null : v.toString().getBytes(); }
    @Override public boolean isNull(int i) { return valor(i) == null; }
    @Override public int getCount() { return filas.size(); }
    @Override public void close() {}
}
