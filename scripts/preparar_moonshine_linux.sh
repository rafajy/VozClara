#!/usr/bin/env bash
# Moonshine (texto en vivo) para VozClara de escritorio, Linux x86_64:
# - Descarga la biblioteca C oficial de la versión 0.1.6 (libmoonshine.so + su ONNX Runtime) y comprueba su SHA-256.
# - Compila la capa JNI de Android (moonshine-jni.cpp, mismo código y misma versión) para Linux, con un sustituto de
#   <android/log_macros.h> que escribe en stderr. Las clases Java son las de la AAR de Android (app/libs).
# Deja libmoonshine.so, libonnxruntime.so.1 y libmoonshine-jni.so en escritorio/libs/linux-x64 (no va en git).
set -euo pipefail
cd "$(dirname "$0")/.."
[ -f .entorno ] && source .entorno
VERSION=0.1.6
COMMIT=d8d8fa29d05ca67441a7719e70099f9f48917a93
SHA_LIB=0e6074838d47f174b0188533f1819d502f376e77dccb771df5c09380737b76ec
DESTINO="escritorio/libs/linux-x64"
MARCA="$DESTINO/.moonshine-$VERSION"
if [[ -f "$MARCA" ]]; then exit 0; fi
TMP="escritorio/build/descarga-moonshine"
if [ -d "$TMP" ]; then rm -r -- "$TMP"; fi
mkdir -p "$TMP/x" "$TMP/src/android" "$DESTINO"

curl -fsSL --retry 3 -o "$TMP/lib.tar.gz" "https://github.com/moonshine-ai/moonshine/releases/download/v${VERSION}/moonshine-voice-linux-x86_64.tar.gz"
echo "$SHA_LIB  $TMP/lib.tar.gz" | sha256sum -c --quiet -
tar -xzf "$TMP/lib.tar.gz" -C "$TMP/x" --no-same-owner --no-same-permissions

# Fuentes de la capa JNI, fijadas al commit de la versión y con su SHA-256.
while read -r sha ruta; do
  mkdir -p "$TMP/src/$(dirname "$ruta")"
  curl -fsSL --retry 3 -o "$TMP/src/$ruta" "https://raw.githubusercontent.com/moonshine-ai/moonshine/${COMMIT}/${ruta}"
  echo "$sha  $TMP/src/$ruta" | sha256sum -c --quiet -
done <<'LISTA'
5d21e752ecb54af057a1837a7180fe440ac7fbc0a9e59373021f42b8dc84ee8f language-bindings/android/moonshine-jni/moonshine-jni.cpp
a6497f1d022c300e5681f23d5a3b50ebf6dc8928ac48651fc63f0997c10850f5 core/third-party/utf-8/utf8.h
5d3a83927f2a13c9e74c9e10b9fed10de3983f2a55553af99cd592c609cd5a72 core/third-party/utf-8/utf8/checked.h
cf422d2e4750df58172de2a78d3e71d442d01482eb0df65f674d89ed8fe94610 core/third-party/utf-8/utf8/core.h
5991c5d6ac7f9a49dd330ce91205bc7e7078c15b52530390f536c0ae24cb95b1 core/third-party/utf-8/utf8/cpp11.h
17eb5080ea4e4c3f95cee913161857ca922ebeb2ae3ed0809e30c5ba7de27b16 core/third-party/utf-8/utf8/cpp17.h
f5ce243a0637c6331b9b7624c52386a9856714fd04787629bffb34a8fa3f87d3 core/third-party/utf-8/utf8/cpp20.h
28ec924fef9a5bb06e027633f1d1d5df6e4181545e922815777fa5b18476f59c core/third-party/utf-8/utf8/unchecked.h
LISTA

cat > "$TMP/src/android/log_macros.h" <<'H'
// Sustituto de <android/log_macros.h> para Linux: los avisos de la capa JNI van a stderr.
#pragma once
#include <cstdio>
#define ALOGE(...) (std::fprintf(stderr, "[" LOG_TAG "] " __VA_ARGS__), std::fputc('\n', stderr))
#define ALOGW(...) ALOGE(__VA_ARGS__)
#define ALOGI(...) ((void)0)
#define ALOGD(...) ((void)0)
#define ALOGV(...) ((void)0)
H

LIB="$TMP/x/moonshine-voice-linux-x86_64"
JDK="${JAVA_HOME:-$(dirname "$(dirname "$(readlink -f "$(command -v javac)")")")}"
g++ -std=c++17 -O2 -fPIC -shared -o "$TMP/libmoonshine-jni.so" \
  "$TMP/src/language-bindings/android/moonshine-jni/moonshine-jni.cpp" \
  -I"$TMP/src" -I"$LIB/include" -I"$TMP/src/core/third-party/utf-8" -I"$JDK/include" -I"$JDK/include/linux" \
  -L"$LIB/lib" -lmoonshine -Wl,-rpath,'$ORIGIN' -Wl,--no-undefined
cp -f "$LIB/lib/libmoonshine.so" "$LIB/lib/libonnxruntime.so.1" "$TMP/libmoonshine-jni.so" "$DESTINO/"
touch "$MARCA"
rm -r -- "$TMP"
echo "Moonshine ${VERSION} para Linux en $DESTINO"
