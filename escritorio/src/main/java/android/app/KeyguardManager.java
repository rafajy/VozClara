package android.app;

/**
 * Sustituto de escritorio. Hasta que el PC tenga su propio bloqueo (fase E8), «sin credencial»: Ajustes › Privacidad
 * muestra el bloqueo como no disponible, igual que en un móvil sin PIN.
 */
public final class KeyguardManager {
    public boolean isDeviceSecure() { return com.vozclara.escritorio.sistema.BloqueoEscritorio.INSTANCE.disponible(); }
}
