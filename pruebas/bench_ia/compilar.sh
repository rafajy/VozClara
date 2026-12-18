#!/usr/bin/env bash
# Compila el banco de pruebas de la IA para arm64 (no es una compilación de la app: no cuenta en el presupuesto).
# Deja en build/bench_ia/ el ejecutable, libonnxruntime.so de sherpa-onnx y los modelos que se medirán.
set -euo pipefail
RAIZ="$(cd "$(dirname "$0")/../.." && pwd)"
source "$RAIZ/.entorno"
NDK="${ANDROID_NDK_HOME:-$ANDROID_HOME/ndk/$(grep '^NDK=' "$RAIZ/app-config/versiones_sdk.txt" | cut -d= -f2)}"
CXX="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android29-clang++"
SALIDA="$RAIZ/build/bench_ia"
mkdir -p "$SALIDA"
"$CXX" -O2 -std=c++17 -static-libstdc++ -I "$RAIZ/nativo/src/main/cpp/ort" "$RAIZ/pruebas/bench_ia/bench_mejora.cpp" -o "$SALIDA/bench_mejora" -ldl
unzip -o -q -j "$RAIZ/app/libs/sherpa-onnx-2.0.4.aar" 'jni/arm64-v8a/libonnxruntime.so' -d "$SALIDA"
echo "Listo: $SALIDA"
