#!/usr/bin/env bash
# Genera el APK (sin móvil) y cuenta la compilación. Máximo 20.
# Uso: scripts/compilar.sh <FASE> "<título>" [--release] [--reserva "motivo"]
set -uo pipefail
cd "$(dirname "$0")/.."
[ -f .entorno ] && . ./.entorno
LIMITE=20; REG=docs/REGISTRO_COMPILACIONES.md
FASE="${1:?Falta la fase}"; TITULO="${2:?Falta el título}"; shift 2
RELEASE=0; RESERVA=""
while [ $# -gt 0 ]; do case "$1" in --release) RELEASE=1 ;; --reserva) RESERVA="${2:-sin motivo}"; shift ;; esac; shift; done
CONT=$(grep -oE '^CONTADOR=[0-9]+' "$REG" | cut -d= -f2)
if [ "$CONT" -ge "$LIMITE" ]; then echo "❌ Límite de $LIMITE compilaciones alcanzado. No se compila." >&2; exit 2; fi
scripts/descargar_sherpa.sh || { echo "❌ No se pudo descargar sherpa-onnx." >&2; exit 1; }
TAREAS="assembleDebug"; [ "$RELEASE" = 1 ] && TAREAS="assembleDebug assembleRelease"
echo "▶ Compilando APK (fase $FASE)…"
if ! ./gradlew $TAREAS --stacktrace; then echo "❌ La compilación falló. No se cuenta." >&2; exit 1; fi
APK=$(ls -t app/build/outputs/apk/debug/*.apk 2>/dev/null | head -1)
[ "$RELEASE" = 1 ] && APK=$(ls -t app/build/outputs/apk/release/*.apk 2>/dev/null | head -1)
[ -f "$APK" ] || { echo "❌ No se encontró el APK." >&2; exit 1; }
N=$((CONT + 1))
sed -i "s/^CONTADOR=$CONT/CONTADOR=$N/" "$REG"
mkdir -p entregas
DEST="entregas/VozClara_c$(printf %02d $N)_fase$FASE.apk"; cp "$APK" "$DEST"
echo "$DEST" > entregas/.ultimo_apk
NOTA="$TITULO"; [ -n "$RESERVA" ] && NOTA="$TITULO — RESERVA: $RESERVA"
echo "| $N | $(date '+%Y-%m-%d %H:%M') | $FASE | $NOTA | $(basename "$DEST") | pendiente | pendiente |" >> "$REG"
echo "✅ Compilación $N/$LIMITE lista: $DEST (quedan $((LIMITE - N)))"
