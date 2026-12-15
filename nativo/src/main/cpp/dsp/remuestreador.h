#pragma once
#include <cstddef>
#include <cstdint>
#include <vector>

namespace vozclara {

/**
 * Remuestreador por bloques con sinc enventanada (ventana de Kaiser, β = 8,6).
 * Paso de banda hasta el 97 % del Nyquist menor; atenuación > 80 dB. Mono.
 * Las posiciones se calculan con aritmética entera exacta, así que no deriva en audios largos.
 */
class Remuestreador {
public:
    Remuestreador(int frecEntrada, int frecSalida);

    /** Añade n muestras de entrada y devuelve en [salida] (se añade al final) las que ya se pueden calcular. */
    void procesar(const float *entrada, size_t n, std::vector<float> &salida);

    /** Rellena con ceros el final y devuelve las muestras pendientes. */
    void terminar(std::vector<float> &salida);

private:
    float muestra(int64_t indice) const;
    void calcularHasta(int64_t limiteEntrada, uint64_t tope, std::vector<float> &salida);

    int fin_, fout_;
    int semiancho_;               // muestras de entrada a cada lado
    float corte_;                 // frecuencia de corte normalizada al Nyquist de entrada
    static constexpr int kResolucion = 512;  // puntos de la tabla por muestra de entrada
    std::vector<float> tabla_;    // núcleo h(x) para x en [0, semiancho] con paso 1/kResolucion

    std::vector<float> buf_;      // muestras de entrada pendientes
    int64_t base_ = 0;            // índice global de buf_[0]
    int64_t recibidas_ = 0;       // total de muestras de entrada recibidas
    uint64_t siguiente_ = 0;      // índice de la siguiente muestra de salida
};

}  // namespace vozclara
