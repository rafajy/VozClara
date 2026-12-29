package android.media;

/** Sustituto de escritorio (constantes de las fuentes de audio de Android; en el PC hay una: el micrófono del sistema). */
public final class MediaRecorder {
    private MediaRecorder() {}
    public static final class AudioSource {
        public static final int DEFAULT = 0, MIC = 1, VOICE_RECOGNITION = 6, VOICE_COMMUNICATION = 7, CAMCORDER = 5, UNPROCESSED = 9, VOICE_PERFORMANCE = 10;
        private AudioSource() {}
    }
}
