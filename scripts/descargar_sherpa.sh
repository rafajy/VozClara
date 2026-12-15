#!/usr/bin/env bash
# Descarga la AAR de sherpa-onnx (VAD, y más adelante hablantes y mejora de voz) en app/libs y comprueba su SHA-256.
# No va en git por su tamaño (58 MB). La usan app/build.gradle.kts y scripts/compilar.sh.
set -euo pipefail
cd "$(dirname "$0")/.."
VERSION=2.0.4
SHA=1a0408dd0b315e20c2f7a340476c56e5581e923f44e0dc38e9f7750640905efc
DESTINO="app/libs/sherpa-onnx-${VERSION}.aar"
if [[ -f "$DESTINO" ]] && echo "$SHA  $DESTINO" | sha256sum -c --quiet - 2>/dev/null; then exit 0; fi
mkdir -p app/libs
curl -fL --retry 3 -o "$DESTINO.parcial" "https://github.com/k2-fsa/sherpa-onnx/releases/download/v${VERSION}/sherpa-onnx-${VERSION}.aar"
echo "$SHA  $DESTINO.parcial" | sha256sum -c --quiet -
mv "$DESTINO.parcial" "$DESTINO"
echo "sherpa-onnx ${VERSION} descargado en $DESTINO"
