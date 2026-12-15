#pragma once
// FFT real de tamaño potencia de 2 (radix-2 iterativa sobre N/2 complejos).
#include <complex>
#include <vector>

namespace vozclara {

class FftReal {
public:
    explicit FftReal(int n);
    int tamano() const { return n_; }
    /** entrada: n reales → salida: n/2 + 1 bins complejos. */
    void directa(const float *entrada, std::complex<float> *salida);
    /** entrada: n/2 + 1 bins → salida: n reales (escalada por 1/n: directa + inversa = identidad). */
    void inversa(const std::complex<float> *entrada, float *salida);

private:
    void fftCompleja(std::complex<float> *datos, bool inversa);
    int n_, m_;
    std::vector<std::complex<float>> giros_;   // e^{-2πik/m}, k < m/2
    std::vector<std::complex<float>> girosR_;  // e^{-2πik/n}, k < n/2 (para separar la FFT real)
    std::vector<int> inversion_;
    std::vector<std::complex<float>> tmp_;
};

}  // namespace vozclara
