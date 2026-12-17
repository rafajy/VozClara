#include "dsp/tramos.h"

#include <algorithm>
#include <cmath>
#include <cstdio>
#include <memory>

#include "dsp/biquad.h"

namespace vozclara {

namespace {

constexpr int kBloque = 8192;

struct Archivo {
    FILE *f = nullptr;
    explicit Archivo(const char *ruta, const char *modo) { f = std::fopen(ruta, modo); }
    ~Archivo() { if (f) std::fclose(f); }
    Archivo(const Archivo &) = delete;
    Archivo &operator=(const Archivo &) = delete;
};

/** Lee y escribe bloques convirtiendo entre intercalado y planar. */
class Lector {
public:
    Lector(FILE *f, int canales) : f_(f), canales_(canales), inter_(size_t(kBloque) * canales), planar_(canales, std::vector<float>(kBloque)) {
        for (int c = 0; c < canales; ++c) punteros_.push_back(planar_[c].data());
    }
    bool ir(int64_t pos) { return fseeko(f_, off_t(pos) * canales_ * 4, SEEK_SET) == 0; }
    /** Lee hasta n ≤ kBloque muestras por canal; devuelve las leídas. */
    int leer(int n) {
        const size_t got = std::fread(inter_.data(), sizeof(float) * canales_, size_t(n), f_);
        for (size_t i = 0; i < got; ++i) for (int c = 0; c < canales_; ++c) planar_[c][i] = inter_[i * canales_ + c];
        return int(got);
    }
    float *const *datos() { return punteros_.data(); }

private:
    FILE *f_;
    int canales_;
    std::vector<float> inter_;
    std::vector<std::vector<float>> planar_;
    std::vector<float *> punteros_;
};

class Escritor {
public:
    Escritor(FILE *f, int canales) : f_(f), canales_(canales), inter_(size_t(kBloque) * canales) {}
    bool escribir(const float *const *x, int n, int desde = 0) {
        for (int i = 0; i < n; ++i) for (int c = 0; c < canales_; ++c) inter_[size_t(i) * canales_ + c] = x[c][desde + i];
        return std::fwrite(inter_.data(), sizeof(float) * canales_, size_t(n), f_) == size_t(n);
    }
    /** Copia [desde, hasta) del lector sin cambios. */
    bool copiar(Lector &l, int64_t desde, int64_t hasta) {
        if (hasta <= desde) return true;
        if (!l.ir(desde)) return false;
        int64_t pos = desde;
        while (pos < hasta) {
            const int n = l.leer(int(std::min<int64_t>(kBloque, hasta - pos)));
            if (n <= 0) return false;
            if (!escribir(l.datos(), n)) return false;
            pos += n;
        }
        return true;
    }

private:
    FILE *f_;
    int canales_;
    std::vector<float> inter_;
};

/** Peso del audio tratado (0–1) en la posición t: 0 fuera del tramo, rampa de [f] muestras en cada borde. */
inline double pesoTratado(int64_t t, int64_t a, int64_t b, int64_t f) {
    if (t < a || t >= b) return 0;
    if (f <= 0) return 1;
    double u = 1;
    if (t < a + f) u = (double(t - a) + 0.5) / double(f);
    if (t >= b - f) u = std::min(u, (double(b - t) - 0.5) / double(f));
    u = std::clamp(u, 0.0, 1.0);
    // Curva de igual ganancia (seno al cuadrado): el audio tratado y el original están correlados.
    const double s = std::sin(u * kPi / 2);
    return s * s;
}

struct Avance {
    OyenteProgreso *o;
    double total;
    double hecho = 0;
    int cuenta = 0;
    bool seguir(double mas) {
        hecho += mas;
        if (!o || ++cuenta % 8 != 0) return true;
        return o->informar(total > 0 ? std::min(1.0, hecho / total) : 0);
    }
};

/** Detecta silencios (marcos de 10 ms) en [a, b) y devuelve los intervalos a quitar. */
bool detectarSilencios(FILE *f, double fs, int canales, const std::vector<float> &p, int64_t a, int64_t b, std::vector<int64_t> &quitados) {
    Lector l(f, canales);
    if (!l.ir(a)) return false;
    const int marco = std::max(1, int(fs * 0.01));
    std::vector<float> db;
    double e = 0; int en = 0;
    int64_t pos = a;
    while (pos < b) {
        const int n = l.leer(int(std::min<int64_t>(kBloque, b - pos)));
        if (n <= 0) break;
        for (int i = 0; i < n; ++i) {
            float m = 0;
            for (int c = 0; c < canales; ++c) m += l.datos()[c][i];
            m /= canales;
            e += double(m) * m;
            if (++en == marco) { db.push_back(float(linealADb(std::sqrt(e / marco)))); e = 0; en = 0; }
        }
        pos += n;
    }
    if (db.empty()) return true;
    double umbral = p.size() > 0 ? p[0] : 0;
    if (umbral >= 0) {
        std::vector<float> o(db);
        std::sort(o.begin(), o.end());
        umbral = std::clamp(double(o[o.size() / 10]) + 8.0, -70.0, -25.0);
    }
    const int64_t minimo = int64_t((p.size() > 1 ? p[1] : 1000) * 0.001 * fs);
    const int64_t dejar = int64_t((p.size() > 2 ? p[2] : 300) * 0.001 * fs);
    size_t i = 0;
    while (i < db.size()) {
        if (db[i] >= umbral) { ++i; continue; }
        size_t j = i;
        while (j + 1 < db.size() && db[j + 1] < umbral) ++j;
        const int64_t s = a + int64_t(i) * marco, t = std::min(b, a + int64_t(j + 1) * marco);
        if (t - s >= minimo && t - s > dejar) {
            const int64_t q0 = s + dejar / 2, q1 = t - (dejar - dejar / 2);
            if (q1 > q0) { quitados.push_back(q0); quitados.push_back(q1); }
        }
        i = j + 1;
    }
    return true;
}

/** Escribe la entrada sin los intervalos [quitados], con fundidos cruzados de igual potencia en las uniones. */
int eliminarIntervalos(FILE *fin, FILE *fout, double fs, int canales, int64_t N, const std::vector<int64_t> &quitados, Avance &av) {
    // Tramos que se conservan.
    std::vector<std::pair<int64_t, int64_t>> quedan;
    int64_t desde = 0;
    for (size_t k = 0; k + 1 < quitados.size(); k += 2) {
        if (quitados[k] > desde) quedan.push_back({desde, quitados[k]});
        desde = std::max(desde, quitados[k + 1]);
    }
    if (desde < N) quedan.push_back({desde, N});
    Lector l(fin, canales), l2(fin, canales);
    Escritor w(fout, canales);
    const int64_t X = std::max<int64_t>(1, int64_t(fs * 0.01));
    std::vector<std::vector<float>> mezcla(canales, std::vector<float>(kBloque));
    std::vector<float *> pm; for (auto &v : mezcla) pm.push_back(v.data());
    for (size_t q = 0; q < quedan.size(); ++q) {
        const int64_t k0 = quedan[q].first, k1 = quedan[q].second;
        const bool hayAnterior = k0 > 0;  // se quitó audio antes: fundido de entrada si es el primero
        const bool haySiguiente = q + 1 < quedan.size();
        const int64_t e = haySiguiente ? quedan[q + 1].first : N;
        // Longitud del fundido de salida: cabe en este tramo y en el hueco quitado.
        int64_t xf = 0;
        if (k1 < N) xf = std::min({X, k1 - k0, haySiguiente ? e - k1 : X});
        int64_t xi = (q == 0 && hayAnterior) ? std::min(X, k1 - k0 - xf) : 0;
        // Cuerpo con el fundido de entrada inicial.
        if (!l.ir(k0)) return TRAMO_ERROR_LECTURA;
        int64_t pos = k0;
        const int64_t finCuerpo = k1 - xf;
        while (pos < finCuerpo) {
            const int n = l.leer(int(std::min<int64_t>(kBloque, finCuerpo - pos)));
            if (n <= 0) return TRAMO_ERROR_LECTURA;
            for (int i = 0; i < n && pos + i < k0 + xi; ++i) {
                const double g = std::sin((double(pos + i - k0) + 0.5) / double(xi) * kPi / 2);
                for (int c = 0; c < canales; ++c) l.datos()[c][i] *= float(g);
            }
            if (!w.escribir(l.datos(), n)) return TRAMO_ERROR_ESCRITURA;
            pos += n;
            if (!av.seguir(n)) return TRAMO_CANCELADO;
        }
        if (xf <= 0) continue;
        // Unión: final de este tramo (bajando) + final del hueco quitado (subiendo) → empieza el siguiente sin saltos.
        if (!l.ir(k1 - xf)) return TRAMO_ERROR_LECTURA;
        const int n1 = l.leer(int(xf));
        int n2 = 0;
        if (haySiguiente) { if (!l2.ir(e - xf)) return TRAMO_ERROR_LECTURA; n2 = l2.leer(int(xf)); }
        for (int i = 0; i < n1; ++i) {
            const double u = (double(i) + 0.5) / double(xf);
            const double gOut = std::cos(u * kPi / 2), gIn = std::sin(u * kPi / 2);
            for (int c = 0; c < canales; ++c) {
                const float b = i < n2 ? l2.datos()[c][i] : 0.0f;
                mezcla[c][i] = float(l.datos()[c][i] * gOut + (haySiguiente ? b * gIn : 0.0));
            }
        }
        if (!w.escribir(pm.data(), n1)) return TRAMO_ERROR_ESCRITURA;
    }
    return TRAMO_OK;
}

}  // namespace

int64_t muestrasArchivo(const char *ruta, int canales) {
    Archivo a(ruta, "rb");
    if (!a.f) return -1;
    if (fseeko(a.f, 0, SEEK_END) != 0) return -1;
    return int64_t(ftello(a.f)) / (4 * canales);
}

int aplicarOperacion(const char *entrada, const char *salida, double fs, int canales, int tipo,
                     const std::vector<float> &p, int64_t inicio, int64_t fin, int fundido,
                     std::vector<int64_t> &quitados, OyenteProgreso *oyente) {
    const int64_t N = muestrasArchivo(entrada, canales);
    if (N < 0) return TRAMO_ERROR_LECTURA;
    Archivo ain(entrada, "rb"), aout(salida, "wb");
    if (!ain.f) return TRAMO_ERROR_LECTURA;
    if (!aout.f) return TRAMO_ERROR_ESCRITURA;
    const bool todo = inicio < 0 || fin < 0 || (inicio <= 0 && fin >= N);
    const int64_t a = todo ? 0 : std::clamp<int64_t>(inicio, 0, N);
    const int64_t b = todo ? N : std::clamp<int64_t>(fin, 0, N);
    Lector l(ain.f, canales);
    Escritor w(aout.f, canales);
    quitados.clear();

    // ── Operaciones que cambian la duración ──
    if (tipo == CORTAR || tipo == RECORTAR || tipo == RECORTAR_SILENCIOS) {
        if (tipo == CORTAR) { if (!todo && b > a) { quitados.push_back(a); quitados.push_back(b); } }
        else if (tipo == RECORTAR) {
            if (a > 0) { quitados.push_back(0); quitados.push_back(a); }
            if (b < N) { quitados.push_back(b); quitados.push_back(N); }
        } else if (!detectarSilencios(ain.f, fs, canales, p, a, b, quitados)) return TRAMO_ERROR_LECTURA;
        Avance av{oyente, double(N)};
        return eliminarIntervalos(ain.f, aout.f, fs, canales, N, quitados, av);
    }

    if (b <= a) return w.copiar(l, 0, N) ? TRAMO_OK : TRAMO_ERROR_ESCRITURA;

    // ── Fundidos de entrada/salida en los bordes del ámbito ──
    if (tipo == FUNDIDOS) {
        const int64_t fi = std::min<int64_t>(int64_t((p.size() > 0 ? p[0] : 0) * 0.001 * fs), b - a);
        const int64_t fo = std::min<int64_t>(int64_t((p.size() > 1 ? p[1] : 0) * 0.001 * fs), b - a);
        if (!w.copiar(l, 0, a)) return TRAMO_ERROR_ESCRITURA;
        if (!l.ir(a)) return TRAMO_ERROR_LECTURA;
        Avance av{oyente, double(b - a)};
        for (int64_t pos = a; pos < b;) {
            const int n = l.leer(int(std::min<int64_t>(kBloque, b - pos)));
            if (n <= 0) return TRAMO_ERROR_LECTURA;
            for (int i = 0; i < n; ++i) {
                const int64_t t = pos + i;
                double g = 1;
                if (fi > 0 && t < a + fi) g *= std::sin((double(t - a) + 0.5) / double(fi) * kPi / 2);
                if (fo > 0 && t >= b - fo) g *= std::sin((double(b - t) - 0.5) / double(fo) * kPi / 2);
                for (int c = 0; c < canales; ++c) l.datos()[c][i] *= float(g * g);
            }
            if (!w.escribir(l.datos(), n)) return TRAMO_ERROR_ESCRITURA;
            pos += n;
            if (!av.seguir(n)) return TRAMO_CANCELADO;
        }
        return w.copiar(l, b, N) ? TRAMO_OK : TRAMO_ERROR_ESCRITURA;
    }

    std::unique_ptr<Procesador> proc = crearEfecto(tipo, p, fs, canales);
    if (!proc) return TRAMO_ERROR_TIPO;
    const int64_t margen = todo ? 0 : int64_t(fs);  // 1 s para que filtros y compresores arranquen estabilizados
    const int64_t ra = std::max<int64_t>(0, a - margen), rb = std::min<int64_t>(N, b + margen);
    Avance av{oyente, double(rb - ra) + (proc->necesitaAnalisis() ? double(b - a) : 0.0)};

    // Pasada de análisis: solo el ámbito.
    if (proc->necesitaAnalisis()) {
        if (!l.ir(a)) return TRAMO_ERROR_LECTURA;
        for (int64_t pos = a; pos < b;) {
            const int n = l.leer(int(std::min<int64_t>(kBloque, b - pos)));
            if (n <= 0) return TRAMO_ERROR_LECTURA;
            proc->analizar(l.datos(), n);
            pos += n;
            if (!av.seguir(n)) return TRAMO_CANCELADO;
        }
        proc->finAnalisis();
    }

    if (!w.copiar(l, 0, ra)) return TRAMO_ERROR_ESCRITURA;
    const int L = proc->latencia();
    const int64_t f = todo ? 0 : std::min<int64_t>(std::max(0, fundido), (b - a) / 2);
    // Cola de muestras originales (para mezclar con la salida retrasada L muestras).
    std::vector<std::vector<float>> seco(canales);
    size_t leidoSeco = 0;
    std::vector<std::vector<float>> mez(canales, std::vector<float>(kBloque));
    std::vector<float *> pm; for (auto &v : mez) pm.push_back(v.data());
    std::vector<std::vector<float>> ceros(canales, std::vector<float>(kBloque, 0.0f));
    std::vector<float *> pc; for (auto &v : ceros) pc.push_back(v.data());
    int64_t descartar = L;
    int64_t t = ra;           // posición de la siguiente muestra de salida
    int64_t pendientes = L;   // ceros que faltan por meter al final para vaciar el procesador
    if (!l.ir(ra)) return TRAMO_ERROR_LECTURA;
    int64_t pos = ra;
    while (t < rb) {
        float *const *bloque;
        int n;
        if (pos < rb) {
            n = l.leer(int(std::min<int64_t>(kBloque, rb - pos)));
            if (n <= 0) return TRAMO_ERROR_LECTURA;
            bloque = l.datos();
            for (int c = 0; c < canales; ++c) seco[c].insert(seco[c].end(), bloque[c], bloque[c] + n);
            pos += n;
        } else {
            n = int(std::min<int64_t>(kBloque, pendientes));
            if (n <= 0) break;
            for (auto &v : ceros) std::fill(v.begin(), v.begin() + n, 0.0f);
            bloque = pc.data();
            pendientes -= n;
        }
        proc->procesar(bloque, n);
        int inicioUtil = 0;
        if (descartar > 0) { inicioUtil = int(std::min<int64_t>(descartar, n)); descartar -= inicioUtil; }
        const int util = n - inicioUtil;
        if (util > 0) {
            for (int i = 0; i < util; ++i) {
                const double wgt = todo ? 1.0 : pesoTratado(t + i, a, b, f);
                for (int c = 0; c < canales; ++c) {
                    const float s = seco[c][leidoSeco + i];
                    const float h = bloque[c][inicioUtil + i];
                    mez[c][i] = wgt >= 1.0 ? h : (wgt <= 0.0 ? s : float(s * (1 - wgt) + h * wgt));
                }
            }
            if (!w.escribir(pm.data(), util)) return TRAMO_ERROR_ESCRITURA;
            leidoSeco += size_t(util);
            t += util;
            if (leidoSeco > size_t(4 * kBloque)) {
                for (auto &v : seco) v.erase(v.begin(), v.begin() + long(leidoSeco));
                leidoSeco = 0;
            }
        }
        if (!av.seguir(n)) return TRAMO_CANCELADO;
    }
    if (t != rb) return TRAMO_ERROR_LECTURA;
    return w.copiar(l, rb, N) ? TRAMO_OK : TRAMO_ERROR_ESCRITURA;
}

namespace {

/** Recibe bloques de audio planar en orden. */
class Sumidero {
public:
    virtual ~Sumidero() = default;
    virtual bool recibir(const float *const *x, int n) = 0;
};

class SumideroArchivo : public Sumidero {
public:
    SumideroArchivo(FILE *f, int canales) : w_(f, canales) {}
    bool recibir(const float *const *x, int n) override { escritas += n; return w_.escribir(x, n); }
    int64_t escritas = 0;

private:
    Escritor w_;
};

/**
 * Un efecto de la cadena como transformación de flujo con la misma semántica que [aplicarOperacion]: fuera de
 * [ra, rb) deja pasar el audio; dentro lo procesa (empezando en ra con el estado inicial), compensa la latencia
 * vaciando el procesador con ceros al llegar a rb y mezcla con el original según el peso del tramo.
 */
class Etapa : public Sumidero {
public:
    Etapa(std::unique_ptr<Procesador> proc, int64_t N, const PasoCadena &paso, double /*fs*/, int canales, double margenFs)
        : proc_(std::move(proc)), canales_(canales) {
        todo_ = paso.inicio < 0 || paso.fin < 0 || (paso.inicio <= 0 && paso.fin >= N);
        a_ = todo_ ? 0 : std::clamp<int64_t>(paso.inicio, 0, N);
        b_ = todo_ ? N : std::clamp<int64_t>(paso.fin, 0, N);
        activo_ = b_ > a_;
        const int64_t margen = todo_ ? 0 : int64_t(margenFs);
        ra_ = std::max<int64_t>(0, a_ - margen);
        rb_ = std::min<int64_t>(N, b_ + margen);
        f_ = todo_ ? 0 : std::min<int64_t>(std::max(0, paso.fundido), (b_ - a_) / 2);
        descartar_ = pendientes_ = proc_->latencia();
        trabajo_.assign(canales, std::vector<float>(kBloque));
        mez_.assign(canales, std::vector<float>(kBloque));
        seco_.resize(canales);
        for (int c = 0; c < canales; ++c) { pt_.push_back(trabajo_[c].data()); pm_.push_back(mez_[c].data()); }
        desplazado_.resize(canales);
    }
    void conectar(Sumidero *sig) { sig_ = sig; }
    Procesador &procesador() { return *proc_; }
    int64_t a() const { return a_; }
    int64_t b() const { return b_; }
    bool activo() const { return activo_; }
    /** Todas las muestras de entrada han salido (incluida la cola del procesador). */
    bool completa(int64_t N) const { return tIn_ == N && tOut_ == N; }

    bool recibir(const float *const *x, int n) override {
        int i = 0;
        while (i < n) {
            if (!activo_ || tIn_ < ra_ || tIn_ >= rb_) {
                const int64_t lim = (activo_ && tIn_ < ra_) ? ra_ : INT64_MAX;
                const int m = int(std::min<int64_t>(n - i, lim - tIn_));
                if (!sig_->recibir(desde(x, i), m)) return false;
                tIn_ += m; tOut_ += m; i += m;
                continue;
            }
            const int m = int(std::min<int64_t>(n - i, rb_ - tIn_));
            for (int c = 0; c < canales_; ++c) {
                std::copy(x[c] + i, x[c] + i + m, trabajo_[c].begin());
                seco_[c].insert(seco_[c].end(), x[c] + i, x[c] + i + m);
            }
            proc_->procesar(pt_.data(), m);
            if (!emitir(m)) return false;
            tIn_ += m; i += m;
            if (tIn_ == rb_ && !vaciar()) return false;
        }
        return true;
    }

private:
    const float *const *desde(const float *const *x, int i) {
        for (int c = 0; c < canales_; ++c) desplazado_[c] = x[c] + i;
        return desplazado_.data();
    }

    /** Vacía el procesador con ceros (latencia) al llegar al final de su región. */
    bool vaciar() {
        while (pendientes_ > 0) {
            const int n = int(std::min<int64_t>(kBloque, pendientes_));
            for (auto &v : trabajo_) std::fill(v.begin(), v.begin() + n, 0.0f);
            proc_->procesar(pt_.data(), n);
            pendientes_ -= n;
            if (!emitir(n)) return false;
        }
        return true;
    }

    /** Saca la parte útil de los n valores de trabajo_ (tras descartar la latencia), mezclada con el original. */
    bool emitir(int n) {
        int inicioUtil = 0;
        if (descartar_ > 0) { inicioUtil = int(std::min<int64_t>(descartar_, n)); descartar_ -= inicioUtil; }
        const int util = n - inicioUtil;
        if (util <= 0) return true;
        for (int i = 0; i < util; ++i) {
            const double wgt = todo_ ? 1.0 : pesoTratado(tOut_ + i, a_, b_, f_);
            for (int c = 0; c < canales_; ++c) {
                const float s = seco_[c][leidoSeco_ + i];
                const float h = trabajo_[c][inicioUtil + i];
                mez_[c][i] = wgt >= 1.0 ? h : (wgt <= 0.0 ? s : float(s * (1 - wgt) + h * wgt));
            }
        }
        leidoSeco_ += size_t(util);
        tOut_ += util;
        if (leidoSeco_ > size_t(4 * kBloque)) {
            for (auto &v : seco_) v.erase(v.begin(), v.begin() + long(leidoSeco_));
            leidoSeco_ = 0;
        }
        return sig_->recibir(pm_.data(), util);
    }

    std::unique_ptr<Procesador> proc_;
    int canales_;
    bool todo_ = true, activo_ = true;
    int64_t a_ = 0, b_ = 0, ra_ = 0, rb_ = 0, f_ = 0;
    int64_t descartar_ = 0, pendientes_ = 0;
    int64_t tIn_ = 0, tOut_ = 0;
    Sumidero *sig_ = nullptr;
    std::vector<std::vector<float>> trabajo_, mez_, seco_;
    size_t leidoSeco_ = 0;
    std::vector<float *> pt_, pm_;
    std::vector<const float *> desplazado_;
};

}  // namespace

bool necesitaAnalisis(int tipo, const std::vector<float> &p, double fs, int canales) {
    auto proc = crearEfecto(tipo, p, fs, canales);
    return proc && proc->necesitaAnalisis();
}

int aplicarCadena(const char *entrada, const char *salida, double fs, int canales, const std::vector<PasoCadena> &pasos,
                  OyenteProgreso *oyente) {
    if (pasos.empty()) return TRAMO_ERROR_TIPO;
    const int64_t N = muestrasArchivo(entrada, canales);
    if (N < 0) return TRAMO_ERROR_LECTURA;
    std::vector<std::unique_ptr<Etapa>> etapas;
    for (size_t k = 0; k < pasos.size(); ++k) {
        auto proc = crearEfecto(pasos[k].tipo, pasos[k].parametros, fs, canales);
        if (!proc) return TRAMO_ERROR_TIPO;
        if (k > 0 && proc->necesitaAnalisis()) return TRAMO_ERROR_TIPO;
        etapas.push_back(std::make_unique<Etapa>(std::move(proc), N, pasos[k], fs, canales, fs));
    }
    Archivo ain(entrada, "rb"), aout(salida, "wb");
    if (!ain.f) return TRAMO_ERROR_LECTURA;
    if (!aout.f) return TRAMO_ERROR_ESCRITURA;
    SumideroArchivo fin(aout.f, canales);
    for (size_t k = 0; k < etapas.size(); ++k) etapas[k]->conectar(k + 1 < etapas.size() ? static_cast<Sumidero *>(etapas[k + 1].get()) : &fin);
    Lector l(ain.f, canales);
    Etapa &primera = *etapas[0];
    const bool analiza = primera.activo() && primera.procesador().necesitaAnalisis();
    Avance av{oyente, double(N) + (analiza ? double(primera.b() - primera.a()) : 0.0)};
    if (analiza) {
        if (!l.ir(primera.a())) return TRAMO_ERROR_LECTURA;
        for (int64_t pos = primera.a(); pos < primera.b();) {
            const int n = l.leer(int(std::min<int64_t>(kBloque, primera.b() - pos)));
            if (n <= 0) return TRAMO_ERROR_LECTURA;
            primera.procesador().analizar(l.datos(), n);
            pos += n;
            if (!av.seguir(n)) return TRAMO_CANCELADO;
        }
        primera.procesador().finAnalisis();
    }
    if (!l.ir(0)) return TRAMO_ERROR_LECTURA;
    for (int64_t pos = 0; pos < N;) {
        const int n = l.leer(int(std::min<int64_t>(kBloque, N - pos)));
        if (n <= 0) return TRAMO_ERROR_LECTURA;
        if (!primera.recibir(l.datos(), n)) return TRAMO_ERROR_ESCRITURA;
        pos += n;
        if (!av.seguir(n)) return TRAMO_CANCELADO;
    }
    for (auto &e : etapas) if (!e->completa(N)) return TRAMO_ERROR_LECTURA;
    if (fin.escritas != N) return TRAMO_ERROR_ESCRITURA;
    return TRAMO_OK;
}

int analizarArchivo(const char *entrada, double fs, int canales, int64_t inicio, int64_t fin, Analisis &resultado, OyenteProgreso *oyente) {
    const int64_t N = muestrasArchivo(entrada, canales);
    if (N < 0) return TRAMO_ERROR_LECTURA;
    Archivo ain(entrada, "rb");
    if (!ain.f) return TRAMO_ERROR_LECTURA;
    const bool todo = inicio < 0 || fin < 0;
    const int64_t a = todo ? 0 : std::clamp<int64_t>(inicio, 0, N), b = todo ? N : std::clamp<int64_t>(fin, 0, N);
    Lector l(ain.f, canales);
    if (!l.ir(a)) return TRAMO_ERROR_LECTURA;
    Analizador an(fs, canales);
    Avance av{oyente, double(b - a)};
    for (int64_t pos = a; pos < b;) {
        const int n = l.leer(int(std::min<int64_t>(kBloque, b - pos)));
        if (n <= 0) return TRAMO_ERROR_LECTURA;
        an.anadir(l.datos(), n);
        pos += n;
        if (!av.seguir(n)) return TRAMO_CANCELADO;
    }
    resultado = an.resultado();
    return TRAMO_OK;
}

int silenciosArchivo(const char *entrada, double fs, int canales, const std::vector<float> &p, int64_t inicio, int64_t fin,
                     std::vector<int64_t> &quitados) {
    const int64_t N = muestrasArchivo(entrada, canales);
    if (N < 0) return TRAMO_ERROR_LECTURA;
    Archivo ain(entrada, "rb");
    if (!ain.f) return TRAMO_ERROR_LECTURA;
    const bool todo = inicio < 0 || fin < 0;
    const int64_t a = todo ? 0 : std::clamp<int64_t>(inicio, 0, N), b = todo ? N : std::clamp<int64_t>(fin, 0, N);
    quitados.clear();
    return detectarSilencios(ain.f, fs, canales, p, a, b, quitados) ? TRAMO_OK : TRAMO_ERROR_LECTURA;
}

}  // namespace vozclara
