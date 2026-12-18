#pragma once
// DPDFNet (mejora de voz por IA) ejecutado directamente con ONNX Runtime (corrección 9). Reproduce lo que hace
// sherpa-onnx 2.0.4 (`offline-speech-denoiser-dpdfnet-impl.h` + STFT de kaldi-native-fbank 1.23.3): STFT centrada con
// relleno por reflexión y ventana Vorbis, una llamada al modelo por trama con su estado, límite de atenuación con 4
// tramas de retardo, ISTFT por solape y suma y desplazamiento de 2 ventanas. Diferencia: N redes que comparten los
// pesos preempaquetados (CreateSessionWithPrepackedWeightsContainer). En el móvil (banco de pruebas, bloque 7) 4 redes
// con pesos compartidos rinden como 6–8 con pesos propios: la red está limitada por la memoria, no por el cálculo.
#include <cstdint>
#include <memory>
#include <string>
#include <vector>

namespace vozclara {

class DpdfNet {
public:
    /** Carga ONNX Runtime ([libOrt], ya cargada por sherpa-onnx) y [redes] sesiones de 1 hilo; null y [error] si falla. */
    static std::unique_ptr<DpdfNet> crear(const char *libOrt, const char *modelo, int redes, std::string *error);
    ~DpdfNet();

    int redes() const;
    int frecuencia() const;

    /**
     * Mejora [x] ([n] muestras a [frecuencia]) con la red [red] (cada red, de un solo hilo a la vez). [limiteDb]: atenuación
     * máxima (0 = sin límite). [y] recibe tantas muestras como da sherpa: n redondeado hacia abajo al salto de trama.
     */
    bool procesar(int red, const float *x, int64_t n, float limiteDb, std::vector<float> &y, std::string *error);

private:
    DpdfNet() = default;
    struct Impl;
    std::unique_ptr<Impl> d_;
};

/**
 * Corrección 9: mejora estéreo con una sola pasada de la red. [mezcla] es la media de los canales, [mejorada] la salida
 * de la red para ella (misma longitud y alineada); devuelve [canal] con la ganancia por banda y trama que la red aplicó
 * a la mezcla (|mejorada| / |mezcla|, como mucho 1), con STFT de raíz de Hann al 50 % (reconstrucción exacta). Con el
 * mismo hablante en los dos canales queda ≈1,5 dB por debajo de pasar la red por cada canal, a mitad de cálculo; con un
 * hablante distinto en cada canal, ≈5 dB: por eso solo se usa si los canales se parecen (MotorTratamiento).
 */
std::vector<float> aplicarMascara(const float *mezcla, const float *mejorada, const float *canal, int64_t n, int frecuencia);

}  // namespace vozclara
