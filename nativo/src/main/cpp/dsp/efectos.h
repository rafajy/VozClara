#pragma once
// Efectos de tratamiento de audio (DSP clásico). Cada efecto es un procesador por bloques con estado
// (muestras planas por canal). Los parámetros llegan como lista de números; su orden está en TipoEfecto
// y debe coincidir con app/.../tratamiento/Operaciones.kt.
#include <memory>
#include <vector>

namespace vozclara {

enum TipoEfecto : int {
    GANANCIA = 0,          // [dB]
    PASO_ALTO = 1,         // [frecuencia Hz, orden 2|4]
    PASO_BAJO = 2,         // [frecuencia Hz, orden 2|4]
    EQ_GRAFICO = 3,        // [10 ganancias dB: 31, 62, 125, 250, 500, 1k, 2k, 4k, 8k, 16k]
    EQ_PARAMETRICO = 4,    // 6 × [tipo (0 apagada, 1 pico, 2 estante bajo, 3 estante alto, 4 paso alto, 5 paso bajo, 6 notch), f, dB, Q]
    COMPRESOR = 5,         // [umbral dB, relación, ataque ms, relajación ms, rodilla dB, ganancia dB]
    PUERTA = 6,            // [umbral dB, atenuación dB, ataque ms, mantener ms, relajación ms]
    LIMITADOR = 7,         // [techo dBFS, relajación ms]
    DECLIP = 8,            // [ganancia dB tras reparar]
    DEESSER = 9,           // [frecuencia Hz, umbral dB, reducción máx. dB]
    DECLICK = 10,          // [sensibilidad (veces la mediana), duración máx. ms]
    DEHUM = 11,            // [frecuencia (0 = detectar), armónicos, Q]
    RUIDO = 12,            // [reducción máx. dB, sobresustracción, suavizado 0–1]
    REVERB = 13,           // [T60 s, retardo ms, intensidad, suelo dB] (también «eco» con otros valores)
    NORMALIZAR = 14,       // [modo 0 = LUFS | 1 = pico, objetivo, techo dBFS]
    REALCE = 15,           // [intensidad 0–1]
    MONO = 16,             // [modo 0 = mezcla | 1 = izquierdo | 2 = derecho]
    FUNDIDOS = 17,         // [entrada ms, salida ms] — lo aplica el motor de tramos
    CORTAR = 18,           // [] quita el tramo — cambia la duración
    RECORTAR = 19,         // [] conserva solo el tramo — cambia la duración
    RECORTAR_SILENCIOS = 20,  // [umbral dB (0 = automático), silencio mínimo ms, dejar ms] — cambia la duración
};

class Procesador {
public:
    virtual ~Procesador() = default;
    /** Retraso (muestras) entre la entrada y la salida; el motor lo compensa. */
    virtual int latencia() const { return 0; }
    /** true si necesita una pasada previa de análisis sobre el ámbito (normalizar, perfil de ruido…). */
    virtual bool necesitaAnalisis() const { return false; }
    virtual void analizar(const float *const * /*canales*/, int /*n*/) {}
    virtual void finAnalisis() {}
    /** Procesa n muestras por canal en el sitio (la salida tiene el mismo número de muestras). */
    virtual void procesar(float *const *canales, int n) = 0;
};

/** Crea el procesador de [tipo] (null si el tipo no es un efecto por muestras). */
std::unique_ptr<Procesador> crearEfecto(int tipo, const std::vector<float> &p, double fs, int canales);

/** Resultado del análisis automático de un ámbito. */
struct Analisis {
    double lufs = -200, picoDb = -200;
    double ruidoDb = -200, vozDb = -200, snrDb = 0;
    double zumbidoHz = 0, zumbidoDb = 0;
    double saturacionPct = 0, clicsPorMin = 0;
};

/** Analizador por bloques (muestras planas por canal). */
class Analizador {
public:
    Analizador(double fs, int canales);
    ~Analizador();
    void anadir(const float *const *canales, int n);
    Analisis resultado();

private:
    struct Impl;
    std::unique_ptr<Impl> d_;
};

/** Detecta 50/60 Hz en mono: devuelve la frecuencia (0 si no hay) y su prominencia en dB. */
struct DetectorZumbido {
    explicit DetectorZumbido(double fs);
    void anadir(const float *mono, int n);
    double frecuencia(double *prominenciaDb = nullptr) const;

private:
    double fs_;
    int tamBloque_;
    std::vector<float> buf_;
    double suma50_ = 0, suma60_ = 0;
    int bloques_ = 0;
    void cerrarBloque();
};

}  // namespace vozclara
