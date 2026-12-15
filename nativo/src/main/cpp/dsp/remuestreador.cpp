#include "dsp/remuestreador.h"

#include <algorithm>
#include <cmath>

namespace vozclara {
namespace {

double besselI0(double x) {
    double suma = 1.0, termino = 1.0, y = x * x / 4.0;
    for (int k = 1; k < 50; ++k) {
        termino *= y / (double(k) * double(k));
        suma += termino;
        if (termino < 1e-12 * suma) break;
    }
    return suma;
}

}  // namespace

Remuestreador::Remuestreador(int frecEntrada, int frecSalida) : fin_(frecEntrada), fout_(frecSalida) {
    const double razon = std::min(1.0, double(fout_) / double(fin_));
    corte_ = float(razon * 0.97);
    semiancho_ = int(std::ceil(16.0 / corte_));
    const double beta = 8.6, i0beta = besselI0(beta);
    const int n = semiancho_ * kResolucion + 2;
    tabla_.resize(n);
    for (int i = 0; i < n; ++i) {
        const double x = double(i) / kResolucion;
        const double r = x / semiancho_;
        if (r >= 1.0) { tabla_[i] = 0.f; continue; }
        const double arg = M_PI * corte_ * x;
        const double sinc = (x == 0.0) ? 1.0 : std::sin(arg) / arg;
        const double ventana = besselI0(beta * std::sqrt(1.0 - r * r)) / i0beta;
        tabla_[i] = float(corte_ * sinc * ventana);
    }
}

float Remuestreador::muestra(int64_t indice) const {
    if (indice < base_ || indice >= recibidas_) return 0.f;
    return buf_[size_t(indice - base_)];
}

void Remuestreador::calcularHasta(int64_t limiteEntrada, uint64_t tope, std::vector<float> &salida) {
    while (siguiente_ < tope) {
        const uint64_t num = siguiente_ * uint64_t(fin_);
        const int64_t entero = int64_t(num / uint64_t(fout_));
        const double frac = double(num % uint64_t(fout_)) / double(fout_);
        if (entero + semiancho_ >= limiteEntrada) break;
        double acc = 0.0;
        for (int64_t j = entero - semiancho_ + 1; j <= entero + semiancho_; ++j) {
            const double x = std::fabs(double(entero - j) + frac);
            const double pos = x * kResolucion;
            const int i = int(pos);
            if (i + 1 >= int(tabla_.size())) continue;
            const float t = float(pos - i);
            const float h = tabla_[i] + (tabla_[i + 1] - tabla_[i]) * t;
            acc += double(muestra(j)) * h;
        }
        salida.push_back(float(acc));
        ++siguiente_;
    }
    // Descarta lo que ya no hará falta.
    const uint64_t num = siguiente_ * uint64_t(fin_);
    const int64_t primeraNecesaria = int64_t(num / uint64_t(fout_)) - semiancho_ + 1;
    if (primeraNecesaria > base_) {
        const size_t quitar = size_t(std::min<int64_t>(primeraNecesaria - base_, int64_t(buf_.size())));
        buf_.erase(buf_.begin(), buf_.begin() + quitar);
        base_ += int64_t(quitar);
    }
}

void Remuestreador::procesar(const float *entrada, size_t n, std::vector<float> &salida) {
    buf_.insert(buf_.end(), entrada, entrada + n);
    recibidas_ += int64_t(n);
    calcularHasta(recibidas_, UINT64_MAX, salida);
}

void Remuestreador::terminar(std::vector<float> &salida) {
    // Total de salida = ceil(recibidas * fout / fin).
    const uint64_t total = (uint64_t(recibidas_) * uint64_t(fout_) + uint64_t(fin_) - 1) / uint64_t(fin_);
    // Con ceros a la derecha (muestra() devuelve 0 fuera de rango) se calculan todas las pendientes.
    calcularHasta(INT64_MAX / 4, total, salida);
}

}  // namespace vozclara
