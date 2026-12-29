package android.content;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** Sustituto de escritorio de ContentValues (columna → valor, en orden). */
public final class ContentValues {
    private final LinkedHashMap<String, Object> valores = new LinkedHashMap<>();
    public void put(String k, String v) { valores.put(k, v); }
    public void put(String k, Long v) { valores.put(k, v); }
    public void put(String k, Integer v) { valores.put(k, v == null ? null : v.longValue()); }
    public void put(String k, Double v) { valores.put(k, v); }
    public void put(String k, Float v) { valores.put(k, v == null ? null : v.doubleValue()); }
    public void put(String k, Boolean v) { valores.put(k, v == null ? null : (v ? 1L : 0L)); }
    public void put(String k, byte[] v) { valores.put(k, v); }
    public void putNull(String k) { valores.put(k, null); }
    public void remove(String k) { valores.remove(k); }
    public boolean containsKey(String k) { return valores.containsKey(k); }
    public Object get(String k) { return valores.get(k); }
    public String getAsString(String k) { Object v = valores.get(k); return v == null ? null : v.toString(); }
    public Long getAsLong(String k) {
        // Sin el operador ?: de Java: «long : Long» desempaquetaría el null y fallaría (NullPointerException).
        Object v = valores.get(k);
        if (v == null) return null;
        if (v instanceof Number) return Long.valueOf(((Number) v).longValue());
        try { return Long.valueOf(v.toString()); } catch (NumberFormatException e) { return null; }
    }
    public Integer getAsInteger(String k) { Long v = getAsLong(k); return v == null ? null : v.intValue(); }
    public Double getAsDouble(String k) { Object v = valores.get(k); if (v instanceof Number) return Double.valueOf(((Number) v).doubleValue()); return null; }
    public Set<String> keySet() { return valores.keySet(); }
    public Set<Map.Entry<String, Object>> valueSet() { return valores.entrySet(); }
    public int size() { return valores.size(); }
}
