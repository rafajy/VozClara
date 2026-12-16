#!/usr/bin/env bash
# Con el móvil ya conectado: espera a detectarlo, instala el último APK, sube audios de prueba si faltan
# y pasa la prueba de humo. No cuenta como compilación.
# Uso: scripts/instalar_y_probar.sh <FASE> [--debug] [--permitir-desinstalar]
#   --debug: instala la versión de pruebas que acompaña a un APK release (entregas/.ultimo_apk_debug).
#   --permitir-desinstalar: si la firma no coincide, guarda antes los datos de la app (si es de pruebas)
#     en build/copias_movil/ y la desinstala. Sin esta opción, con firma distinta no se toca nada.
#   --sin-copia: además, desinstalar aunque no se puedan guardar los datos (app instalada sin depuración).
set -uo pipefail
cd "$(dirname "$0")/.."
[ -f .entorno ] && . ./.entorno
FASE="${1:?Falta la fase}"; shift; REG=docs/REGISTRO_COMPILACIONES.md
DEBUG=0; DESINSTALAR=0; SIN_COPIA=0
while [ $# -gt 0 ]; do case "$1" in --debug) DEBUG=1 ;; --permitir-desinstalar) DESINSTALAR=1 ;; --sin-copia) SIN_COPIA=1 ;; esac; shift; done
APP_ID=$(grep -E '^APPLICATION_ID=' app-config/app.properties | cut -d= -f2)
APK=$(cat entregas/.ultimo_apk 2>/dev/null)
[ -f "$APK" ] || { echo "❌ No hay APK. Ejecuta antes scripts/compilar.sh"; exit 1; }
APK_REG="$APK"
if [ "$DEBUG" = 1 ]; then
  APK=$(cat entregas/.ultimo_apk_debug 2>/dev/null)
  [ -f "$APK" ] || { echo "❌ No hay versión de pruebas junto al último APK."; exit 1; }
fi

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
SALIDA=$(adb install -r -d -g "$APK" 2>&1); R=$?; echo "$SALIDA" | tail -2
if [ $R -ne 0 ]; then
  if echo "$SALIDA" | grep -q "INSTALL_FAILED_UPDATE_INCOMPATIBLE\|signatures do not match"; then
    if [ "$DESINSTALAR" != 1 ]; then
      echo "❌ La app instalada tiene otra firma. No se desinstala sin --permitir-desinstalar (se perderían sus datos)."
      exit 4
    fi
    if adb shell run-as "$APP_ID" true >/dev/null 2>&1; then
      COPIA="build/copias_movil/$(date '+%Y%m%d_%H%M')"; mkdir -p "$COPIA"
      echo "▶ Guardando los datos de la app de pruebas en $COPIA (sin files/modelos)…"
      adb shell am force-stop "$APP_ID"
      adb exec-out run-as "$APP_ID" tar -cf - --exclude=./files/modelos --exclude=./cache --exclude=./code_cache . > "$COPIA/datos.tar"
      if [ ! -s "$COPIA/datos.tar" ] || ! tar -tf "$COPIA/datos.tar" >/dev/null 2>&1; then echo "❌ No se pudo guardar la copia. No se desinstala."; exit 4; fi
      echo "  Copia: $(du -h "$COPIA/datos.tar" | cut -f1) · lista de modelos: $COPIA/modelos.txt"
      adb shell run-as "$APP_ID" ls -lR files/modelos > "$COPIA/modelos.txt" 2>/dev/null
    else
      if [ "$SIN_COPIA" != 1 ]; then
        echo "❌ La app instalada no es de pruebas: no se pueden guardar sus datos por cable. No se desinstala (usa --sin-copia si de verdad quieres perderlos)."
        exit 4
      fi
      echo "  (la app instalada no es de pruebas: se desinstala sin copia, como se ha pedido con --sin-copia)"
    fi
    echo "  Firma distinta: desinstalo la versión anterior y reinstalo."
    adb uninstall "$APP_ID" >/dev/null 2>&1; adb install -g "$APK" || INST="error"
  else
    echo "  Reintento la instalación…"; adb install -r -d -g "$APK" || INST="error"
  fi
fi
if [ "$INST" = "sí" ]; then
  if bash scripts/prueba_humo.sh "$APP_ID" "$FASE"; then HUMO="OK"; else HUMO="FALLO"; fi
fi
B=$(basename "$APK_REG")
if [ "$DEBUG" = 1 ]; then echo "(versión de pruebas: el registro se actualiza al instalar el APK principal)"
else sed -i "/| $B |/ s/| pendiente | pendiente |/| $INST | $HUMO |/" "$REG"; fi
echo "Instalado: $INST · Prueba de humo: $HUMO"
[ "$HUMO" = "OK" ]
