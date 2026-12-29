package android.app;

import java.nio.file.Files;
import java.nio.file.Path;

/** Sustituto de escritorio: la memoria del equipo leída de /proc/meminfo (lo usa el resumen local para elegir contexto). */
public final class ActivityManager {
    public static final class MemoryInfo {
        public long totalMem; public long availMem; public long threshold; public boolean lowMemory;
    }
    public void getMemoryInfo(MemoryInfo info) {
        try {
            for (String l : Files.readAllLines(Path.of("/proc/meminfo"))) {
                String[] p = l.split("\\s+");
                if (p.length < 2) continue;
                long kb = Long.parseLong(p[1]);
                if (p[0].equals("MemTotal:")) info.totalMem = kb * 1024;
                else if (p[0].equals("MemAvailable:")) info.availMem = kb * 1024;
            }
        } catch (Exception e) { info.totalMem = Runtime.getRuntime().maxMemory(); info.availMem = Runtime.getRuntime().freeMemory(); }
        info.threshold = 512L << 20;
        info.lowMemory = info.availMem > 0 && info.availMem < info.threshold;
    }
    public boolean isLowRamDevice() { return false; }

    /** «Borrar todos los datos»: lo hace la app de escritorio (borra sus carpetas y se cierra, como en Android). */
    public boolean clearApplicationUserData() { com.vozclara.escritorio.sistema.AccionesEscritorio.INSTANCE.getBorrarTodo().invoke(); return true; }
}
