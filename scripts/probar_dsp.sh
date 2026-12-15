#!/usr/bin/env bash
# Compila y ejecuta en el PC las pruebas del DSP en C++ (nativo/src/main/cpp/dsp) — no gasta compilación.
set -euo pipefail
RAIZ="$(cd "$(dirname "$0")/.." && pwd)"
SALIDA="$RAIZ/build/pruebas_dsp"
mkdir -p "$SALIDA"
CPP="$RAIZ/nativo/src/main/cpp"
g++ -std=c++17 -O2 -Wall -Wextra -I"$CPP" \
    "$RAIZ/nativo/src/test/cpp/pruebas_dsp.cpp" "$CPP/dsp/fft.cpp" "$CPP/dsp/sonoridad.cpp" "$CPP/dsp/efectos.cpp" "$CPP/dsp/tramos.cpp" \
    -o "$SALIDA/pruebas_dsp"
"$SALIDA/pruebas_dsp" "$SALIDA"
