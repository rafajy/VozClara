#pragma once
// Motor de tratamiento por tramos sobre archivos PCM float32 intercalados sin cabecera (.f32).
// Cada operación lee un archivo y escribe otro; fuera del tramo el audio sale idéntico, y en los bordes
// se mezcla con fundidos de unión (docs/02_ARQUITECTURA.md › Editor de onda y tratamiento por tramos).
#include <cstdint>
#include <vector>

#include "dsp/efectos.h"

namespace vozclara {

/** Recibe el avance (0–1); devuelve false para cancelar. */
class OyenteProgreso {
public:
    virtual ~OyenteProgreso() = default;
    virtual bool informar(double fraccion) = 0;
};

enum ResultadoTramo : int { TRAMO_OK = 0, TRAMO_CANCELADO = 1, TRAMO_ERROR_LECTURA = -1, TRAMO_ERROR_ESCRITURA = -2, TRAMO_ERROR_TIPO = -3 };

/** Muestras por canal de un archivo .f32. */
int64_t muestrasArchivo(const char *ruta, int canales);

/**
 * Aplica la operación [tipo] con parámetros [p] al tramo [inicio, fin) (en muestras; inicio < 0 = todo el audio).
 * [fundido]: muestras del fundido de unión en cada borde. Para las operaciones que cambian la duración,
 * [quitados] recibe los intervalos eliminados (pares inicio, fin en muestras de la entrada).
 */
int aplicarOperacion(const char *entrada, const char *salida, double fs, int canales, int tipo,
                     const std::vector<float> &p, int64_t inicio, int64_t fin, int fundido,
                     std::vector<int64_t> &quitados, OyenteProgreso *oyente);

/** Análisis automático del tramo [inicio, fin) (inicio < 0 = todo). */
int analizarArchivo(const char *entrada, double fs, int canales, int64_t inicio, int64_t fin, Analisis &resultado, OyenteProgreso *oyente);

/** Intervalos de silencio (pares inicio, fin) que [RECORTAR_SILENCIOS] quitaría en el tramo, sin escribir nada. */
int silenciosArchivo(const char *entrada, double fs, int canales, const std::vector<float> &p, int64_t inicio, int64_t fin,
                     std::vector<int64_t> &quitados);

}  // namespace vozclara
