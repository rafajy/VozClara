package android.media;

import java.util.HashMap;
import java.util.Map;

/** Sustituto de escritorio de MediaFormat: un mapa de claves (lo que el código compartido lee del formato de un audio). */
public final class MediaFormat {
    public static final String KEY_MIME = "mime", KEY_DURATION = "durationUs", KEY_SAMPLE_RATE = "sample-rate",
        KEY_CHANNEL_COUNT = "channel-count", KEY_PCM_ENCODING = "pcm-encoding", KEY_BIT_RATE = "bitrate",
        KEY_AAC_PROFILE = "aac-profile", KEY_FLAC_COMPRESSION_LEVEL = "flac-compression-level", KEY_MAX_INPUT_SIZE = "max-input-size";
    public static final String MIMETYPE_AUDIO_AAC = "audio/mp4a-latm", MIMETYPE_AUDIO_FLAC = "audio/flac", MIMETYPE_AUDIO_OPUS = "audio/opus";
    private final Map<String, Object> valores = new HashMap<>();
    public MediaFormat() {}
    public static MediaFormat createAudioFormat(String mime, int frecuencia, int canales) {
        MediaFormat f = new MediaFormat(); f.setString(KEY_MIME, mime); f.setInteger(KEY_SAMPLE_RATE, frecuencia); f.setInteger(KEY_CHANNEL_COUNT, canales); return f;
    }
    public boolean containsKey(String k) { return valores.containsKey(k); }
    public int getInteger(String k) { Object v = valores.get(k); if (v == null) throw new NullPointerException(k); return ((Number) v).intValue(); }
    public int getInteger(String k, int def) { Object v = valores.get(k); return v == null ? def : ((Number) v).intValue(); }
    public long getLong(String k) { Object v = valores.get(k); if (v == null) throw new NullPointerException(k); return ((Number) v).longValue(); }
    public String getString(String k) { Object v = valores.get(k); return v == null ? null : v.toString(); }
    public void setInteger(String k, int v) { valores.put(k, v); }
    public void setLong(String k, long v) { valores.put(k, v); }
    public void setString(String k, String v) { valores.put(k, v); }
}
