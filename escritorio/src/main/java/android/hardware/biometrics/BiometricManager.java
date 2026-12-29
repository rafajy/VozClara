package android.hardware.biometrics;

/** Sustituto de escritorio (constantes). */
public final class BiometricManager {
    private BiometricManager() {}
    public interface Authenticators { int BIOMETRIC_STRONG = 15, BIOMETRIC_WEAK = 255, DEVICE_CREDENTIAL = 32768; }
}
