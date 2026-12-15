#include "dsp/efectos.h"

#include <algorithm>
#include <cmath>
#include <complex>
#include <cstring>
#include <deque>
#include <queue>

#include "dsp/biquad.h"
#include "dsp/fft.h"
#include "dsp/sonoridad.h"

namespace vozclara {

namespace {

inline float parametro(const std::vector<float> &p, size_t i, float porDefecto) {
    return i < p.size() ? p[i] : porDefecto;
}

/** Coeficiente de un suavizado exponencial con constante de tiempo [ms]. */
inline double coefTiempo(double ms, double fs) {
    if (ms <= 0) return 0;
    return std::exp(-1.0 / (ms * 0.001 * fs));
}

// ───────────────────────── Filtros en serie ─────────────────────────

/** Varios biquads en serie (mismo diseño para todos los canales). */
class FiltrosSerie : public Procesador {
public:
    FiltrosSerie(const std::vector<CoefBiquad> &coefs, int canales) : canales_(canales) {
        filtros_.resize(canales);
        for (auto &f : filtros_) for (const auto &c : coefs) { Biquad b; b.c = c; f.push_back(b); }
    }
    void procesar(float *const *x, int n) override {
        for (int c = 0; c < canales_; ++c) {
            auto &fs = filtros_[c];
            if (fs.empty()) continue;
            float *d = x[c];
            for (int i = 0; i < n; ++i) {
                float v = d[i];
                for (auto &b : fs) v = b.procesar(v);
                d[i] = v;
            }
        }
    }

private:
    int canales_;
    std::vector<std::vector<Biquad>> filtros_;
};

std::vector<CoefBiquad> butterworth(TipoBiquad tipo, double fs, double f, int orden) {
    if (orden >= 4) return {CoefBiquad::disenar(tipo, fs, f, 0.54119610), CoefBiquad::disenar(tipo, fs, f, 1.3065630)};
    return {CoefBiquad::disenar(tipo, fs, f, 0.70710678)};
}

// ───────────────────────── Dinámica ─────────────────────────

class Ganancia : public Procesador {
public:
    Ganancia(double db, int canales) : g_(float(dbALineal(db))), canales_(canales) {}
    void procesar(float *const *x, int n) override {
        for (int c = 0; c < canales_; ++c) for (int i = 0; i < n; ++i) x[c][i] *= g_;
    }

private:
    float g_;
    int canales_;
};

class Compresor : public Procesador {
public:
    Compresor(const std::vector<float> &p, double fs, int canales) : canales_(canales) {
        umbral_ = parametro(p, 0, -20); relacion_ = std::max(1.0f, parametro(p, 1, 3));
        ataque_ = coefTiempo(parametro(p, 2, 10), fs); relajacion_ = coefTiempo(parametro(p, 3, 150), fs);
        rodilla_ = std::max(0.0f, parametro(p, 4, 6)); ganancia_ = parametro(p, 5, 0);
    }
    void procesar(float *const *x, int n) override {
        for (int i = 0; i < n; ++i) {
            double nivel = 0;
            for (int c = 0; c < canales_; ++c) nivel = std::max(nivel, double(std::fabs(x[c][i])));
            env_ = nivel > env_ ? ataque_ * env_ + (1 - ataque_) * nivel : relajacion_ * env_ + (1 - relajacion_) * nivel;
            const double sobre = linealADb(env_) - umbral_;
            double gr;
            const double pendiente = 1.0 / relacion_ - 1.0;
            if (2 * sobre < -rodilla_) gr = 0;
            else if (rodilla_ > 0 && 2 * std::fabs(sobre) <= rodilla_) gr = pendiente * (sobre + rodilla_ / 2) * (sobre + rodilla_ / 2) / (2 * rodilla_);
            else gr = pendiente * sobre;
            const float g = float(dbALineal(gr + ganancia_));
            for (int c = 0; c < canales_; ++c) x[c][i] *= g;
        }
    }

private:
    int canales_;
    double umbral_, relacion_, ataque_, relajacion_, rodilla_, ganancia_;
    double env_ = 0;
};

class Puerta : public Procesador {
public:
    Puerta(const std::vector<float> &p, double fs, int canales) : canales_(canales) {
        umbral_ = parametro(p, 0, -45);
        rango_ = dbALineal(-std::fabs(parametro(p, 1, 20)));
        ataque_ = coefTiempo(std::max(0.1f, parametro(p, 2, 2)), fs);
        mantener_ = int(parametro(p, 3, 80) * 0.001 * fs);
        relajacion_ = coefTiempo(std::max(1.0f, parametro(p, 4, 150)), fs);
        envAt_ = coefTiempo(1, fs); envRel_ = coefTiempo(30, fs);
    }
    void procesar(float *const *x, int n) override {
        for (int i = 0; i < n; ++i) {
            double nivel = 0;
            for (int c = 0; c < canales_; ++c) nivel = std::max(nivel, double(std::fabs(x[c][i])));
            env_ = nivel > env_ ? envAt_ * env_ + (1 - envAt_) * nivel : envRel_ * env_ + (1 - envRel_) * nivel;
            const double db = linealADb(env_);
            if (db > umbral_) { abierta_ = true; espera_ = mantener_; }
            else if (db < umbral_ - 3) { if (espera_ > 0) --espera_; else abierta_ = false; }
            const double objetivo = abierta_ ? 1.0 : rango_;
            g_ = objetivo > g_ ? ataque_ * g_ + (1 - ataque_) * objetivo : relajacion_ * g_ + (1 - relajacion_) * objetivo;
            for (int c = 0; c < canales_; ++c) x[c][i] *= float(g_);
        }
    }

private:
    int canales_, mantener_, espera_ = 0;
    double umbral_, rango_, ataque_, relajacion_, envAt_, envRel_;
    double env_ = 0, g_ = 1;
    bool abierta_ = true;
};

/** Limitador con anticipación de 5 ms (mínimo deslizante de la ganancia necesaria) y recorte final de seguridad. */
class Limitador : public Procesador {
public:
    Limitador(double techoDb, double relajacionMs, double fs, int canales) : canales_(canales) {
        techo_ = dbALineal(std::min(0.0, techoDb));
        L_ = std::max(1, int(std::lround(fs * 0.005)));
        ataque_ = std::exp(-1.0 / (L_ / 5.0));
        relajacion_ = coefTiempo(std::max(1.0, relajacionMs), fs);
        tam_ = L_ + 1;
        retardo_.assign(size_t(canales) * tam_, 0.0f);
        req_.assign(tam_, 1.0);
    }
    int latencia() const override { return L_; }
    void procesar(float *const *x, int n) override {
        for (int i = 0; i < n; ++i) {
            double pico = 0;
            for (int c = 0; c < canales_; ++c) pico = std::max(pico, double(std::fabs(x[c][i])));
            const double r = pico > techo_ ? techo_ / pico : 1.0;
            // Mínimo deslizante de las últimas L+1 ganancias necesarias (cola monótona).
            req_[pos_ % tam_] = r;
            while (!cola_.empty() && req_[cola_.back() % tam_] >= r) cola_.pop_back();
            cola_.push_back(pos_);
            while (cola_.front() + tam_ <= pos_) cola_.pop_front();
            const double objetivo = req_[cola_.front() % tam_];
            g_ = objetivo < g_ ? ataque_ * g_ + (1 - ataque_) * objetivo : relajacion_ * g_ + (1 - relajacion_) * objetivo;
            const size_t k = size_t(pos_ % tam_);
            for (int c = 0; c < canales_; ++c) {
                float *linea = &retardo_[size_t(c) * tam_];
                const float salida = linea[(pos_ + 1) % tam_];  // muestra de hace L
                linea[k] = x[c][i];
                float y = float(salida * g_);
                if (y > techo_) y = float(techo_);
                if (y < -techo_) y = float(-techo_);
                x[c][i] = y;
            }
            ++pos_;
        }
    }

private:
    int canales_, L_, tam_;
    double techo_, ataque_, relajacion_, g_ = 1;
    std::vector<float> retardo_;
    std::vector<double> req_;
    std::deque<long long> cola_;
    long long pos_ = 0;
};

class DeEsser : public Procesador {
public:
    DeEsser(const std::vector<float> &p, double fs, int canales) : canales_(canales) {
        const CoefBiquad c = CoefBiquad::disenar(TipoBiquad::PasoAlto, fs, parametro(p, 0, 6000), 0.7071);
        hp_.resize(canales); for (auto &b : hp_) b.c = c;
        umbral_ = parametro(p, 1, -30); maxRed_ = std::fabs(parametro(p, 2, 8));
        at_ = coefTiempo(1, fs); rel_ = coefTiempo(60, fs);
        banda_.resize(canales);
    }
    void procesar(float *const *x, int n) override {
        for (int i = 0; i < n; ++i) {
            double nivel = 0;
            for (int c = 0; c < canales_; ++c) { banda_[c] = hp_[c].procesar(x[c][i]); nivel = std::max(nivel, double(std::fabs(banda_[c]))); }
            env_ = nivel > env_ ? at_ * env_ + (1 - at_) * nivel : rel_ * env_ + (1 - rel_) * nivel;
            const double sobre = linealADb(env_) - umbral_;
            const double gr = sobre > 0 ? std::min(maxRed_, sobre * 0.75) : 0.0;
            const float g = float(dbALineal(-gr));
            for (int c = 0; c < canales_; ++c) x[c][i] -= (1 - g) * banda_[c];
        }
    }

private:
    int canales_;
    std::vector<Biquad> hp_;
    std::vector<float> banda_;
    double umbral_, maxRed_, at_, rel_, env_ = 0;
};

// ───────────────────────── Procesado por ventanas con contexto ─────────────────────────

/**
 * Procesa ventanas de B muestras con C de contexto a cada lado (para reparar clics y saturación mirando
 * alrededor). Latencia constante B + C.
 */
class ProcesadorVentanas : public Procesador {
public:
    ProcesadorVentanas(int canales, int B, int C) : canales_(canales), B_(B), C_(C) {
        entrada_.assign(canales, std::vector<float>(size_t(2 * C + B), 0.0f));
        lleno_ = C;
        salida_.assign(canales, std::vector<float>(size_t(B + C), 0.0f));
        leido_ = 0;
    }
    int latencia() const override { return B_ + C_; }
    void procesar(float *const *x, int n) override {
        int i = 0;
        while (i < n) {
            const int cabe = std::min(n - i, 2 * C_ + B_ - lleno_);
            for (int c = 0; c < canales_; ++c) std::memcpy(&entrada_[c][lleno_], x[c] + i, sizeof(float) * cabe);
            // La salida de estas muestras sale de la cola (va B + C por detrás).
            for (int c = 0; c < canales_; ++c) std::memcpy(x[c] + i, &salida_[c][leido_], sizeof(float) * cabe);
            leido_ += cabe; lleno_ += cabe; i += cabe;
            if (lleno_ == 2 * C_ + B_) {
                for (int c = 0; c < canales_; ++c) {
                    procesarVentana(c, entrada_[c].data());
                    auto &s = salida_[c];
                    s.erase(s.begin(), s.begin() + leido_);
                    s.insert(s.end(), entrada_[c].begin() + C_, entrada_[c].begin() + C_ + B_);
                    std::memmove(entrada_[c].data(), entrada_[c].data() + B_, sizeof(float) * 2 * C_);
                }
                leido_ = 0;
                lleno_ = 2 * C_;
            }
        }
    }

protected:
    /** ventana: 2C + B muestras; solo deben cambiarse las centrales [C, C + B) (puede leerse todo). */
    virtual void procesarVentana(int canal, float *ventana) = 0;
    int canales_, B_, C_;

private:
    std::vector<std::vector<float>> entrada_, salida_;
    int lleno_, leido_;
};

/**
 * Un clic es un pico aislado de la segunda diferencia: además de superar el umbral global, debe destacar [factor]
 * veces sobre su entorno cercano (±6–48 muestras). La voz sostenida tiene el entorno igual de alto y no cuenta.
 */
bool picoAislado(const float *d, int i, int n, float factor) {
    double s = 0; int c = 0;
    for (int k = i - 48; k <= i - 6; ++k) if (k >= 0) { s += d[k]; ++c; }
    for (int k = i + 6; k <= i + 48; ++k) if (k < n) { s += d[k]; ++c; }
    if (c == 0) return true;
    return d[i] > factor * (s / c);
}

/** Interpolación de Hermite cúbica entre x[a] y x[b] (a < b), con pendientes de las muestras vecinas. */
void interpolar(float *x, int a, int b) {
    const double p0 = x[a], p1 = x[b];
    const double m0 = (x[a] - x[a - 1]) * (b - a);
    const double m1 = (x[b + 1] - x[b]) * (b - a);
    for (int k = a + 1; k < b; ++k) {
        const double t = double(k - a) / (b - a), t2 = t * t, t3 = t2 * t;
        x[k] = float((2 * t3 - 3 * t2 + 1) * p0 + (t3 - 2 * t2 + t) * m0 + (-2 * t3 + 3 * t2) * p1 + (t3 - t2) * m1);
    }
}

/** Repara tramos recortados (techos planos o a fondo de escala) con interpolación cúbica. */
class DeClip : public ProcesadorVentanas {
public:
    DeClip(const std::vector<float> &p, double fs, int canales)
        : ProcesadorVentanas(canales, 8192, 512), ganancia_(float(dbALineal(parametro(p, 0, -3)))) {
        maxRun_ = std::min(480, std::max(8, int(fs * 0.004)));
    }

protected:
    void procesarVentana(int, float *x) override {
        const int fin = C_ + B_;
        int i = C_;
        while (i < fin) {
            const float a = std::fabs(x[i]);
            int j = i;
            if (a >= 0.3f) {
                while (j + 1 < 2 * C_ + B_ - 3 && std::fabs(x[j + 1] - x[i]) <= 1e-4f * std::max(1.0f, a)) ++j;
            }
            const bool plano = (j - i + 1) >= 3 || a >= 0.999f;
            if (plano && a >= 0.3f && i >= 3 && j - i + 1 <= maxRun_) {
                interpolar(x, i - 1, j + 1);
            }
            i = j + 1;
        }
        for (int k = C_; k < fin; ++k) x[k] *= ganancia_;
    }

private:
    float ganancia_;
    int maxRun_;
};

/** Detecta clics por la segunda diferencia (umbral = k veces la mediana) y los rellena por interpolación. */
class DeClick : public ProcesadorVentanas {
public:
    DeClick(const std::vector<float> &p, double fs, int canales) : ProcesadorVentanas(canales, 4096, 256) {
        k_ = std::max(3.0f, parametro(p, 0, 12));
        maxLen_ = std::max(2, std::min(200, int(parametro(p, 1, 1.0f) * 0.001 * fs)));
        d_.resize(size_t(2 * C_ + B_));
        orden_.resize(d_.size());
        marca_.resize(d_.size());
    }
    int detectados = 0;

protected:
    void procesarVentana(int, float *x) override {
        const int n = 2 * C_ + B_;
        d_[0] = d_[1] = 0;
        for (int i = 2; i < n; ++i) d_[i] = std::fabs(x[i] - 2 * x[i - 1] + x[i - 2]);
        std::copy(d_.begin(), d_.end(), orden_.begin());
        std::nth_element(orden_.begin(), orden_.begin() + n / 2, orden_.end());
        const float umbral = std::max(k_ * orden_[n / 2], 2e-3f);
        std::fill(marca_.begin(), marca_.end(), 0);
        const float factorLocal = std::max(4.0f, k_ * 0.6f);
        for (int i = 2; i < n; ++i) if (d_[i] > umbral && picoAislado(d_.data(), i, n, factorLocal)) {
            for (int k = std::max(0, i - 3); k <= std::min(n - 1, i + 1); ++k) marca_[k] = 1;
        }
        int i = C_;
        while (i < C_ + B_) {
            if (!marca_[i]) { ++i; continue; }
            int j = i;
            while (j + 1 < n && marca_[j + 1]) ++j;
            const int a = i - 1, b = j + 1;
            if (j - i + 1 <= maxLen_ && a >= 1 && b + 1 < n) { interpolar(x, a, b); ++detectados; }
            i = j + 1;
        }
    }

private:
    float k_;
    int maxLen_;
    std::vector<float> d_, orden_;
    std::vector<char> marca_;
};

// ───────────────────────── Procesado espectral (STFT) ─────────────────────────

/** STFT con ventana raíz de Hann, salto N/4 y solapamiento-suma; latencia N. */
class ProcesadorEspectral : public Procesador {
public:
    ProcesadorEspectral(double fs, int canales) : canales_(canales), fs_(fs) {
        N_ = fs > 32000 ? 2048 : (fs > 16000 ? 1024 : 512);
        H_ = N_ / 4;
        fft_ = std::make_unique<FftReal>(N_);
        ventana_.resize(N_);
        for (int i = 0; i < N_; ++i) ventana_[i] = float(std::sqrt(0.5 - 0.5 * std::cos(2 * kPi * i / N_)));
        entrada_.assign(canales, std::vector<float>(N_, 0.0f));
        acum_.assign(canales, std::vector<float>(N_, 0.0f));
        salida_.assign(canales, std::vector<float>(H_, 0.0f));
        marco_.resize(N_); espectro_.resize(N_ / 2 + 1);
        nuevas_ = 0; leido_ = 0;
    }
    int latencia() const override { return N_; }
    void procesar(float *const *x, int n) override {
        int i = 0;
        while (i < n) {
            const int cabe = std::min(n - i, H_ - nuevas_);
            for (int c = 0; c < canales_; ++c) {
                std::memcpy(&entrada_[c][N_ - H_ + nuevas_], x[c] + i, sizeof(float) * cabe);
                std::memcpy(x[c] + i, &salida_[c][leido_], sizeof(float) * cabe);
            }
            nuevas_ += cabe; leido_ += cabe; i += cabe;
            if (nuevas_ == H_) {
                for (int c = 0; c < canales_; ++c) {
                    for (int k = 0; k < N_; ++k) marco_[k] = entrada_[c][k] * ventana_[k];
                    fft_->directa(marco_.data(), espectro_.data());
                    procesarEspectro(c, espectro_.data());
                    fft_->inversa(espectro_.data(), marco_.data());
                    auto &ac = acum_[c];
                    for (int k = 0; k < N_; ++k) ac[k] += marco_[k] * ventana_[k] * 0.5f;
                    std::memcpy(salida_[c].data(), ac.data(), sizeof(float) * H_);
                    std::memmove(ac.data(), ac.data() + H_, sizeof(float) * (N_ - H_));
                    std::fill(ac.begin() + (N_ - H_), ac.end(), 0.0f);
                    std::memmove(entrada_[c].data(), entrada_[c].data() + H_, sizeof(float) * (N_ - H_));
                }
                finMarco();
                nuevas_ = 0; leido_ = 0;
            }
        }
    }

protected:
    virtual void procesarEspectro(int canal, std::complex<float> *X) = 0;
    virtual void finMarco() {}
    int bins() const { return N_ / 2 + 1; }
    int canales_, N_, H_;
    double fs_;
    std::unique_ptr<FftReal> fft_;
    std::vector<float> ventana_;

private:
    std::vector<std::vector<float>> entrada_, acum_, salida_;
    std::vector<float> marco_;
    std::vector<std::complex<float>> espectro_;
    int nuevas_, leido_;
};

/**
 * Reducción de ruido por sustracción espectral (Wiener con decisión dirigida). El perfil de ruido se aprende
 * del ámbito: media de los marcos más silenciosos (el 10 %).
 */
class ReductorRuido : public ProcesadorEspectral {
public:
    ReductorRuido(const std::vector<float> &p, double fs, int canales) : ProcesadorEspectral(fs, canales) {
        suelo_ = float(dbALineal(-std::fabs(parametro(p, 0, 12))));
        beta_ = std::max(0.5f, parametro(p, 1, 1.5f));
        suavizado_ = std::clamp(parametro(p, 2, 0.5f), 0.0f, 0.95f);
        perfil_.assign(bins(), 0.0f);
        gPrev_.assign(canales, std::vector<float>(bins(), 1.0f));
        pPrev_.assign(canales, std::vector<float>(bins(), 0.0f));
        g_.resize(bins());
        marcoA_.resize(N_); espA_.resize(bins());
        bufA_.assign(N_, 0.0f);
    }
    bool necesitaAnalisis() const override { return true; }
    void analizar(const float *const *x, int n) override {
        for (int i = 0; i < n; ++i) {
            float m = 0;
            for (int c = 0; c < canales_; ++c) m += x[c][i];
            bufA_[llenoA_++] = m / canales_;
            if (llenoA_ == N_) {
                for (int k = 0; k < N_; ++k) marcoA_[k] = bufA_[k] * ventana_[k];
                fft_->directa(marcoA_.data(), espA_.data());
                std::vector<float> pot(bins());
                double e = 0;
                for (int k = 0; k < bins(); ++k) { pot[k] = std::norm(espA_[k]); e += pot[k]; }
                ++marcosA_;
                if (e > 1e-9) {
                    silencios_.push({e, std::move(pot)});
                    if (silencios_.size() > 400) silencios_.pop();
                }
                std::memmove(bufA_.data(), bufA_.data() + H_, sizeof(float) * (N_ - H_));
                llenoA_ = N_ - H_;
            }
        }
    }
    void finAnalisis() override {
        const size_t usar = std::max<size_t>(3, std::min<size_t>(400, size_t(marcosA_ / 10)));
        std::vector<std::pair<double, std::vector<float>>> todos;
        while (!silencios_.empty()) { todos.push_back(silencios_.top()); silencios_.pop(); }
        std::sort(todos.begin(), todos.end(), [](const auto &a, const auto &b) { return a.first < b.first; });
        const size_t n = std::min(usar, todos.size());
        for (size_t j = 0; j < n; ++j) for (int k = 0; k < bins(); ++k) perfil_[k] += todos[j].second[k];
        if (n > 0) for (auto &v : perfil_) v /= float(n);
    }
    /** Para fijar un perfil externo (pruebas). */
    void fijarPerfil(const std::vector<float> &perfil) { perfil_ = perfil; }

protected:
    void procesarEspectro(int c, std::complex<float> *X) override {
        const float a = 0.96f;
        auto &gp = gPrev_[c];
        auto &pp = pPrev_[c];
        for (int k = 0; k < bins(); ++k) {
            const float P = std::norm(X[k]);
            const float ruido = beta_ * perfil_[k];
            if (ruido <= 1e-20f) { g_[k] = 1; pp[k] = P; continue; }
            const float post = P / ruido;
            const float prio = a * gp[k] * gp[k] * pp[k] / ruido + (1 - a) * std::max(post - 1.0f, 0.0f);
            float g = prio / (1 + prio);
            g_[k] = std::max(g, suelo_);
            pp[k] = P;
        }
        // Suavizado en frecuencia (reduce el «ruido musical») y en el tiempo.
        for (int k = 0; k < bins(); ++k) {
            const float izq = g_[k > 0 ? k - 1 : k], der = g_[k + 1 < bins() ? k + 1 : k];
            float g = 0.25f * izq + 0.5f * g_[k] + 0.25f * der;
            g = suavizado_ * gp[k] + (1 - suavizado_) * g;
            g = std::max(g, suelo_);
            gp[k] = g;
        }
        for (int k = 0; k < bins(); ++k) X[k] *= gp[k];
    }

private:
    float suelo_, beta_, suavizado_;
    std::vector<float> perfil_, g_;
    std::vector<std::vector<float>> gPrev_, pPrev_;
    std::vector<float> marcoA_, bufA_;
    std::vector<std::complex<float>> espA_;
    int llenoA_ = 0;
    long long marcosA_ = 0;
    struct MasRuidoso { bool operator()(const std::pair<double, std::vector<float>> &a, const std::pair<double, std::vector<float>> &b) const { return a.first < b.first; } };
    std::priority_queue<std::pair<double, std::vector<float>>, std::vector<std::pair<double, std::vector<float>>>, MasRuidoso> silencios_;
};

/** Supresión de reverberación/eco tardío (modelo de decaimiento exponencial de Lebart). */
class ReductorReverb : public ProcesadorEspectral {
public:
    ReductorReverb(const std::vector<float> &p, double fs, int canales) : ProcesadorEspectral(fs, canales) {
        const double t60 = std::max(0.1f, parametro(p, 0, 0.6f));
        const double retardoS = std::max(0.005f, parametro(p, 1, 50)) * 0.001;
        D_ = std::max(1, int(std::lround(retardoS * fs / H_)));
        const double delta = 3.0 * std::log(10.0) / t60;
        decae_ = float(std::exp(-2.0 * delta * D_ * H_ / fs));
        intensidad_ = std::clamp(parametro(p, 2, 1.0f), 0.0f, 3.0f);
        suelo_ = float(dbALineal(-std::fabs(parametro(p, 3, 12))));
        suave_.assign(canales, std::vector<float>(bins(), 0.0f));
        hist_.assign(canales, std::vector<float>(size_t(bins()) * D_, 0.0f));
        gPrev_.assign(canales, std::vector<float>(bins(), 1.0f));
    }

protected:
    void procesarEspectro(int c, std::complex<float> *X) override {
        auto &s = suave_[c];
        auto &h = hist_[c];
        auto &gp = gPrev_[c];
        const size_t fila = size_t(pos_ % D_) * bins();
        for (int k = 0; k < bins(); ++k) {
            const float P = std::norm(X[k]);
            s[k] = 0.5f * s[k] + 0.5f * P;
            const float tardia = decae_ * h[fila + k];  // potencia de hace D marcos, atenuada
            h[fila + k] = s[k];
            float g = s[k] > 1e-20f ? 1.0f - intensidad_ * tardia / s[k] : 1.0f;
            g = std::max(g, suelo_);
            g = 0.5f * gp[k] + 0.5f * g;
            gp[k] = g;
            X[k] *= g;
        }
    }
    void finMarco() override { ++pos_; }

private:
    int D_;
    float decae_, intensidad_, suelo_;
    std::vector<std::vector<float>> suave_, hist_, gPrev_;
    long long pos_ = 0;
};

// ───────────────────────── Medida: normalizar, zumbidos ─────────────────────────

class Normalizar : public Procesador {
public:
    Normalizar(const std::vector<float> &p, double fs, int canales)
        : canales_(canales), medidor_(fs, canales),
          lufs_(parametro(p, 0, 0) < 0.5f), objetivo_(parametro(p, 1, lufs_ ? -16 : -1)), techo_(parametro(p, 2, -1)) {
        if (lufs_) limitador_ = std::make_unique<Limitador>(techo_, 80, fs, canales);
    }
    int latencia() const override { return limitador_ ? limitador_->latencia() : 0; }
    bool necesitaAnalisis() const override { return true; }
    void analizar(const float *const *x, int n) override { medidor_.anadir(x, n); }
    void finAnalisis() override {
        double db = 0;
        if (lufs_) { const double l = medidor_.integrada(); if (l > -150) db = objetivo_ - l; }
        else { const double pk = medidor_.picoMuestra(); if (pk > 1e-9) db = objetivo_ - linealADb(pk); }
        g_ = float(dbALineal(std::clamp(db, -40.0, 30.0)));
    }
    void procesar(float *const *x, int n) override {
        for (int c = 0; c < canales_; ++c) for (int i = 0; i < n; ++i) x[c][i] *= g_;
        if (limitador_) limitador_->procesar(x, n);
    }

private:
    int canales_;
    MedidorSonoridad medidor_;
    bool lufs_;
    double objetivo_, techo_;
    float g_ = 1;
    std::unique_ptr<Limitador> limitador_;
};

class QuitarZumbido : public Procesador {
public:
    QuitarZumbido(const std::vector<float> &p, double fs, int canales)
        : canales_(canales), fs_(fs), detector_(fs) {
        f_ = parametro(p, 0, 0);
        armonicos_ = std::clamp(int(parametro(p, 1, 4)), 1, 12);
        q_ = std::max(1.0f, parametro(p, 2, 30));
        mono_.resize(4096);
        if (f_ > 0) construir();
    }
    bool necesitaAnalisis() const override { return f_ <= 0; }
    void analizar(const float *const *x, int n) override {
        if (int(mono_.size()) < n) mono_.resize(n);
        for (int i = 0; i < n; ++i) { float m = 0; for (int c = 0; c < canales_; ++c) m += x[c][i]; mono_[i] = m / canales_; }
        detector_.anadir(mono_.data(), n);
    }
    void finAnalisis() override {
        const double f = detector_.frecuencia();
        f_ = f > 0 ? float(f) : 50.0f;
        construir();
    }
    void procesar(float *const *x, int n) override { if (filtros_) filtros_->procesar(x, n); }
    float frecuencia() const { return f_; }

private:
    void construir() {
        std::vector<CoefBiquad> c;
        for (int h = 1; h <= armonicos_; ++h) {
            const double f = f_ * h;
            if (f >= fs_ * 0.45) break;
            c.push_back(CoefBiquad::disenar(TipoBiquad::Notch, fs_, f, q_ * (h == 1 ? 1.0 : 1.0 + 0.5 * (h - 1))));
        }
        filtros_ = std::make_unique<FiltrosSerie>(c, canales_);
    }
    int canales_;
    double fs_;
    float f_, q_;
    int armonicos_;
    DetectorZumbido detector_;
    std::vector<float> mono_;
    std::unique_ptr<FiltrosSerie> filtros_;
};

// ───────────────────────── Otros ─────────────────────────

class Mono : public Procesador {
public:
    Mono(int modo, int canales) : modo_(modo), canales_(canales) {}
    void procesar(float *const *x, int n) override {
        if (canales_ < 2) return;
        for (int i = 0; i < n; ++i) {
            float v;
            if (modo_ == 1) v = x[0][i];
            else if (modo_ == 2) v = x[1][i];
            else { v = 0; for (int c = 0; c < canales_; ++c) v += x[c][i]; v /= canales_; }
            for (int c = 0; c < canales_; ++c) x[c][i] = v;
        }
    }

private:
    int modo_, canales_;
};

class Cadena : public Procesador {
public:
    void anadir(std::unique_ptr<Procesador> p) { if (p) etapas_.push_back(std::move(p)); }
    int latencia() const override { int l = 0; for (auto &e : etapas_) l += e->latencia(); return l; }
    void procesar(float *const *x, int n) override { for (auto &e : etapas_) e->procesar(x, n); }

private:
    std::vector<std::unique_ptr<Procesador>> etapas_;
};

std::unique_ptr<Procesador> realceVoz(float i, double fs, int canales) {
    i = std::clamp(i, 0.0f, 1.0f);
    auto cad = std::make_unique<Cadena>();
    cad->anadir(std::make_unique<FiltrosSerie>(std::vector<CoefBiquad>{
        CoefBiquad::disenar(TipoBiquad::PasoAlto, fs, 70, 0.7071),
        CoefBiquad::disenar(TipoBiquad::Pico, fs, 300, 1.0, -2.0 * i),
        CoefBiquad::disenar(TipoBiquad::Pico, fs, 3000, 0.9, 4.0 * i),
        CoefBiquad::disenar(TipoBiquad::EstanteAlto, fs, 10000, 0.7071, 1.0 * i)}, canales));
    cad->anadir(std::make_unique<Compresor>(std::vector<float>{-26, 1 + 2 * i, 8, 150, 6, 3 * i}, fs, canales));
    cad->anadir(std::make_unique<DeEsser>(std::vector<float>{6500, -32, 6 * i}, fs, canales));
    return cad;
}

}  // namespace

// ───────────────────────── Fábrica ─────────────────────────

std::unique_ptr<Procesador> crearEfecto(int tipo, const std::vector<float> &p, double fs, int canales) {
    switch (tipo) {
        case GANANCIA: return std::make_unique<Ganancia>(parametro(p, 0, 0), canales);
        case PASO_ALTO: return std::make_unique<FiltrosSerie>(butterworth(TipoBiquad::PasoAlto, fs, parametro(p, 0, 80), int(parametro(p, 1, 2))), canales);
        case PASO_BAJO: return std::make_unique<FiltrosSerie>(butterworth(TipoBiquad::PasoBajo, fs, parametro(p, 0, 8000), int(parametro(p, 1, 2))), canales);
        case EQ_GRAFICO: {
            std::vector<CoefBiquad> c;
            for (int b = 0; b < 10; ++b) {
                const float g = parametro(p, b, 0);
                const double f = 31.25 * std::pow(2.0, b);
                if (std::fabs(g) < 0.05f || f >= fs * 0.45) continue;
                c.push_back(CoefBiquad::disenar(TipoBiquad::Pico, fs, f, 1.414, g));
            }
            return std::make_unique<FiltrosSerie>(c, canales);
        }
        case EQ_PARAMETRICO: {
            std::vector<CoefBiquad> c;
            for (int b = 0; b < 6; ++b) {
                const int t = int(parametro(p, b * 4, 0));
                const double f = parametro(p, b * 4 + 1, 1000), g = parametro(p, b * 4 + 2, 0), q = std::max(0.1f, parametro(p, b * 4 + 3, 1));
                TipoBiquad tb;
                switch (t) {
                    case 1: tb = TipoBiquad::Pico; break;
                    case 2: tb = TipoBiquad::EstanteBajo; break;
                    case 3: tb = TipoBiquad::EstanteAlto; break;
                    case 4: tb = TipoBiquad::PasoAlto; break;
                    case 5: tb = TipoBiquad::PasoBajo; break;
                    case 6: tb = TipoBiquad::Notch; break;
                    default: continue;
                }
                c.push_back(CoefBiquad::disenar(tb, fs, f, q, g));
            }
            return std::make_unique<FiltrosSerie>(c, canales);
        }
        case COMPRESOR: return std::make_unique<Compresor>(p, fs, canales);
        case PUERTA: return std::make_unique<Puerta>(p, fs, canales);
        case LIMITADOR: return std::make_unique<Limitador>(parametro(p, 0, -1), parametro(p, 1, 80), fs, canales);
        case DECLIP: return std::make_unique<DeClip>(p, fs, canales);
        case DEESSER: return std::make_unique<DeEsser>(p, fs, canales);
        case DECLICK: return std::make_unique<DeClick>(p, fs, canales);
        case DEHUM: return std::make_unique<QuitarZumbido>(p, fs, canales);
        case RUIDO: return std::make_unique<ReductorRuido>(p, fs, canales);
        case REVERB: return std::make_unique<ReductorReverb>(p, fs, canales);
        case NORMALIZAR: return std::make_unique<Normalizar>(p, fs, canales);
        case REALCE: return realceVoz(parametro(p, 0, 0.5f), fs, canales);
        case MONO: return std::make_unique<Mono>(int(parametro(p, 0, 0)), canales);
        default: return nullptr;
    }
}

// ───────────────────────── Zumbido ─────────────────────────

DetectorZumbido::DetectorZumbido(double fs) : fs_(fs) {
    tamBloque_ = int(fs);  // bloques de 1 s (resolución de 1 Hz)
    buf_.reserve(size_t(tamBloque_));
}

void DetectorZumbido::anadir(const float *mono, int n) {
    for (int i = 0; i < n; ++i) {
        buf_.push_back(mono[i]);
        if (int(buf_.size()) == tamBloque_) cerrarBloque();
    }
}

void DetectorZumbido::cerrarBloque() {
    // Diezmado ×8 por media (los armónicos de interés están por debajo de 300 Hz) y Goertzel con ventana de Hann.
    const int dec = std::max(1, int(fs_ / 4000));
    const int m = int(buf_.size()) / dec;
    const double fsd = fs_ / dec;
    std::vector<double> y(size_t(m > 0 ? m : 1));
    double energia = 0;
    for (int i = 0; i < m; ++i) {
        double s = 0;
        for (int k = 0; k < dec; ++k) s += buf_[size_t(i * dec + k)];
        const double w = 0.5 - 0.5 * std::cos(2 * kPi * i / std::max(1, m - 1));
        y[size_t(i)] = s / dec * w;
        energia += y[size_t(i)] * y[size_t(i)];
    }
    buf_.clear();
    if (m < 16 || energia < 1e-10) return;
    auto potencia = [&](double f) {
        const double w = 2 * kPi * f / fsd, coef = 2 * std::cos(w);
        double s1 = 0, s2 = 0;
        for (int i = 0; i < m; ++i) { const double s0 = y[size_t(i)] + coef * s1 - s2; s2 = s1; s1 = s0; }
        return s1 * s1 + s2 * s2 - coef * s1 * s2;
    };
    auto prominencia = [&](double f0) {
        double tono = 0, vecinos = 0;
        for (int h = 1; h <= 3; ++h) {
            tono += potencia(f0 * h);
            vecinos += 0.5 * (potencia(f0 * h - 4) + potencia(f0 * h + 4));
        }
        return 10 * std::log10((tono + 1e-20) / (vecinos + 1e-20));
    };
    suma50_ += prominencia(50);
    suma60_ += prominencia(60);
    ++bloques_;
}

double DetectorZumbido::frecuencia(double *prominenciaDb) const {
    if (bloques_ == 0) { if (prominenciaDb) *prominenciaDb = 0; return 0; }
    const double p50 = suma50_ / bloques_, p60 = suma60_ / bloques_;
    const double mejor = std::max(p50, p60);
    if (prominenciaDb) *prominenciaDb = mejor;
    if (mejor < 10) return 0;
    return p50 >= p60 ? 50 : 60;
}

// ───────────────────────── Análisis automático ─────────────────────────

struct Analizador::Impl {
    Impl(double fs, int canales) : fs(fs), canales(canales), medidor(fs, canales), zumbido(fs) {
        tamMarco = std::max(1, int(fs * 0.05));
        ventanaClics.reserve(4096);
    }
    double fs;
    int canales;
    MedidorSonoridad medidor;
    DetectorZumbido zumbido;
    std::vector<float> mono;
    int tamMarco;
    double energiaMarco = 0;
    int enMarco = 0;
    std::vector<float> marcosDb;
    long long total = 0, planas = 0, clics = 0;
    std::vector<float> ventanaClics;
    std::vector<float> ultimo = {};  // por canal: última muestra y longitud de la racha plana
    std::vector<int> racha;

    void cerrarVentanaClics() {
        const int n = int(ventanaClics.size());
        if (n < 64) { ventanaClics.clear(); return; }
        std::vector<float> d(size_t(n), 0.0f);
        for (int i = 2; i < n; ++i) d[size_t(i)] = std::fabs(ventanaClics[size_t(i)] - 2 * ventanaClics[size_t(i - 1)] + ventanaClics[size_t(i - 2)]);
        std::vector<float> o(d);
        std::nth_element(o.begin(), o.begin() + n / 2, o.end());
        const float umbral = std::max(25 * o[size_t(n / 2)], 2e-3f);
        int i = 2;
        while (i < n) {
            if (d[size_t(i)] > umbral && picoAislado(d.data(), i, n, 10.0f)) { ++clics; i += int(fs * 0.005); } else ++i;
        }
        ventanaClics.clear();
    }

    void anadir(const float *const *x, int n) {
        medidor.anadir(x, n);
        if (int(mono.size()) < n) mono.resize(size_t(n));
        if (ultimo.empty()) { ultimo.assign(size_t(canales), 0.0f); racha.assign(size_t(canales), 0); }
        for (int i = 0; i < n; ++i) {
            float m = 0;
            for (int c = 0; c < canales; ++c) {
                const float v = x[c][i];
                m += v;
                // Techos planos: 3 o más muestras seguidas iguales y fuertes.
                if (std::fabs(v) >= 0.3f && std::fabs(v - ultimo[size_t(c)]) <= 1e-4f) {
                    if (++racha[size_t(c)] == 2) planas += 3; else if (racha[size_t(c)] > 2) ++planas;
                } else racha[size_t(c)] = 0;
                ultimo[size_t(c)] = v;
            }
            m /= canales;
            mono[size_t(i)] = m;
            energiaMarco += double(m) * m;
            if (++enMarco == tamMarco) {
                const double rms = std::sqrt(energiaMarco / tamMarco);
                if (rms > 1e-6) marcosDb.push_back(float(linealADb(rms)));
                energiaMarco = 0; enMarco = 0;
            }
            ventanaClics.push_back(m);
            if (ventanaClics.size() == 4096) cerrarVentanaClics();
        }
        zumbido.anadir(mono.data(), n);
        total += n;
    }

    Analisis resultado() {
        Analisis a;
        a.lufs = medidor.integrada();
        a.picoDb = linealADb(medidor.picoMuestra());
        if (!marcosDb.empty()) {
            std::vector<float> o(marcosDb);
            std::sort(o.begin(), o.end());
            a.ruidoDb = o[o.size() / 10];
            a.vozDb = o[std::min(o.size() - 1, o.size() * 9 / 10)];
            a.snrDb = a.vozDb - a.ruidoDb;
        }
        double prom = 0;
        a.zumbidoHz = zumbido.frecuencia(&prom);
        a.zumbidoDb = prom;
        a.saturacionPct = total > 0 ? 100.0 * double(planas) / (double(total) * canales) : 0;
        const double minutos = double(total) / fs / 60.0;
        a.clicsPorMin = minutos > 0 ? double(clics) / minutos : 0;
        return a;
    }
};

Analizador::Analizador(double fs, int canales) : d_(std::make_unique<Impl>(fs, canales)) {}
Analizador::~Analizador() = default;
void Analizador::anadir(const float *const *x, int n) { d_->anadir(x, n); }
Analisis Analizador::resultado() { return d_->resultado(); }

}  // namespace vozclara
