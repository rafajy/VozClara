// Prueba manual de la cadena de «Mejorar automáticamente» sobre un .f32 mono: cadena_prueba <entrada.f32> <fs> <dir>
#include <cstdio>
#include <cstdlib>
#include <string>
#include <vector>
#include "dsp/tramos.h"
using namespace vozclara;
static void mostrar(const char *t, const Analisis &a) {
    std::printf("%s: LUFS %.1f, pico %.1f, ruido %.1f dB, voz %.1f, SNR %.1f, zumbido %.0f Hz (%.1f dB), sat %.2f%%, clics %.1f/min\n",
                t, a.lufs, a.picoDb, a.ruidoDb, a.vozDb, a.snrDb, a.zumbidoHz, a.zumbidoDb, a.saturacionPct, a.clicsPorMin);
}
int main(int argc, char **argv) {
    std::string in = argv[1]; double fs = atof(argv[2]); std::string d = argv[3];
    Analisis a; analizarArchivo(in.c_str(), fs, 1, -1, -1, a, nullptr); mostrar("antes", a);
    struct P { int t; std::vector<float> p; } c[] = {{DEHUM, {0, 4, 30}}, {PASO_ALTO, {80, 2}}, {RUIDO, {12, 1.5f, 0.5f}}, {REALCE, {0.3f}}, {NORMALIZAR, {0, -16, -1}}};
    std::string cur = in; int k = 0;
    for (auto &x : c) {
        std::string out = d + "/paso" + std::to_string(k++) + ".f32"; std::vector<int64_t> q;
        int r = aplicarOperacion(cur.c_str(), out.c_str(), fs, 1, x.t, x.p, -1, -1, 0, q, nullptr);
        if (r) { std::printf("error %d\n", r); return 1; }
        cur = out;
    }
    analizarArchivo(cur.c_str(), fs, 1, -1, -1, a, nullptr); mostrar("después", a);
    std::printf("%s\n", cur.c_str());
}
