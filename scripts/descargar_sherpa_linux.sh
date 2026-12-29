#!/usr/bin/env bash
# Descarga sherpa-onnx para Linux x86_64 (JNI + ONNX Runtime) para VozClara de escritorio y comprueba su SHA-256.
# Deja libsherpa-onnx-jni.so y libonnxruntime*.so en escritorio/libs/linux-x64 (no va en git: 45 MB comprimido).
set -euo pipefail
cd "$(dirname "$0")/.."
VERSION=2.0.4
SHA=d255f68767dcf16e39fda1b7608b2848f420502e494130ce76f99793b74657de
DESTINO="escritorio/libs/linux-x64"
MARCA="$DESTINO/.sherpa-$VERSION"
if [[ -f "$MARCA" ]]; then exit 0; fi
TMP="escritorio/build/descarga-sherpa"
rm -rf "$TMP"; mkdir -p "$TMP" "$DESTINO"
ARCHIVO="$TMP/sherpa.tar.bz2"
curl -fL --retry 3 -o "$ARCHIVO" "https://github.com/k2-fsa/sherpa-onnx/releases/download/v${VERSION}/sherpa-onnx-v${VERSION}-linux-x64-jni.tar.bz2"
echo "$SHA  $ARCHIVO" | sha256sum -c --quiet -
mkdir -p "$TMP/x"
tar -xjf "$ARCHIVO" -C "$TMP/x" --no-same-owner --no-same-permissions
find "$TMP/x" -type f \( -name 'libsherpa-onnx-jni.so' -o -name 'libonnxruntime*.so*' \) -exec cp -f {} "$DESTINO/" \;
ls "$DESTINO"/libsherpa-onnx-jni.so >/dev/null
touch "$MARCA"
rm -rf "$TMP"
echo "sherpa-onnx ${VERSION} para Linux en $DESTINO"
