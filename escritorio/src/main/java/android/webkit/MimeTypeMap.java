package android.webkit;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** Sustituto de escritorio de MimeTypeMap: tipos de los formatos de audio, texto y documentos que maneja VozClara. */
public final class MimeTypeMap {
    private static final MimeTypeMap UNICO = new MimeTypeMap();
    private final Map<String, String> tipos = new HashMap<>();
    private final Map<String, String> extensiones = new HashMap<>();
    private MimeTypeMap() {
        String[][] t = {
            {"mp3", "audio/mpeg"}, {"m4a", "audio/mp4"}, {"aac", "audio/aac"}, {"wav", "audio/x-wav"}, {"flac", "audio/flac"},
            {"ogg", "audio/ogg"}, {"oga", "audio/ogg"}, {"opus", "audio/opus"}, {"amr", "audio/amr"}, {"3gp", "audio/3gpp"},
            {"webm", "audio/webm"}, {"wma", "audio/x-ms-wma"}, {"aiff", "audio/x-aiff"}, {"aif", "audio/x-aiff"},
            {"mp4", "video/mp4"}, {"mkv", "video/x-matroska"}, {"mov", "video/quicktime"}, {"avi", "video/x-msvideo"},
            {"txt", "text/plain"}, {"md", "text/markdown"}, {"srt", "application/x-subrip"}, {"vtt", "text/vtt"},
            {"json", "application/json"}, {"zip", "application/zip"}, {"pdf", "application/pdf"},
            {"docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"},
            {"odt", "application/vnd.oasis.opendocument.text"}, {"html", "text/html"}, {"csv", "text/csv"},
        };
        for (String[] p : t) { tipos.put(p[0], p[1]); extensiones.putIfAbsent(p[1], p[0]); }
        extensiones.put("audio/wav", "wav");
    }
    public static MimeTypeMap getSingleton() { return UNICO; }
    public String getMimeTypeFromExtension(String ext) { return ext == null ? null : tipos.get(ext.toLowerCase(Locale.ROOT)); }
    public String getExtensionFromMimeType(String tipo) { return tipo == null ? null : extensiones.get(tipo.toLowerCase(Locale.ROOT)); }
    public boolean hasExtension(String ext) { return getMimeTypeFromExtension(ext) != null; }
    public static String getFileExtensionFromUrl(String url) {
        if (url == null) return "";
        String s = url; int q = s.indexOf('?'); if (q >= 0) s = s.substring(0, q);
        int b = s.lastIndexOf('/'); if (b >= 0) s = s.substring(b + 1);
        int p = s.lastIndexOf('.'); return p >= 0 ? s.substring(p + 1) : "";
    }
}
