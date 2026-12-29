package android.hardware.biometrics;

import android.content.Context;
import android.os.CancellationSignal;
import java.util.concurrent.Executor;

/** Sustituto de escritorio: el desbloqueo lo hace BloqueoEscritorio (diálogo de la propia app). */
public final class BiometricPrompt {
    public static final int BIOMETRIC_ERROR_USER_CANCELED = 10;
    private final CharSequence titulo, subtitulo;
    private BiometricPrompt(CharSequence titulo, CharSequence subtitulo) { this.titulo = titulo; this.subtitulo = subtitulo; }

    public static class AuthenticationResult {}
    public abstract static class AuthenticationCallback {
        public void onAuthenticationSucceeded(AuthenticationResult resultado) {}
        public void onAuthenticationError(int codigo, CharSequence mensaje) {}
        public void onAuthenticationFailed() {}
    }

    public void authenticate(CancellationSignal cancelar, Executor ejecutor, AuthenticationCallback llamada) {
        com.vozclara.escritorio.sistema.BloqueoEscritorio.INSTANCE.pedir(titulo == null ? "" : titulo.toString(),
            subtitulo == null ? "" : subtitulo.toString(),
            ok -> { ejecutor.execute(() -> { if (ok) llamada.onAuthenticationSucceeded(new AuthenticationResult());
                else llamada.onAuthenticationError(BIOMETRIC_ERROR_USER_CANCELED, null); }); return kotlin.Unit.INSTANCE; });
    }

    public static class Builder {
        private CharSequence titulo, subtitulo;
        public Builder(Context c) {}
        public Builder setTitle(CharSequence t) { titulo = t; return this; }
        public Builder setSubtitle(CharSequence s) { subtitulo = s; return this; }
        public Builder setAllowedAuthenticators(int a) { return this; }
        @Deprecated public Builder setDeviceCredentialAllowed(boolean b) { return this; }
        public BiometricPrompt build() { return new BiometricPrompt(titulo, subtitulo); }
    }
}
