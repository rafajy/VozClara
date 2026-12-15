#pragma once
// Medidor de sonoridad integrada (ITU-R BS.1770-4 / EBU R128): ponderación K, bloques de 400 ms con
// solape del 75 %, puerta absoluta de −70 LUFS y relativa de −10 LU.
#include <vector>

#include "dsp/biquad.h"

namespace vozclara {

class MedidorSonoridad {
public:
    MedidorSonoridad(double fs, int canales);
    /** Muestras planas por canal. */
    void anadir(const float *const *canales, int n);
    /** Sonoridad integrada en LUFS (−inf → −200 si no hay bloques por encima de la puerta absoluta). */
    double integrada() const;
    double picoMuestra() const { return pico_; }

private:
    int canales_;
    int tamBloque_, paso_;
    std::vector<Biquad> estante_, pasoAlto_;
    std::vector<double> acumSub_;          // energía por subbloque de 100 ms (suma de canales)
    double energiaSub_ = 0;
    int enSub_ = 0;
    std::vector<double> bloques_;          // energía media de cada bloque de 400 ms
    double pico_ = 0;
};

}  // namespace vozclara
