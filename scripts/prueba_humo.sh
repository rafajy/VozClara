#!/usr/bin/env bash
# Abre la app, espera, guarda captura y busca cierres inesperados. No cuenta como compilación.
# Uso: scripts/prueba_humo.sh <applicationId> <fase>
set -uo pipefail
cd "$(dirname "$0")/.."
[ -f .entorno ] && . ./.entorno
APP_ID="${1:?}"; FASE="${2:-xx}"
DIR="build/humo/fase$FASE"; mkdir -p "$DIR"
adb logcat -c
adb shell am force-stop "$APP_ID"
adb shell monkey -p "$APP_ID" -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1
sleep 8
adb exec-out screencap -p > "$DIR/inicio.png"
adb shell uiautomator dump /sdcard/vc_ui.xml >/dev/null 2>&1 && adb pull /sdcard/vc_ui.xml "$DIR/inicio_ui.xml" >/dev/null 2>&1
adb logcat -d > "$DIR/logcat_completo.txt"
grep -E "FATAL EXCEPTION|ANR in $APP_ID|Process: $APP_ID" -A 25 "$DIR/logcat_completo.txt" > "$DIR/errores.txt" || true
PID=$(adb shell pidof "$APP_ID" | tr -d '\r')
if [ -s "$DIR/errores.txt" ] || [ -z "$PID" ]; then
  echo "❌ Prueba de humo fallida. Ver $DIR/errores.txt"; exit 1
fi
echo "✅ Prueba de humo correcta (pid $PID). Captura en $DIR/inicio.png"
