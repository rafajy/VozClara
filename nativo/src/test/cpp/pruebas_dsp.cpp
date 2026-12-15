// Pruebas del DSP de VozClara en el PC (se compilan con g++; ver scripts/probar_dsp.sh).
#include <algorithm>
#include <cmath>
#include <complex>
#include <cstdio>
#include <cstdlib>
#include <random>
#include <string>
#include <vector>

#include "dsp/biquad.h"
#include "dsp/efectos.h"
#include "dsp/fft.h"
#include "dsp/sonoridad.h"
#include "dsp/tramos.h"

using namespace vozclara;

static int fallos = 0, pruebas = 0;
#define COMPROBAR(cond, ...) do { ++pruebas; if (!(cond)) { ++fallos; std::printf("  ✗ %s:%d ", __FILE__, __LINE__); std::printf(__VA_ARGS__); std::printf("\n"); } } while (0)

static const double FS = 48000;
static std::string dir;

static std::vector<float> seno(double f, double amp, double seg, double fs = FS) {
    std::vector<float> v(size_t(seg * fs));
    for (size_t i = 0; i < v.size(); ++i) v[i] = float(amp * std::sin(2 * kPi * f * i / fs));
    return v;
}
static double rms(const std::vector<float> &v, size_t a, size_t b) {
    double s = 0; for (size_t i = a; i < b; ++i) s += double(v[i]) * v[i];
    return std::sqrt(s / double(b - a));
}
static void escribir(const std::string &r, const std::vector<float> &v) {
    FILE *f = std::fopen(r.c_str(), "wb"); std::fwrite(v.data(), 4, v.size(), f); std::fclose(f);
}
static std::vector<float> leer(const std::string &r) {
    FILE *f = std::fopen(r.c_str(), "rb"); std::fseek(f, 0, SEEK_END); long n = std::ftell(f) / 4; std::fseek(f, 0, SEEK_SET);
    std::vector<float> v(static_cast<size_t>(n)); size_t got = std::fread(v.data(), 4, size_t(n), f); std::fclose(f); v.resize(got); return v;
}
/** Aplica un efecto a todo un vector mono (con compensación de latencia, vía archivo). */
static std::vector<float> aplicarMono(const std::vector<float> &x, int tipo, std::vector<float> p, int64_t a = -1, int64_t b = -1, int fundido = 960,
                                      std::vector<int64_t> *quitados = nullptr) {
    escribir(dir + "/e.f32", x);
    std::vector<int64_t> q;
    const int r = aplicarOperacion((dir + "/e.f32").c_str(), (dir + "/s.f32").c_str(), FS, 1, tipo, p, a, b, fundido, q, nullptr);
    COMPROBAR(r == TRAMO_OK, "aplicarOperacion(%d) devolvió %d", tipo, r);
    if (quitados) *quitados = q;
    return leer(dir + "/s.f32");
}

static void pruebaFft() {
    FftReal fft(1024);
    std::vector<float> x(1024), y(1024);
    std::mt19937 g(1); std::normal_distribution<float> d;
    for (auto &v : x) v = d(g);
    std::vector<std::complex<float>> X(513);
    fft.directa(x.data(), X.data());
    // Comparación con la DFT directa en algunos bins.
    double err = 0;
    for (int k : {0, 1, 7, 100, 511, 512}) {
        std::complex<double> s = 0;
        for (int n = 0; n < 1024; ++n) s += double(x[n]) * std::polar(1.0, -2 * kPi * k * n / 1024);
        err = std::max(err, std::abs(s - std::complex<double>(X[k])));
    }
    COMPROBAR(err < 1e-2, "FFT difiere de la DFT: %g", err);
    fft.inversa(X.data(), y.data());
    double e2 = 0; for (int i = 0; i < 1024; ++i) e2 = std::max(e2, double(std::fabs(x[i] - y[i])));
    COMPROBAR(e2 < 1e-4, "FFT ida y vuelta: %g", e2);
}

static void pruebaFiltros() {
    // Respuesta teórica de los biquads.
    auto hp = CoefBiquad::disenar(TipoBiquad::PasoAlto, FS, 100, 0.7071);
    COMPROBAR(std::fabs(linealADb(hp.respuesta(FS, 100)) + 3.01) < 0.1, "paso alto −3 dB en el corte: %.2f", linealADb(hp.respuesta(FS, 100)));
    COMPROBAR(linealADb(hp.respuesta(FS, 25)) < -23, "paso alto a 25 Hz: %.2f", linealADb(hp.respuesta(FS, 25)));
    COMPROBAR(std::fabs(linealADb(hp.respuesta(FS, 2000))) < 0.05, "paso alto en banda pasante");
    auto lp = CoefBiquad::disenar(TipoBiquad::PasoBajo, FS, 4000, 0.7071);
    COMPROBAR(std::fabs(linealADb(lp.respuesta(FS, 4000)) + 3.01) < 0.1, "paso bajo −3 dB");
    COMPROBAR(linealADb(lp.respuesta(FS, 16000)) < -18, "paso bajo a 16 kHz: %.2f", linealADb(lp.respuesta(FS, 16000)));
    auto pk = CoefBiquad::disenar(TipoBiquad::Pico, FS, 1000, 1.4, 6);
    COMPROBAR(std::fabs(linealADb(pk.respuesta(FS, 1000)) - 6) < 0.05, "pico +6 dB en el centro: %.2f", linealADb(pk.respuesta(FS, 1000)));
    COMPROBAR(std::fabs(linealADb(pk.respuesta(FS, 10000))) < 0.3, "pico lejos del centro");
    // Medido sobre señal: paso alto de 4.º orden a 80 Hz.
    auto bajo = aplicarMono(seno(30, 0.5, 2), PASO_ALTO, {80, 4});
    auto alto = aplicarMono(seno(1000, 0.5, 2), PASO_ALTO, {80, 4});
    const double atBajo = linealADb(rms(bajo, 48000, 96000) / rms(seno(30, 0.5, 2), 48000, 96000));
    const double atAlto = linealADb(rms(alto, 48000, 96000) / rms(seno(1000, 0.5, 2), 48000, 96000));
    COMPROBAR(atBajo < -30, "paso alto 4.º orden a 30 Hz: %.1f dB", atBajo);
    COMPROBAR(std::fabs(atAlto) < 0.1, "paso alto a 1 kHz: %.2f dB", atAlto);
    // EQ gráfico: +6 dB en la banda de 1 kHz.
    std::vector<float> eq(10, 0.0f); eq[5] = 6;
    auto e = aplicarMono(seno(1000, 0.1, 1), EQ_GRAFICO, eq);
    const double gEq = linealADb(rms(e, 24000, 48000) / rms(seno(1000, 0.1, 1), 24000, 48000));
    COMPROBAR(std::fabs(gEq - 6) < 0.3, "EQ 1 kHz +6 dB: %.2f", gEq);
}

static void pruebaNotch() {
    // Notch fijo a 50 Hz: atenúa > 30 dB (régimen permanente).
    auto x = seno(50, 0.5, 3);
    auto y = aplicarMono(x, DEHUM, {50, 4, 30});
    const double at = linealADb(rms(y, 96000, 144000) / rms(x, 96000, 144000));
    COMPROBAR(at < -30, "notch 50 Hz atenúa %.1f dB (debe ser < −30)", at);
    // Una voz (1 kHz) no se toca.
    auto v = seno(1000, 0.3, 3);
    auto vy = aplicarMono(v, DEHUM, {50, 4, 30});
    COMPROBAR(std::fabs(linealADb(rms(vy, 96000, 144000) / rms(v, 96000, 144000))) < 0.1, "notch no debe tocar 1 kHz");
    // Detección automática de 60 Hz en ruido.
    std::mt19937 g(2); std::normal_distribution<float> d(0, 0.05f);
    auto h = seno(60, 0.05, 6);
    for (auto &s : h) s += d(g);
    DetectorZumbido det(FS);
    det.anadir(h.data(), int(h.size()));
    double prom = 0;
    COMPROBAR(det.frecuencia(&prom) == 60, "detector de zumbido: %.0f Hz (%.1f dB)", det.frecuencia(), prom);
    auto hy = aplicarMono(h, DEHUM, {0, 4, 30});
    DetectorZumbido det2(FS);
    det2.anadir(hy.data() + 48000, int(hy.size()) - 48000);
    COMPROBAR(det2.frecuencia() == 0, "zumbido automático quitado");
    std::mt19937 g2(3);
    auto ruido = std::vector<float>(size_t(FS * 5));
    for (auto &s : ruido) s = d(g2);
    DetectorZumbido det3(FS);
    det3.anadir(ruido.data(), int(ruido.size()));
    COMPROBAR(det3.frecuencia() == 0, "sin zumbido en ruido blanco");
}

static void pruebaSonoridad() {
    // Seno de 997 Hz a −20 dBFS de pico en un canal → −23,0 LUFS (BS.1770: 0 dBFS → −3,01).
    auto x = seno(997, 0.1, 10);
    MedidorSonoridad m(FS, 1);
    const float *p[1] = {x.data()};
    m.anadir(p, int(x.size()));
    COMPROBAR(std::fabs(m.integrada() + 23.01) < 0.5, "LUFS de referencia: %.2f (esperado −23,0)", m.integrada());
    // También a 44,1 kHz.
    auto x2 = seno(997, 0.1, 10, 44100);
    MedidorSonoridad m2(44100, 1);
    const float *p2[1] = {x2.data()};
    m2.anadir(p2, int(x2.size()));
    COMPROBAR(std::fabs(m2.integrada() + 23.01) < 0.5, "LUFS a 44,1 kHz: %.2f", m2.integrada());
    // Estéreo con la misma señal en los dos canales: +3 dB.
    MedidorSonoridad m3(FS, 2);
    const float *p3[2] = {x.data(), x.data()};
    m3.anadir(p3, int(x.size()));
    COMPROBAR(std::fabs(m3.integrada() + 20.0) < 0.5, "LUFS estéreo: %.2f", m3.integrada());
    // Normalizar a −16 LUFS.
    auto y = aplicarMono(x, NORMALIZAR, {0, -16, -1});
    MedidorSonoridad m4(FS, 1);
    const float *p4[1] = {y.data()};
    m4.anadir(p4, int(y.size()));
    COMPROBAR(std::fabs(m4.integrada() + 16) < 0.5, "normalizado a %.2f LUFS (esperado −16)", m4.integrada());
    double pico = 0; for (float v : y) pico = std::max(pico, double(std::fabs(v)));
    COMPROBAR(linealADb(pico) <= -0.99, "techo de −1 dBFS: pico %.2f", linealADb(pico));
    // Normalizar por pico a −3 dBFS.
    auto z = aplicarMono(x, NORMALIZAR, {1, -3, 0});
    double pz = 0; for (float v : z) pz = std::max(pz, double(std::fabs(v)));
    COMPROBAR(std::fabs(linealADb(pz) + 3) < 0.05, "pico normalizado: %.2f", linealADb(pz));
}

static void pruebaTramos() {
    std::mt19937 g(4); std::normal_distribution<float> d(0, 0.1f);
    std::vector<float> x(size_t(FS * 4));
    for (size_t i = 0; i < x.size(); ++i) x[i] = d(g) * 0.5f + float(0.2 * std::sin(2 * kPi * 440 * i / FS));
    const int64_t a = 48000, b = 96000;
    // Ganancia +6 dB solo en [1 s, 2 s) con fundidos de 20 ms.
    auto y = aplicarMono(x, GANANCIA, {6}, a, b, 960);
    COMPROBAR(y.size() == x.size(), "misma duración");
    bool fuera = true;
    for (size_t i = 0; i < x.size(); ++i) if ((int64_t(i) < a || int64_t(i) >= b) && y[i] != x[i]) { fuera = false; break; }
    COMPROBAR(fuera, "fuera del tramo el audio es idéntico");
    double maxErr = 0;
    for (int64_t i = a + 960; i < b - 960; ++i) maxErr = std::max(maxErr, double(std::fabs(y[size_t(i)] - x[size_t(i)] * 1.99526f)));
    COMPROBAR(maxErr < 1e-5, "dentro del tramo ×2: error %g", maxErr);
    // Sin saltos en los bordes: el mayor salto entre muestras no supera al de la señal ganada.
    double saltoX = 0, saltoBorde = 0;
    for (size_t i = 1; i < x.size(); ++i) saltoX = std::max(saltoX, double(std::fabs(x[i] - x[i - 1])) * 1.99526);
    for (int64_t c : {a, b}) for (int64_t i = c - 1100; i < c + 1100; ++i) saltoBorde = std::max(saltoBorde, double(std::fabs(y[size_t(i)] - y[size_t(i - 1)])));
    COMPROBAR(saltoBorde <= saltoX * 1.05, "salto en los bordes %.4f > %.4f", saltoBorde, saltoX);
    // Efectos con latencia: deben salir alineados (limitador por encima de la señal = identidad; STFT neutra).
    auto lim = aplicarMono(x, LIMITADOR, {0, 50}, a, b, 960);
    double eLim = 0; for (size_t i = 0; i < x.size(); ++i) eLim = std::max(eLim, double(std::fabs(lim[i] - x[i])));
    COMPROBAR(lim.size() == x.size() && eLim < 1e-6, "limitador neutro alineado: error %g", eLim);
    auto rev = aplicarMono(x, REVERB, {0.5f, 50, 0, 12}, a, b, 960);
    double eRev = 0; for (size_t i = 0; i < x.size(); ++i) eRev = std::max(eRev, double(std::fabs(rev[i] - x[i])));
    COMPROBAR(rev.size() == x.size() && eRev < 1e-4, "STFT neutra alineada: error %g", eRev);
    auto todo = aplicarMono(x, REVERB, {0.5f, 50, 0, 12});
    double eTodo = 0; for (size_t i = 0; i < x.size(); ++i) eTodo = std::max(eTodo, double(std::fabs(todo[i] - x[i])));
    COMPROBAR(todo.size() == x.size() && eTodo < 1e-4, "STFT neutra en todo el audio: error %g", eTodo);
    auto cl = aplicarMono(x, DECLICK, {12, 1}, a, b, 960);
    COMPROBAR(cl.size() == x.size(), "de-click mantiene la duración");
    // Fundidos solo en el ámbito.
    auto fu = aplicarMono(x, FUNDIDOS, {500, 500}, a, b);
    COMPROBAR(fu[size_t(a)] == 0.0f || std::fabs(fu[size_t(a)]) < 1e-3, "fundido de entrada empieza en silencio");
    COMPROBAR(fu[size_t(a - 1)] == x[size_t(a - 1)] && fu[size_t(b)] == x[size_t(b)], "fundidos no tocan fuera del ámbito");
}

static void pruebaDuracion() {
    std::vector<float> x(size_t(FS * 4));
    for (size_t i = 0; i < x.size(); ++i) x[i] = float(0.3 * std::sin(2 * kPi * 300 * i / FS));
    std::vector<int64_t> q;
    auto y = aplicarMono(x, CORTAR, {}, 48000, 96000, 0, &q);
    COMPROBAR(y.size() == x.size() - 48000, "cortar 1 s: %zu", y.size());
    COMPROBAR(q.size() == 2 && q[0] == 48000 && q[1] == 96000, "mapa de cortar");
    auto r = aplicarMono(x, RECORTAR, {}, 48000, 96000, 0, &q);
    COMPROBAR(r.size() == 48000, "recortar deja 1 s: %zu", r.size());
    COMPROBAR(q.size() == 4, "recortar quita dos intervalos");
    // Tono 1 s + silencio 3 s + tono 1 s → quita 3 s − 0,3 s.
    std::vector<float> s(size_t(FS * 5), 0.0f);
    std::mt19937 g(5); std::normal_distribution<float> d(0, 0.0005f);
    for (size_t i = 0; i < s.size(); ++i) {
        const double t = i / FS;
        s[i] = d(g) + ((t < 1 || t >= 4) ? float(0.3 * std::sin(2 * kPi * 300 * t)) : 0.0f);
    }
    auto z = aplicarMono(s, RECORTAR_SILENCIOS, {0, 1000, 300}, -1, -1, 0, &q);
    COMPROBAR(q.size() == 2, "un silencio detectado (%zu)", q.size() / 2);
    if (q.size() == 2) {
        COMPROBAR(std::llabs(q[0] - int64_t(1.15 * FS)) < 960 && std::llabs(q[1] - int64_t(3.85 * FS)) < 960,
                  "silencio quitado %.3f–%.3f s", q[0] / FS, q[1] / FS);
        COMPROBAR(int64_t(z.size()) == int64_t(s.size()) - (q[1] - q[0]), "duración tras quitar silencios");
    }
    // Sin saltos en la unión del corte.
    double salto = 0;
    for (size_t i = 1; i < y.size(); ++i) salto = std::max(salto, double(std::fabs(y[i] - y[i - 1])));
    COMPROBAR(salto < 0.3 * 2 * kPi * 300 / FS * 1.5, "salto en la unión del corte: %.4f", salto);
}

static void pruebaReparaciones() {
    // Ruido: tono intermitente + ruido blanco; los huecos deben bajar > 6 dB y el tono casi no.
    std::mt19937 g(6); std::normal_distribution<float> d(0, 0.02f);
    std::vector<float> x(size_t(FS * 6));
    for (size_t i = 0; i < x.size(); ++i) {
        const double t = i / FS;
        const bool voz = std::fmod(t, 2.0) < 1.0;
        x[i] = d(g) + (voz ? float(0.3 * std::sin(2 * kPi * 500 * t)) : 0.0f);
    }
    auto y = aplicarMono(x, RUIDO, {15, 1.5f, 0.5f});
    const double hueco = linealADb(rms(y, size_t(3.2 * FS), size_t(3.8 * FS)) / rms(x, size_t(3.2 * FS), size_t(3.8 * FS)));
    const double tono = linealADb(rms(y, size_t(4.2 * FS), size_t(4.8 * FS)) / rms(x, size_t(4.2 * FS), size_t(4.8 * FS)));
    COMPROBAR(hueco < -6, "reducción de ruido en los huecos: %.1f dB", hueco);
    COMPROBAR(tono > -1.5, "el tono se conserva: %.1f dB", tono);
    // Clics: seno con impulsos.
    auto limpio = seno(440, 0.3, 2);
    auto sucio = limpio;
    for (size_t k = 5000; k < sucio.size(); k += 9000) { sucio[k] += 0.5f; sucio[k + 1] -= 0.4f; }
    auto rep = aplicarMono(sucio, DECLICK, {10, 1});
    double errAntes = 0, errDespues = 0;
    for (size_t i = 0; i < limpio.size(); ++i) {
        errAntes = std::max(errAntes, double(std::fabs(sucio[i] - limpio[i])));
        errDespues = std::max(errDespues, double(std::fabs(rep[i] - limpio[i])));
    }
    COMPROBAR(errDespues < errAntes * 0.2, "de-click: error %.3f → %.3f", errAntes, errDespues);
    // Saturación: seno recortado a 0,6.
    auto orig = seno(200, 0.9, 1);
    auto rec = orig;
    for (auto &v : rec) v = std::clamp(v, -0.6f, 0.6f);
    Analizador an(FS, 1);
    const float *pr[1] = {rec.data()};
    an.anadir(pr, int(rec.size()));
    const Analisis res = an.resultado();
    COMPROBAR(res.saturacionPct > 5, "análisis detecta saturación: %.1f %%", res.saturacionPct);
    auto dc = aplicarMono(rec, DECLIP, {0});
    double eAntes = 0, eDespues = 0;
    for (size_t i = 2000; i < 46000; ++i) { eAntes += std::pow(rec[i] - orig[i], 2); eDespues += std::pow(dc[i] - orig[i], 2); }
    COMPROBAR(eDespues < eAntes * 0.5, "de-clip acerca al original: %.3f → %.3f", eAntes, eDespues);
    // Análisis de una señal limpia: sin saturación ni zumbido; ruido y voz razonables.
    Analizador an2(FS, 1);
    const float *px[1] = {x.data()};
    an2.anadir(px, int(x.size()));
    const Analisis r2 = an2.resultado();
    COMPROBAR(r2.saturacionPct < 0.01 && r2.zumbidoHz == 0, "análisis limpio: sat %.2f %%, zumbido %.0f", r2.saturacionPct, r2.zumbidoHz);
    COMPROBAR(r2.snrDb > 15 && r2.ruidoDb < -30, "análisis: ruido %.1f dB, SNR %.1f dB", r2.ruidoDb, r2.snrDb);
    // Compresor: −10 dB sobre el umbral con relación 4 → reduce ≈ 7,5 dB.
    auto fuerte = seno(1000, 1.0, 2);
    auto comp = aplicarMono(fuerte, COMPRESOR, {-13, 4, 5, 100, 0, 0});
    const double gr = linealADb(rms(comp, 48000, 96000) / rms(fuerte, 48000, 96000));
    COMPROBAR(gr < -5 && gr > -10, "compresor: %.1f dB", gr);
    // Limitador: nunca supera el techo.
    auto lim = aplicarMono(fuerte, LIMITADOR, {-6, 50});
    double pk = 0; for (float v : lim) pk = std::max(pk, double(std::fabs(v)));
    COMPROBAR(linealADb(pk) <= -5.99, "limitador: pico %.2f dBFS", linealADb(pk));
    // Realce y de-esser no rompen la señal.
    auto re = aplicarMono(seno(1000, 0.2, 1), REALCE, {0.6f});
    COMPROBAR(re.size() == 48000 && std::isfinite(re[30000]), "realce de voz");
    auto pu = aplicarMono(x, PUERTA, {-20, 30, 2, 50, 100});
    COMPROBAR(linealADb(rms(pu, size_t(3.6 * FS), size_t(3.95 * FS)) / rms(x, size_t(3.6 * FS), size_t(3.95 * FS))) < -20, "puerta cierra los huecos: %.1f dB", linealADb(rms(pu, size_t(3.6 * FS), size_t(3.95 * FS)) / rms(x, size_t(3.6 * FS), size_t(3.95 * FS))));
}

int main(int argc, char **argv) {
    dir = argc > 1 ? argv[1] : "/tmp";
    pruebaFft();
    pruebaFiltros();
    pruebaNotch();
    pruebaSonoridad();
    pruebaTramos();
    pruebaDuracion();
    pruebaReparaciones();
    std::printf("Pruebas DSP: %d comprobaciones, %d fallos\n", pruebas, fallos);
    return fallos == 0 ? 0 : 1;
}

