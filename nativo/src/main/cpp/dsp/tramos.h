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

/** Un paso de una cadena de una sola pasada: efecto por muestras sobre el tramo [inicio, fin) (inicio < 0 = todo). */
struct PasoCadena {
    int tipo;
    std::vector<float> parametros;
    int64_t inicio, fin;
    int fundido;
};

/** true si el efecto [tipo] necesita una pasada previa de análisis (en una cadena solo puede ir el primero). */
bool necesitaAnalisis(int tipo, const std::vector<float> &p, double fs, int canales);

/**
 * Aplica varios efectos por muestras (que no cambian la duración) en una sola lectura y escritura del archivo
 * (análisis D1): cada bloque pasa por todos en memoria. El resultado es idéntico, muestra a muestra, al de aplicar
 * cada paso con [aplicarOperacion] (misma latencia compensada, margen de 1 s y fundidos de unión). Solo el primer
 * paso puede necesitar análisis previo; si otro lo necesita o un tipo no es un efecto por muestras → TRAMO_ERROR_TIPO.
 */
int aplicarCadena(const char *entrada, const char *salida, double fs, int canales, const std::vector<PasoCadena> &pasos,
                  OyenteProgreso *oyente);

/** Análisis automático del tramo [inicio, fin) (inicio < 0 = todo). */
int analizarArchivo(const char *entrada, double fs, int canales, int64_t inicio, int64_t fin, Analisis &resultado, OyenteProgreso *oyente);

/** Intervalos de silencio (pares inicio, fin) que [RECORTAR_SILENCIOS] quitaría en el tramo, sin escribir nada. */
int silenciosArchivo(const char *entrada, double fs, int canales, const std::vector<float> &p, int64_t inicio, int64_t fin,
                     std::vector<int64_t> &quitados);

}  // namespace vozclara
