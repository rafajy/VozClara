package android.media;

import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.LineUnavailableException;
import javax.sound.sampled.TargetDataLine;

/**
 * Sustituto de escritorio de AudioRecord sobre Java Sound (PipeWire/PulseAudio): el micrófono predeterminado del
 * sistema en 16 bits, entregado como float o 16 bits. Lo usan el laboratorio («por el altavoz») y la prueba de micrófono.
 */
public class AudioRecord {
    public static final int STATE_INITIALIZED = 1, STATE_UNINITIALIZED = 0;
    public static final int READ_BLOCKING = 0, READ_NON_BLOCKING = 1;
    public static final int RECORDSTATE_STOPPED = 1, RECORDSTATE_RECORDING = 3;
    public static final int ERROR = -1, ERROR_BAD_VALUE = -2, ERROR_INVALID_OPERATION = -3;

    /** Nombre del mezclador de captura elegido en Ajustes › Grabación (null = el predeterminado). */
    public static volatile String dispositivo = null;

    private TargetDataLine linea;
    private final int canales;
    private int estado = STATE_UNINITIALIZED;
    private int grabando = RECORDSTATE_STOPPED;
    private byte[] tmp = new byte[0];

    public AudioRecord(int fuente, int frecuencia, int mascara, int codificacion, int bytesBufer) {
        canales = AudioFormat.canales(mascara);
        try {
            javax.sound.sampled.AudioFormat f = new javax.sound.sampled.AudioFormat(frecuencia, 16, canales, true, false);
            // El micrófono elegido en Ajustes › Grabación (lo fija EstadoApp); si no está, el predeterminado.
            javax.sound.sampled.Mixer.Info elegido = null;
            String nombre = dispositivo;
            if (nombre != null) for (javax.sound.sampled.Mixer.Info i : AudioSystem.getMixerInfo()) if (i.getName().equals(nombre)) { elegido = i; break; }
            linea = elegido != null ? AudioSystem.getTargetDataLine(f, elegido) : AudioSystem.getTargetDataLine(f);
            linea.open(f, Math.max(bytesBufer / AudioFormat.bytesMuestra(codificacion) * 2, frecuencia * canales * 2 / 5));
            estado = STATE_INITIALIZED;
        } catch (LineUnavailableException | IllegalArgumentException | SecurityException e) {
            linea = null;
        }
    }

    public static int getMinBufferSize(int frecuencia, int mascara, int codificacion) {
        return frecuencia * AudioFormat.canales(mascara) * AudioFormat.bytesMuestra(codificacion) / 20;
    }

    public int getState() { return estado; }
    public int getRecordingState() { return grabando; }
    public void startRecording() { if (linea != null) { linea.start(); grabando = RECORDSTATE_RECORDING; } }
    public void stop() { if (linea != null) { linea.stop(); linea.flush(); } grabando = RECORDSTATE_STOPPED; }
    public void release() { if (linea != null) linea.close(); linea = null; estado = STATE_UNINITIALIZED; }
    public int getAudioSessionId() { return 0; }

    private int leerBytes(int muestras) {
        if (linea == null) return ERROR_INVALID_OPERATION;
        int bytes = muestras * 2;
        if (tmp.length < bytes) tmp = new byte[bytes];
        int n = 0;
        while (n < bytes) { int r = linea.read(tmp, n, bytes - n); if (r <= 0) break; n += r; }
        return n / 2;
    }

    public int read(float[] destino, int desde, int muestras, int modo) {
        int n = leerBytes(muestras);
        for (int i = 0; i < n; i++) destino[desde + i] = ((short) ((tmp[2 * i] & 0xff) | (tmp[2 * i + 1] << 8))) / 32768f;
        return n;
    }

    public int read(short[] destino, int desde, int muestras) { return read(destino, desde, muestras, READ_BLOCKING); }
    public int read(short[] destino, int desde, int muestras, int modo) {
        int n = leerBytes(muestras);
        for (int i = 0; i < n; i++) destino[desde + i] = (short) ((tmp[2 * i] & 0xff) | (tmp[2 * i + 1] << 8));
        return n;
    }
}
