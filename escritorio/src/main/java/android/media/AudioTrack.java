package android.media;

import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.LineUnavailableException;
import javax.sound.sampled.SourceDataLine;

/**
 * Sustituto de escritorio de AudioTrack en modo flujo, sobre Java Sound (PipeWire/PulseAudio): las muestras float o de
 * 16 bits se escriben en una línea de salida de 16 bits. Lo usan la pre‑escucha A/B y el laboratorio.
 */
public class AudioTrack {
    public static final int MODE_STREAM = 1, MODE_STATIC = 0;
    public static final int WRITE_BLOCKING = 0, WRITE_NON_BLOCKING = 1;
    public static final int PLAYSTATE_STOPPED = 1, PLAYSTATE_PAUSED = 2, PLAYSTATE_PLAYING = 3;
    public static final int STATE_INITIALIZED = 1, STATE_UNINITIALIZED = 0;
    public static final int ERROR = -1, ERROR_BAD_VALUE = -2, ERROR_INVALID_OPERATION = -3;

    private final SourceDataLine linea;
    private final int canales;
    private int estadoReproduccion = PLAYSTATE_STOPPED;
    private byte[] tmp = new byte[0];

    private AudioTrack(AudioFormat formato, int bytesBufer) throws LineUnavailableException {
        canales = formato.getChannelCount();
        javax.sound.sampled.AudioFormat f = new javax.sound.sampled.AudioFormat(formato.frecuencia, 16, canales, true, false);
        linea = AudioSystem.getSourceDataLine(f);
        int bytes16 = Math.max(bytesBufer / AudioFormat.bytesMuestra(formato.codificacion) * 2, formato.frecuencia * canales * 2 / 10);
        linea.open(f, bytes16);
    }

    public static int getMinBufferSize(int frecuencia, int mascara, int codificacion) {
        return frecuencia * AudioFormat.canales(mascara) * AudioFormat.bytesMuestra(codificacion) / 20;
    }

    public void play() { linea.start(); estadoReproduccion = PLAYSTATE_PLAYING; }
    public void pause() { linea.stop(); estadoReproduccion = PLAYSTATE_PAUSED; }
    public void stop() { if (estadoReproduccion == PLAYSTATE_PLAYING) linea.drain(); linea.stop(); estadoReproduccion = PLAYSTATE_STOPPED; }
    public void flush() { linea.flush(); }
    public void release() { linea.close(); estadoReproduccion = PLAYSTATE_STOPPED; }
    public int getPlayState() { return estadoReproduccion; }
    public int getState() { return STATE_INITIALIZED; }
    public int getPlaybackHeadPosition() { return (int) linea.getLongFramePosition(); }
    public int setVolume(float v) { return 0; }

    private byte[] bufer(int n) { if (tmp.length < n) tmp = new byte[n]; return tmp; }

    public int write(float[] datos, int desde, int cuantas, int modo) {
        byte[] b = bufer(cuantas * 2);
        for (int i = 0; i < cuantas; i++) {
            float v = Math.max(-1f, Math.min(1f, datos[desde + i]));
            int s = Math.round(v * 32767f);
            b[2 * i] = (byte) s; b[2 * i + 1] = (byte) (s >> 8);
        }
        return linea.write(b, 0, cuantas * 2) / 2;
    }

    public int write(short[] datos, int desde, int cuantas) { return write(datos, desde, cuantas, WRITE_BLOCKING); }
    public int write(short[] datos, int desde, int cuantas, int modo) {
        byte[] b = bufer(cuantas * 2);
        for (int i = 0; i < cuantas; i++) { short s = datos[desde + i]; b[2 * i] = (byte) s; b[2 * i + 1] = (byte) (s >> 8); }
        return linea.write(b, 0, cuantas * 2) / 2;
    }

    public int write(byte[] datos, int desde, int cuantos) { return linea.write(datos, desde, cuantos); }

    public static final class Builder {
        private AudioFormat formato = new AudioFormat.Builder().build();
        private int bytes = 0;
        public Builder setAudioAttributes(AudioAttributes a) { return this; }
        public Builder setAudioFormat(AudioFormat f) { formato = f; return this; }
        public Builder setBufferSizeInBytes(int b) { bytes = b; return this; }
        public Builder setTransferMode(int m) { return this; }
        public Builder setPerformanceMode(int m) { return this; }
        public AudioTrack build() {
            try { return new AudioTrack(formato, bytes); }
            catch (LineUnavailableException | IllegalArgumentException e) { throw new UnsupportedOperationException("Sin salida de audio: " + e.getMessage(), e); }
        }
    }
    public static final int PERFORMANCE_MODE_LOW_LATENCY = 1, PERFORMANCE_MODE_NONE = 0;
}
