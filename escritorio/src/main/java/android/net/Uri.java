package android.net;

import java.io.File;

/** Sustituto de escritorio de android.net.Uri: una URI de texto (file://, https://…). */
public final class Uri implements android.os.Parcelable {
    private final String texto;
    private Uri(String texto) { this.texto = texto; }
    public static Uri parse(String texto) { return new Uri(texto); }
    public static Uri fromFile(File f) {
        // Como Android: file:///ruta (autoridad vacía).
        try { return new Uri(new java.net.URI("file", "", f.getAbsolutePath(), null).toString()); }
        catch (java.net.URISyntaxException e) { return new Uri("file://" + f.getAbsolutePath()); }
    }
    public static final Uri EMPTY = new Uri("");
    public String getScheme() { int i = texto.indexOf(':'); return i > 0 ? texto.substring(0, i) : null; }
    public String getPath() {
        try { return java.net.URI.create(texto).getPath(); } catch (Exception e) { return texto; }
    }
    public String getLastPathSegment() {
        String p = getPath(); if (p == null) return null;
        int i = p.lastIndexOf('/'); return i >= 0 ? p.substring(i + 1) : p;
    }
    public String getHost() { try { return java.net.URI.create(texto).getHost(); } catch (Exception e) { return null; } }
    public String getQueryParameter(String k) {
        try {
            String q = java.net.URI.create(texto).getQuery(); if (q == null) return null;
            for (String par : q.split("&")) { String[] kv = par.split("=", 2); if (kv[0].equals(k)) return kv.length > 1 ? kv[1] : ""; }
        } catch (Exception e) { }
        return null;
    }
    /** Archivo local de una URI file:// (null si no lo es). */
    public File archivo() {
        if (!"file".equals(getScheme())) return null;
        try { return new File(java.net.URI.create(texto)); }
        catch (IllegalArgumentException e) {
            // URI file: sin codificar («file:/ruta con espacios»): la ruta tal cual.
            String r = texto.substring(5);
            while (r.startsWith("//")) r = r.substring(1);
            return new File(r);
        }
    }
    @Override public String toString() { return texto; }
    @Override public boolean equals(Object o) { return o instanceof Uri && ((Uri) o).texto.equals(texto); }
    @Override public int hashCode() { return texto.hashCode(); }
}
