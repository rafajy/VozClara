package android.os;

/** Sustituto de escritorio. */
public final class CancellationSignal {
    private volatile boolean cancelada;
    public void cancel() { cancelada = true; }
    public boolean isCanceled() { return cancelada; }
}
