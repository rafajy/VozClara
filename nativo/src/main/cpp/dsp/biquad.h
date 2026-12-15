#pragma once
// Filtros biquad (fórmulas del «Audio EQ Cookbook» de R. Bristow-Johnson), en doble precisión interna.
#include <cmath>

namespace vozclara {

constexpr double kPi = 3.14159265358979323846;

enum class TipoBiquad { PasoBajo, PasoAlto, Pico, EstanteBajo, EstanteAlto, Notch, PasoBanda };

struct CoefBiquad {
    double b0 = 1, b1 = 0, b2 = 0, a1 = 0, a2 = 0;  // normalizados por a0

    static CoefBiquad disenar(TipoBiquad tipo, double fs, double f, double q, double gananciaDb = 0) {
        CoefBiquad c;
        const double nyq = fs * 0.5;
        if (f <= 0 || f >= nyq * 0.995) {
            // Fuera de rango: paso alto/notch/pico/banda sin efecto (identidad); paso bajo idem.
            return c;
        }
        const double w0 = 2 * kPi * f / fs;
        const double cw = std::cos(w0), sw = std::sin(w0);
        const double alpha = sw / (2 * q);
        const double A = std::pow(10.0, gananciaDb / 40.0);
        double b0, b1, b2, a0, a1, a2;
        switch (tipo) {
            case TipoBiquad::PasoBajo:
                b0 = (1 - cw) / 2; b1 = 1 - cw; b2 = (1 - cw) / 2; a0 = 1 + alpha; a1 = -2 * cw; a2 = 1 - alpha; break;
            case TipoBiquad::PasoAlto:
                b0 = (1 + cw) / 2; b1 = -(1 + cw); b2 = (1 + cw) / 2; a0 = 1 + alpha; a1 = -2 * cw; a2 = 1 - alpha; break;
            case TipoBiquad::Pico:
                b0 = 1 + alpha * A; b1 = -2 * cw; b2 = 1 - alpha * A; a0 = 1 + alpha / A; a1 = -2 * cw; a2 = 1 - alpha / A; break;
            case TipoBiquad::EstanteBajo: {
                const double s = 2 * std::sqrt(A) * alpha;
                b0 = A * ((A + 1) - (A - 1) * cw + s); b1 = 2 * A * ((A - 1) - (A + 1) * cw); b2 = A * ((A + 1) - (A - 1) * cw - s);
                a0 = (A + 1) + (A - 1) * cw + s; a1 = -2 * ((A - 1) + (A + 1) * cw); a2 = (A + 1) + (A - 1) * cw - s; break;
            }
            case TipoBiquad::EstanteAlto: {
                const double s = 2 * std::sqrt(A) * alpha;
                b0 = A * ((A + 1) + (A - 1) * cw + s); b1 = -2 * A * ((A - 1) + (A + 1) * cw); b2 = A * ((A + 1) + (A - 1) * cw - s);
                a0 = (A + 1) - (A - 1) * cw + s; a1 = 2 * ((A - 1) - (A + 1) * cw); a2 = (A + 1) - (A - 1) * cw - s; break;
            }
            case TipoBiquad::Notch:
                b0 = 1; b1 = -2 * cw; b2 = 1; a0 = 1 + alpha; a1 = -2 * cw; a2 = 1 - alpha; break;
            case TipoBiquad::PasoBanda:
            default:
                b0 = alpha; b1 = 0; b2 = -alpha; a0 = 1 + alpha; a1 = -2 * cw; a2 = 1 - alpha; break;
        }
        c.b0 = b0 / a0; c.b1 = b1 / a0; c.b2 = b2 / a0; c.a1 = a1 / a0; c.a2 = a2 / a0;
        return c;
    }

    /** Módulo de la respuesta en frecuencia (lineal) a la frecuencia f. */
    double respuesta(double fs, double f) const {
        const double w = 2 * kPi * f / fs;
        const double c1 = std::cos(w), s1 = std::sin(w), c2 = std::cos(2 * w), s2 = std::sin(2 * w);
        const double nr = b0 + b1 * c1 + b2 * c2, ni = -(b1 * s1 + b2 * s2);
        const double dr = 1 + a1 * c1 + a2 * c2, di = -(a1 * s1 + a2 * s2);
        return std::sqrt((nr * nr + ni * ni) / (dr * dr + di * di));
    }
};

/** Un biquad en forma directa II transpuesta (estado por canal). */
struct Biquad {
    CoefBiquad c;
    double z1 = 0, z2 = 0;
    inline float procesar(float xf) {
        const double x = xf;
        const double y = c.b0 * x + z1;
        z1 = c.b1 * x - c.a1 * y + z2;
        z2 = c.b2 * x - c.a2 * y;
        return float(y);
    }
};

inline double dbALineal(double db) { return std::pow(10.0, db / 20.0); }
inline double linealADb(double v) { return 20.0 * std::log10(v > 1e-12 ? v : 1e-12); }

}  // namespace vozclara
