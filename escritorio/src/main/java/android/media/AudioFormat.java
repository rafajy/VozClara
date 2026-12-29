package android.media;

/** Sustituto de escritorio de AudioFormat (frecuencia, canales y codificación de un AudioTrack o AudioRecord). */
public final class AudioFormat {
    public static final int ENCODING_PCM_16BIT = 2, ENCODING_PCM_8BIT = 3, ENCODING_PCM_FLOAT = 4;
    public static final int CHANNEL_OUT_MONO = 4, CHANNEL_OUT_STEREO = 12;
    public static final int CHANNEL_IN_MONO = 16, CHANNEL_IN_STEREO = 12;
    final int frecuencia, mascara, codificacion;
    private AudioFormat(int frecuencia, int mascara, int codificacion) { this.frecuencia = frecuencia; this.mascara = mascara; this.codificacion = codificacion; }
    public int getSampleRate() { return frecuencia; }
    public int getEncoding() { return codificacion; }
    public int getChannelMask() { return mascara; }
    public int getChannelCount() { return canales(mascara); }
    static int canales(int mascara) { return (mascara == CHANNEL_OUT_STEREO || mascara == CHANNEL_IN_STEREO) ? 2 : 1; }
    static int bytesMuestra(int codificacion) { return codificacion == ENCODING_PCM_FLOAT ? 4 : codificacion == ENCODING_PCM_8BIT ? 1 : 2; }
    public static final class Builder {
        private int frecuencia = 48000, mascara = CHANNEL_OUT_MONO, codificacion = ENCODING_PCM_16BIT;
        public Builder setSampleRate(int f) { frecuencia = f; return this; }
        public Builder setChannelMask(int m) { mascara = m; return this; }
        public Builder setEncoding(int c) { codificacion = c; return this; }
        public AudioFormat build() { return new AudioFormat(frecuencia, mascara, codificacion); }
    }
}
