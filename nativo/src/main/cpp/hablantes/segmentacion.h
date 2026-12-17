#pragma once
// Segmentación de hablantes con pyannote segmentation 3.0 (ONNX) sin el diarizador de sherpa-onnx (bloque 3, H1).
// El diarizador calcula una huella por cada ventana de 10 s y hablante local (cada segundo) y la app las descartaba
// para calcular las suyas: aquí solo se ejecuta el modelo de segmentación y se devuelven los tramos de voz cortados
// en los cambios de hablante. Usa la API C de ONNX Runtime que ya trae el APK (libonnxruntime.so de sherpa-onnx),
// cargada con dlopen: no añade dependencias.
#include <cstdint>
#include <functional>
#include <memory>
#include <string>
#include <vector>

namespace vozclara {

/** Tramo de voz [inicio, fin) en muestras de 16 kHz. */
struct TramoVoz {
    int64_t inicio, fin;
};

class Segmentador {
public:
    /** Carga ONNX Runtime ([libOrt]) y el modelo; null y [error] si falla. */
    static std::unique_ptr<Segmentador> crear(const char *libOrt, const char *modelo, int hilos, std::string *error);
    ~Segmentador();

    /**
     * Tramos de voz de [x] (16 kHz mono), sin solapes, cortados donde cambia el hablante. [progreso] recibe 0–1 y
     * devuelve false para cancelar (entonces devuelve false).
     */
    bool segmentar(const float *x, int64_t n, std::vector<TramoVoz> &tramos, const std::function<bool(double)> &progreso,
                   std::string *error);

    // Parámetros (como en el diarizador de sherpa-onnx: voz mínima 0,3 s, silencio mínimo 0,5 s).
    static constexpr int kVentana = 160000;        // 10 s
    static constexpr int kSalto = kVentana / 4;    // 2,5 s entre ventanas
    static constexpr int kLote = 8;                // ventanas por llamada al modelo
    static constexpr int kPasoMarco = 270;         // muestras por marco de salida del modelo
    static constexpr int kCampoMarco = 991;        // campo receptivo de cada marco
    static constexpr double kVozMinima = 0.3;
    static constexpr double kSilencioMinimo = 0.5;

    /**
     * Lógica pura (con pruebas en el PC): a partir de la clase «powerset» de cada marco de cada ventana (−1 = fuera de
     * la ventana), calcula los tramos. [clases][v][m] para la ventana v que empieza en [inicios][v].
     */
    static std::vector<TramoVoz> tramosDeClases(const std::vector<std::vector<int8_t>> &clases, const std::vector<int64_t> &inicios, int64_t n);

private:
    Segmentador() = default;
    struct Impl;
    std::unique_ptr<Impl> d_;
};

}  // namespace vozclara
