#include "dsp/sonoridad.h"

#include <cmath>

namespace vozclara {

MedidorSonoridad::MedidorSonoridad(double fs, int canales) : canales_(canales) {
    // Ponderación K: estante alto (+4 dB, 1500 Hz) + paso alto (38 Hz, Q 0,5) — mismas fórmulas que la
    // norma para 48 kHz y válidas para otras frecuencias de muestreo.
    const CoefBiquad e = CoefBiquad::disenar(TipoBiquad::EstanteAlto, fs, 1500.0, 1.0 / std::sqrt(2.0), 4.0);
    const CoefBiquad h = CoefBiquad::disenar(TipoBiquad::PasoAlto, fs, 38.0, 0.5);
    estante_.resize(canales);
    pasoAlto_.resize(canales);
    for (int c = 0; c < canales; ++c) { estante_[c].c = e; pasoAlto_[c].c = h; }
    paso_ = int(std::lround(fs * 0.1));  // subbloques de 100 ms; un bloque = 4 subbloques
    tamBloque_ = paso_ * 4;
}

void MedidorSonoridad::anadir(const float *const *x, int n) {
    for (int i = 0; i < n; ++i) {
        double suma = 0;
        for (int c = 0; c < canales_; ++c) {
            const float v = x[c][i];
            const double a = std::fabs(double(v));
            if (a > pico_) pico_ = a;
            const double y = pasoAlto_[c].procesar(estante_[c].procesar(v));
            // Pesos de canal: 1,0 para L/R/C (los canales envolventes no se usan en voz).
            suma += y * y;
        }
        energiaSub_ += suma;
        if (++enSub_ == paso_) {
            acumSub_.push_back(energiaSub_);
            energiaSub_ = 0; enSub_ = 0;
            const size_t k = acumSub_.size();
            if (k >= 4) {
                const double e = (acumSub_[k - 1] + acumSub_[k - 2] + acumSub_[k - 3] + acumSub_[k - 4]) / tamBloque_;
                bloques_.push_back(e);
            }
        }
    }
}

double MedidorSonoridad::integrada() const {
    auto lufs = [](double e) { return -0.691 + 10.0 * std::log10(e > 1e-20 ? e : 1e-20); };
    double suma = 0; int n = 0;
    for (double e : bloques_) if (lufs(e) > -70.0) { suma += e; ++n; }
    if (n == 0) return -200.0;
    const double relativa = lufs(suma / n) - 10.0;
    suma = 0; n = 0;
    for (double e : bloques_) if (lufs(e) > -70.0 && lufs(e) > relativa) { suma += e; ++n; }
    if (n == 0) return -200.0;
    return lufs(suma / n);
}

}  // namespace vozclara
