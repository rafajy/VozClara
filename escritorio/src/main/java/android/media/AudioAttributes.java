package android.media;

/** Sustituto de escritorio (los atributos no influyen en el PC). */
public final class AudioAttributes {
    public static final int USAGE_MEDIA = 1, USAGE_ASSISTANT = 16;
    public static final int CONTENT_TYPE_SPEECH = 1, CONTENT_TYPE_MUSIC = 2, CONTENT_TYPE_UNKNOWN = 0;
    private AudioAttributes() {}
    public static final class Builder {
        public Builder setUsage(int u) { return this; }
        public Builder setContentType(int c) { return this; }
        public AudioAttributes build() { return new AudioAttributes(); }
    }
}
