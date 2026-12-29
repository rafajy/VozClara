package android.os;

/** Sustituto de escritorio: tiempo monótono desde el arranque de la JVM. */
public final class SystemClock {
    private static final long INICIO = System.nanoTime() - 1_000_000_000L;
    private SystemClock() {}
    public static long elapsedRealtimeNanos() { return System.nanoTime() - INICIO; }
    public static long elapsedRealtime() { return elapsedRealtimeNanos() / 1_000_000L; }
    public static long uptimeMillis() { return elapsedRealtime(); }
    public static void sleep(long ms) { try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } }
}
