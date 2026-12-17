// Herramienta del PC (bloque 3, H1): segmenta un WAV de 16 kHz mono con la segmentación en C++ e imprime los tramos.
// g++ -std=c++17 -O2 -Inativo/src/main/cpp nativo/src/test/cpp/segmentar_pc.cpp nativo/src/main/cpp/hablantes/segmentacion.cpp -ldl
// Uso: a.out <libonnxruntime.so> <modelo.onnx> <audio.wav>
#include <chrono>
#include <cstdio>
#include <vector>
#include "hablantes/segmentacion.h"
using namespace vozclara;
int main(int, char **argv) {
    FILE *f = fopen(argv[3], "rb"); fseek(f, 0, SEEK_END); long b = ftell(f) - 44; fseek(f, 44, SEEK_SET);
    std::vector<int16_t> s(size_t(b / 2)); fread(s.data(), 2, s.size(), f); fclose(f);
    std::vector<float> x(s.size()); for (size_t i = 0; i < s.size(); ++i) x[i] = s[i] / 32768.0f;
    std::string e;
    auto t0 = std::chrono::steady_clock::now();
    auto seg = Segmentador::crear(argv[1], argv[2], 4, &e);
    if (!seg) { printf("error: %s\n", e.c_str()); return 1; }
    std::vector<TramoVoz> t;
    auto t1 = std::chrono::steady_clock::now();
    if (!seg->segmentar(x.data(), int64_t(x.size()), t, nullptr, &e)) { printf("error: %s\n", e.c_str()); return 1; }
    auto t2 = std::chrono::steady_clock::now();
    for (auto &v : t) printf("%.2f %.2f\n", v.inicio / 16000.0, v.fin / 16000.0);
    fprintf(stderr, "carga %.2f s · segmentación %.2f s · %zu tramos\n", std::chrono::duration<double>(t1 - t0).count(),
            std::chrono::duration<double>(t2 - t1).count(), t.size());
}
