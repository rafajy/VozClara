#include "dsp/fft.h"

#include <cmath>

namespace vozclara {

FftReal::FftReal(int n) : n_(n), m_(n / 2) {
    const double pi = 3.14159265358979323846;
    giros_.resize(m_ / 2 > 0 ? m_ / 2 : 1);
    for (int k = 0; k < m_ / 2; ++k) giros_[k] = std::polar(1.0f, float(-2 * pi * k / m_));
    girosR_.resize(m_);
    for (int k = 0; k < m_; ++k) girosR_[k] = std::polar(1.0f, float(-2 * pi * k / n_));
    inversion_.resize(m_);
    int bits = 0;
    while ((1 << bits) < m_) ++bits;
    for (int i = 0; i < m_; ++i) {
        int r = 0;
        for (int b = 0; b < bits; ++b) if (i & (1 << b)) r |= 1 << (bits - 1 - b);
        inversion_[i] = r;
    }
    tmp_.resize(m_);
}

void FftReal::fftCompleja(std::complex<float> *d, bool inversa) {
    for (int i = 0; i < m_; ++i) {
        const int j = inversion_[i];
        if (j > i) std::swap(d[i], d[j]);
    }
    for (int len = 2; len <= m_; len <<= 1) {
        const int paso = m_ / len;
        const int mitad = len / 2;
        for (int i = 0; i < m_; i += len) {
            for (int k = 0; k < mitad; ++k) {
                std::complex<float> w = giros_[k * paso];
                if (inversa) w = std::conj(w);
                const std::complex<float> u = d[i + k];
                const std::complex<float> v = d[i + k + mitad] * w;
                d[i + k] = u + v;
                d[i + k + mitad] = u - v;
            }
        }
    }
}

void FftReal::directa(const float *x, std::complex<float> *X) {
    for (int i = 0; i < m_; ++i) tmp_[i] = {x[2 * i], x[2 * i + 1]};
    fftCompleja(tmp_.data(), false);
    // Separación: Z[k] = E[k] + i·O[k] → X[k] = E[k] + W^k O[k]
    for (int k = 0; k <= m_; ++k) {
        const std::complex<float> zk = tmp_[k % m_];
        const std::complex<float> zc = std::conj(tmp_[(m_ - k) % m_]);
        const std::complex<float> e = 0.5f * (zk + zc);
        const std::complex<float> o = std::complex<float>(0, -0.5f) * (zk - zc);
        const std::complex<float> w = k < m_ ? girosR_[k] : std::complex<float>(-1, 0);
        X[k] = e + w * o;
    }
}

void FftReal::inversa(const std::complex<float> *X, float *x) {
    for (int k = 0; k < m_; ++k) {
        const std::complex<float> a = X[k];
        const std::complex<float> b = std::conj(X[m_ - k]);
        const std::complex<float> e = 0.5f * (a + b);
        const std::complex<float> o = 0.5f * (a - b) * std::conj(girosR_[k]);
        tmp_[k] = e + std::complex<float>(0, 1) * o;
    }
    fftCompleja(tmp_.data(), true);
    const float esc = 1.0f / float(m_);
    for (int i = 0; i < m_; ++i) {
        x[2 * i] = tmp_[i].real() * esc;
        x[2 * i + 1] = tmp_[i].imag() * esc;
    }
}

}  // namespace vozclara
