package android.util;

/** Sustituto de escritorio de android.util.Base64 sobre java.util.Base64. */
public final class Base64 {
    public static final int DEFAULT = 0, NO_PADDING = 1, NO_WRAP = 2, URL_SAFE = 8;
    private Base64() {}
    public static String encodeToString(byte[] datos, int flags) { return new String(encode(datos, flags), java.nio.charset.StandardCharsets.US_ASCII); }
    public static byte[] encode(byte[] datos, int flags) {
        java.util.Base64.Encoder e = (flags & URL_SAFE) != 0 ? java.util.Base64.getUrlEncoder()
            : (flags & NO_WRAP) != 0 ? java.util.Base64.getEncoder() : java.util.Base64.getMimeEncoder(76, new byte[] {'\n'});
        if ((flags & NO_PADDING) != 0) e = e.withoutPadding();
        byte[] r = e.encode(datos);
        if ((flags & (NO_WRAP | URL_SAFE)) == 0) { byte[] c = java.util.Arrays.copyOf(r, r.length + 1); c[r.length] = '\n'; return c; }
        return r;
    }
    public static byte[] decode(String texto, int flags) {
        String t = texto.replaceAll("\\s", "");
        return ((flags & URL_SAFE) != 0 ? java.util.Base64.getUrlDecoder() : java.util.Base64.getDecoder()).decode(t);
    }
    public static byte[] decode(byte[] datos, int flags) { return decode(new String(datos, java.nio.charset.StandardCharsets.US_ASCII), flags); }
}
