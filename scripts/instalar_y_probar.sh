#!/usr/bin/env bash
# Con el móvil ya conectado: espera a detectarlo, instala el último APK, sube audios de prueba si faltan
# y pasa la prueba de humo. No cuenta como compilación.
# Uso: scripts/instalar_y_probar.sh <FASE>
set -uo pipefail
cd "$(dirname "$0")/.."
[ -f .entorno ] && . ./.entorno
FASE="${1:?Falta la fase}"; REG=docs/REGISTRO_COMPILACIONES.md
APP_ID=$(grep -E '^APPLICATION_ID=' app-config/app.properties | cut -d= -f2)
APK=$(cat entregas/.ultimo_apk 2>/dev/null)
[ -f "$APK" ] || { echo "❌ No hay APK. Ejecuta antes scripts/compilar.sh"; exit 1; }

echo "▶ Buscando el móvil (hasta 60 s)…"
for i in $(seq 1 30); do
  E=$(adb devices | sed 1d | awk 'NF{print $2}' | head -1)
  [ "$E" = "device" ] && break
  [ "$E" = "unauthorized" ] && echo "  El móvil pide autorización: desbloquéalo y acepta «Permitir depuración USB»."
  [ "$E" = "no" ] && echo "  Sin permisos USB: ejecuta host/instalar_entorno_linux.sh o cambia el modo USB a «Transferencia de archivos»."
  sleep 2
done
if [ "$E" != "device" ]; then echo "❌ MÓVIL NO DETECTADO (estado: ${E:-ninguno}). Revisa cable, depuración USB y autorización."; exit 3; fi
echo "✅ Móvil: $(adb shell getprop ro.product.model | tr -d '\r') · Android $(adb shell getprop ro.build.version.release | tr -d '\r')"

if [ -d pruebas/audios ] && ! adb shell ls /sdcard/Download/VozClaraPruebas/monologo.wav >/dev/null 2>&1; then
  echo "▶ Subiendo audios de prueba…"
  adb shell mkdir -p /sdcard/Download/VozClaraPruebas && adb push pruebas/audios/. /sdcard/Download/VozClaraPruebas/ >/dev/null
fi

echo "▶ Instalando $(basename "$APK")…"
INST="sí"; HUMO="no ejecutada"
if ! adb install -r -d -g "$APK"; then
  echo "  Firma distinta: desinstalo la versión anterior y reinstalo (se pierden los datos de prueba de la app)."
  adb uninstall "$APP_ID" >/dev/null 2>&1; adb install -g "$APK" || INST="error"
fi
if [ "$INST" = "sí" ]; then
  if bash scripts/prueba_humo.sh "$APP_ID" "$FASE"; then HUMO="OK"; else HUMO="FALLO"; fi
fi
B=$(basename "$APK")
sed -i "/| $B |/ s/| pendiente | pendiente |/| $INST | $HUMO |/" "$REG"
echo "Instalado: $INST · Prueba de humo: $HUMO"
[ "$HUMO" = "OK" ]
