#!/usr/bin/env bash
# Genera el APK (sin móvil) y cuenta la compilación. Máximo 40 (el usuario levantó el límite de 20 a 30 el 2026-12-17 y a 40 el 2026-12-23).
# Uso: scripts/compilar.sh <FASE> "<título>" [--release] [--reserva "motivo"]
set -uo pipefail
cd "$(dirname "$0")/.."
[ -f .entorno ] && . ./.entorno
LIMITE=40; REG=docs/REGISTRO_COMPILACIONES.md
FASE="${1:?Falta la fase}"; TITULO="${2:?Falta el título}"; shift 2
RELEASE=0; RESERVA=""
while [ $# -gt 0 ]; do case "$1" in --release) RELEASE=1 ;; --reserva) RESERVA="${2:-sin motivo}"; shift ;; esac; shift; done
CONT=$(grep -oE '^CONTADOR=[0-9]+' "$REG" | cut -d= -f2)
if [ "$CONT" -ge "$LIMITE" ]; then echo "❌ Límite de $LIMITE compilaciones alcanzado. No se compila." >&2; exit 2; fi
scripts/descargar_sherpa.sh || { echo "❌ No se pudo descargar sherpa-onnx." >&2; exit 1; }
scripts/preparar_moonshine.sh || { echo "❌ No se pudo preparar Moonshine." >&2; exit 1; }
if [ "$RELEASE" = 1 ]; then scripts/crear_firma.sh || { echo "❌ No se pudo crear la firma." >&2; exit 1; }; fi
TAREAS="assembleDebug"; [ "$RELEASE" = 1 ] && TAREAS="assembleDebug assembleRelease"
echo "▶ Compilando APK (fase $FASE)…"
if ! ./gradlew $TAREAS --stacktrace; then echo "❌ La compilación falló. No se cuenta." >&2; exit 1; fi
APK=$(ls -t app/build/outputs/apk/debug/*.apk 2>/dev/null | head -1)
APK_DEBUG="$APK"
if [ "$RELEASE" = 1 ]; then
  APK=$(ls -t app/build/outputs/apk/release/*.apk 2>/dev/null | grep -v unsigned | head -1)
  [ -f "$APK" ] || { echo "❌ No se encontró el APK release firmado." >&2; exit 1; }
  BT=$(ls -d "$ANDROID_HOME"/build-tools/* 2>/dev/null | sort -V | tail -1)
  if [ ! -x "$BT/apksigner" ]; then echo "⚠️  No se encontró apksigner: no se ha podido verificar la firma del APK release." >&2
  elif ! "$BT/apksigner" verify "$APK" >/dev/null 2>&1; then echo "❌ El APK release no está bien firmado." >&2; exit 1; fi
fi
[ -f "$APK" ] || { echo "❌ No se encontró el APK." >&2; exit 1; }
N=$((CONT + 1))
sed -i "s/^CONTADOR=$CONT/CONTADOR=$N/" "$REG"
mkdir -p entregas
DEST="entregas/VozClara_c$(printf %02d $N)_fase$FASE.apk"; cp "$APK" "$DEST"
echo "$DEST" > entregas/.ultimo_apk
rm -f entregas/.ultimo_apk_debug
if [ "$RELEASE" = 1 ] && [ -f "$APK_DEBUG" ]; then
  DEST_DEBUG="entregas/VozClara_c$(printf %02d $N)_fase${FASE}_debug.apk"; cp "$APK_DEBUG" "$DEST_DEBUG"
  echo "$DEST_DEBUG" > entregas/.ultimo_apk_debug
  echo "   (también la versión de pruebas: $DEST_DEBUG)"
fi
NOTA="$TITULO"; [ -n "$RESERVA" ] && NOTA="$TITULO — RESERVA: $RESERVA"
echo "| $N | $(date '+%Y-%m-%d %H:%M') | $FASE | $NOTA | $(basename "$DEST") | pendiente | pendiente |" >> "$REG"
echo "✅ Compilación $N/$LIMITE lista: $DEST (quedan $((LIMITE - N)))"
