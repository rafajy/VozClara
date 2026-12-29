package android.content.res;

/** Sustituto de escritorio: solo el tamaño (lo que consulta el código compartido). */
public class AssetFileDescriptor implements java.io.Closeable {
    private final long largo;
    public AssetFileDescriptor(long largo) { this.largo = largo; }
    public long getLength() { return largo; }
    @Override public void close() {}
}
