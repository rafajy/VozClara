package android;

/** Sustituto de escritorio: nombres de permisos (en el PC todos se consideran concedidos). */
public final class Manifest {
    private Manifest() {}
    public static final class permission {
        public static final String RECORD_AUDIO = "android.permission.RECORD_AUDIO";
        public static final String POST_NOTIFICATIONS = "android.permission.POST_NOTIFICATIONS";
        public static final String READ_MEDIA_AUDIO = "android.permission.READ_MEDIA_AUDIO";
    }
}
