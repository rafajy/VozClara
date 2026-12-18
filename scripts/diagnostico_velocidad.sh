#!/usr/bin/env bash
# Diagnóstico de velocidad en el móvil (no compila ni instala nada; no cuenta en el presupuesto).
# Mientras la app procesa (transcribir / tratar), registra cada N segundos lo que puede frenarla:
#   pantalla, estado del proceso para Android, grupo de CPU (cpuset), núcleos permitidos, frecuencia de cada núcleo,
#   estado térmico, tiempo de CPU consumido por la app (si es mucho menor que el transcurrido × hilos, la app espera o
#   está congelada), y los hilos que más CPU gastan.
# Uso: scripts/diagnostico_velocidad.sh <segundos> [intervalo] [etiqueta]
set -uo pipefail
RAIZ="$(cd "$(dirname "$0")/.." && pwd)"
source "$RAIZ/.entorno" 2>/dev/null || true
DURACION="${1:-300}"; PASO="${2:-5}"; ETIQUETA="${3:-diag}"
PAQ="com.vozclara.app"
SALIDA="$RAIZ/build/humo/fase16/diag_${ETIQUETA}_$(date +%H%M%S).txt"
mkdir -p "$(dirname "$SALIDA")"
adb get-state >/dev/null 2>&1 || { echo "No hay móvil conectado"; exit 1; }
PID="$(adb shell pidof "$PAQ" | tr -d '\r')"
[ -n "$PID" ] || { echo "La app no está en marcha"; exit 1; }
HZ=100
{
  echo "# Diagnóstico $ETIQUETA · $(date) · pid $PID"
  echo "## cpusets"; adb shell 'for c in /dev/cpuset/*/; do [ -f "$c/cpus" ] && echo "$c $(cat $c/cpus)"; done' 2>&1
  echo "## frecuencia máxima por núcleo"; adb shell 'for c in /sys/devices/system/cpu/cpu[0-9]*; do echo "$(basename $c) $(cat $c/cpufreq/cpuinfo_max_freq 2>/dev/null)"; done' 2>&1 | tr '\n' ' '; echo
  echo "## lista blanca de batería"; adb shell dumpsys deviceidle whitelist 2>&1 | grep -i vozclara || echo "(no está en la lista blanca)"
  adb shell cmd appops get "$PAQ" RUN_ANY_IN_BACKGROUND 2>&1
  adb shell cmd appops get "$PAQ" RUN_IN_BACKGROUND 2>&1
  adb shell am get-standby-bucket "$PAQ" 2>&1 | sed 's/^/bucket: /'
} | tee "$SALIDA"
ANT=""; T0=$(date +%s)
while [ $(( $(date +%s) - T0 )) -lt "$DURACION" ]; do
  L="$(adb shell "
    s=\$(cat /proc/$PID/stat 2>/dev/null | cut -d' ' -f14,15);
    echo \"cpu \$s\";
    echo \"pantalla \$(dumpsys power | grep -m1 mWakefulness= | cut -d= -f2)\";
    echo \"cgroup \$(grep -E 'cpuset|cpu:|freezer|cpuctl|^0::' /proc/$PID/cgroup | tr '\n' ' ')\";
    g=\$(grep -E '^[0-9]+:cpu:' /proc/$PID/cgroup | cut -d: -f3);
    echo \"cpuctl \$g uclamp.min=\$(cat /dev/cpuctl\$g/cpu.uclamp.min 2>/dev/null) uclamp.max=\$(cat /dev/cpuctl\$g/cpu.uclamp.max 2>/dev/null) shares=\$(cat /dev/cpuctl\$g/cpu.shares 2>/dev/null) cfs_quota=\$(cat /dev/cpuctl\$g/cpu.cfs_quota_us 2>/dev/null)\";
    v2=\$(grep '^0::' /proc/$PID/cgroup | cut -d: -f3);
    echo \"congelada \$(cat /sys/fs/cgroup\$v2/cgroup.freeze 2>/dev/null) \$(grep frozen /sys/fs/cgroup\$v2/cgroup.events 2>/dev/null) cpu.max=\$(cat /sys/fs/cgroup\$v2/cpu.max 2>/dev/null)\";
    echo \"delante \$(dumpsys activity activities 2>/dev/null | grep -m1 -oE 'topResumedActivity=[^ ]+ [^ ]+ [^ ]+')\";
    echo \"permitidos \$(grep Cpus_allowed_list /proc/$PID/status | cut -f2)\";
    echo \"frec \$(for c in /sys/devices/system/cpu/cpu[0-9]*; do cat \$c/cpufreq/scaling_cur_freq 2>/dev/null | tr '\n' ' '; done)\";
    echo \"termico \$(dumpsys thermalservice 2>/dev/null | grep -m1 'Thermal Status' )\";
    echo \"proc \$(dumpsys activity processes $PAQ 2>/dev/null | grep -oE 'procState=[^ ]+|curProcState=[^ ]+|setSchedGroup=[^ ]+|setProcState=[^ ]+' | sort -u | tr '\n' ' ')\";
    top -H -b -n 1 -p $PID 2>/dev/null | sed -n '8,13p'
  " 2>/dev/null | tr -d '\r')"
  AHORA=$(date +%s.%N)
  CPU=$(echo "$L" | awk '/^cpu /{print $2+$3}')
  if [ -n "$ANT" ] && [ -n "$CPU" ]; then
    read T_ANT C_ANT <<<"$ANT"
    USO=$(awk -v c="$CPU" -v ca="$C_ANT" -v t="$AHORA" -v ta="$T_ANT" -v hz=$HZ 'BEGIN{printf "%.2f", (c-ca)/hz/(t-ta)}')
  else USO="?"; fi
  [ -n "$CPU" ] && ANT="$AHORA $CPU"
  { echo "=== $(date +%H:%M:%S) · núcleos ocupados por la app (media): $USO"; echo "$L"; } | tee -a "$SALIDA"
  sleep "$PASO"
done
echo "Guardado en $SALIDA"
