#include "mejora/dpdfnet.h"

#include <dlfcn.h>

#include <algorithm>
#include <cmath>
#include <complex>
#include <cstring>

#include "dsp/fft.h"
#include "ort/onnxruntime_c_api.h"

namespace vozclara {

namespace {

constexpr double kPi = 3.14159265358979323846;
/** Tramas de retardo entre la entrada y la salida de la red para el límite de atenuación (como sherpa-onnx). */
constexpr int kDesfaseLimite = 4;

std::vector<float> leerLista(const std::string &s) {
    std::vector<float> v;
    size_t i = 0;
    while (i < s.size()) {
        size_t j = s.find(',', i);
        if (j == std::string::npos) j = s.size();
        if (j > i) v.push_back(std::strtof(s.substr(i, j - i).c_str(), nullptr));
        i = j + 1;
    }
    return v;
}

/**
 * FFT compleja de base mixta (factores 4, 2, 3, 5 y otros por DFT directa), al estilo de kissfft: 320 = 4³·5 y
 * 960 = 4³·3·5, los tamaños de DPDFNet a 16 y 48 kHz. Signo directo e^{-iωt}. En double (barato a estos tamaños).
 * Parecido con sherpa-onnx en el PC: 136 dB con el modelo de 16 kHz; 41 dB con el de 48 kHz, que amplifica el redondeo
 * (sherpa contra sí mismo con la entrada perturbada 1e-7: 39,8 dB), así que es el límite numérico, no una diferencia.
 */
class FftMixta {
public:
    explicit FftMixta(int n) : n_(n), giros_(size_t(n)) {
        for (int i = 0; i < n; ++i) giros_[size_t(i)] = std::polar(1.0, -2 * kPi * i / n);
        int m = n;
        for (int p : {4, 2, 3, 5}) while (m % p == 0) { factores_.push_back(p); m /= p; }
        for (int p = 7; m > 1; ++p) while (m % p == 0) { factores_.push_back(p); m /= p; }
    }
    int tamano() const { return n_; }
    /** Sin estado mutable: varias redes la usan a la vez. */
    void directa(const std::complex<double> *x, std::complex<double> *y) const { trabajo(y, x, 1, 0, n_); }

private:
    void trabajo(std::complex<double> *y, const std::complex<double> *x, int paso, size_t f, int n) const {
        const int p = factores_[f], m = n / p;
        if (m == 1) { for (int q = 0; q < p; ++q) y[q] = x[size_t(q) * paso]; }
        else for (int q = 0; q < p; ++q) trabajo(y + q * m, x + size_t(q) * paso, paso * p, f + 1, m);
        // Mariposa genérica de base p sobre las p subtransformadas de m puntos.
        std::complex<double> pila[8];
        std::vector<std::complex<double>> grande;
        std::complex<double> *aux_ = pila;
        if (p > 8) { grande.resize(size_t(p)); aux_ = grande.data(); }
        for (int u = 0; u < m; ++u) {
            for (int q = 0; q < p; ++q) aux_[size_t(q)] = y[u + q * m];
            for (int q1 = 0; q1 < p; ++q1) {
                const int k = u + q1 * m;
                std::complex<double> s = aux_[0];
                int idx = 0;
                for (int q = 1; q < p; ++q) {
                    idx += paso * k; idx %= n_;
                    s += aux_[size_t(q)] * giros_[size_t(idx)];
                }
                y[k] = s;
            }
        }
    }
    int n_;
    std::vector<std::complex<double>> giros_;
    std::vector<int> factores_;
};

}  // namespace

struct DpdfNet::Impl {
    void *lib = nullptr;
    const OrtApi *api = nullptr;
    OrtEnv *env = nullptr;
    OrtSessionOptions *opciones = nullptr;
    OrtPrepackedWeightsContainer *pesos = nullptr;
    OrtMemoryInfo *memoria = nullptr;
    std::vector<OrtSession *> sesiones;
    std::string entSpec, entEstado, salSpec, salEstado;

    // Metadatos del modelo.
    int frecuencia = 16000, nFft = 320, salto = 160, ventanaLong = 320, bins = 161;
    int64_t tamEstado = 0;
    std::vector<float> estadoInicial;
    std::vector<float> ventana;      // Vorbis de nFft
    std::unique_ptr<FftMixta> fft;   // tamaño nFft (no potencia de 2)

    bool bien(OrtStatus *s, std::string *error) {
        if (!s) return true;
        if (error) *error = api->GetErrorMessage(s);
        api->ReleaseStatus(s);
        return false;
    }

    ~Impl() {
        if (!api) return;
        for (auto *s : sesiones) if (s) api->ReleaseSession(s);
        if (memoria) api->ReleaseMemoryInfo(memoria);
        if (pesos) api->ReleasePrepackedWeightsContainer(pesos);
        if (opciones) api->ReleaseSessionOptions(opciones);
        if (env) api->ReleaseEnv(env);
        // La biblioteca no se descarga: sherpa-onnx la sigue usando.
    }

    /** DFT real de una trama de nFft (convenio de kaldi/torch: e^{-iωt}); bins = nFft/2 + 1. [c]: nFft complejos de trabajo. */
    void dft(const float *x, float *re, float *im, std::complex<double> *c, std::complex<double> *salida) const {
        for (int t = 0; t < nFft; ++t) c[t] = {x[t], 0.0};
        fft->directa(c, salida);
        for (int k = 0; k < bins; ++k) { re[k] = float(salida[k].real()); im[k] = float(salida[k].imag()); }
        im[0] = 0.f; im[nFft / 2] = 0.f;
    }

    /** DFT inversa (1/nFft) con simetría hermítica; la parte imaginaria de los bins 0 y nFft/2 no cuenta (como kaldi). */
    void idft(const float *re, const float *im, float *x, std::complex<double> *c, std::complex<double> *salida) const {
        // x = conj(FFT(conj(X))) / n; solo interesa la parte real.
        c[0] = {re[0], 0.0};
        c[nFft / 2] = {re[nFft / 2], 0.0};
        for (int k = 1; k < nFft / 2; ++k) { c[k] = {re[k], -im[k]}; c[nFft - k] = {re[k], im[k]}; }
        fft->directa(c, salida);
        const double inv = 1.0 / nFft;
        for (int t = 0; t < nFft; ++t) x[t] = float(salida[t].real() * inv);
    }
};

std::unique_ptr<DpdfNet> DpdfNet::crear(const char *libOrt, const char *modelo, int redes, std::string *error) {
    std::unique_ptr<DpdfNet> r(new DpdfNet());
    r->d_ = std::make_unique<Impl>();
    Impl &d = *r->d_;
    d.lib = dlopen(libOrt, RTLD_NOW | RTLD_LOCAL);
    if (!d.lib) { if (error) *error = std::string("dlopen: ") + (dlerror() ?: "?"); return nullptr; }
    using FnBase = const OrtApiBase *(*)();
    auto base = reinterpret_cast<FnBase>(dlsym(d.lib, "OrtGetApiBase"));
    if (!base) { if (error) *error = "sin OrtGetApiBase"; return nullptr; }
    d.api = base()->GetApi(ORT_API_VERSION);
    if (!d.api) { if (error) *error = std::string("API de ONNX Runtime no compatible: ") + base()->GetVersionString(); return nullptr; }
    const OrtApi &a = *d.api;
    if (!d.bien(a.CreateEnv(ORT_LOGGING_LEVEL_ERROR, "vozclara_mejora", &d.env), error)) return nullptr;
    if (!d.bien(a.CreateSessionOptions(&d.opciones), error)) return nullptr;
    if (!d.bien(a.SetIntraOpNumThreads(d.opciones, 1), error)) return nullptr;
    if (!d.bien(a.SetInterOpNumThreads(d.opciones, 1), error)) return nullptr;
    if (!d.bien(a.SetSessionExecutionMode(d.opciones, ORT_SEQUENTIAL), error)) return nullptr;
    if (!d.bien(a.SetSessionGraphOptimizationLevel(d.opciones, ORT_ENABLE_ALL), error)) return nullptr;
    if (!d.bien(a.CreatePrepackedWeightsContainer(&d.pesos), error)) return nullptr;
    if (!d.bien(a.CreateCpuMemoryInfo(OrtArenaAllocator, OrtMemTypeDefault, &d.memoria), error)) return nullptr;
    const int n = std::max(1, redes);
    for (int i = 0; i < n; ++i) {
        OrtSession *s = nullptr;
        if (!d.bien(a.CreateSessionWithPrepackedWeightsContainer(d.env, modelo, d.opciones, d.pesos, &s), error)) return nullptr;
        d.sesiones.push_back(s);
    }
    OrtSession *s0 = d.sesiones[0];
    OrtAllocator *asignador = nullptr;
    if (!d.bien(a.GetAllocatorWithDefaultOptions(&asignador), error)) return nullptr;
    auto nombre = [&](bool entrada, size_t i, std::string &dest) {
        char *c = nullptr;
        if (!d.bien(entrada ? a.SessionGetInputName(s0, i, asignador, &c) : a.SessionGetOutputName(s0, i, asignador, &c), error)) return false;
        dest = c; asignador->Free(asignador, c);
        return true;
    };
    if (!nombre(true, 0, d.entSpec) || !nombre(true, 1, d.entEstado) || !nombre(false, 0, d.salSpec) || !nombre(false, 1, d.salEstado)) return nullptr;

    // Metadatos (los mismos que lee sherpa-onnx).
    OrtModelMetadata *meta = nullptr;
    if (!d.bien(a.SessionGetModelMetadata(s0, &meta), error)) return nullptr;
    auto leer = [&](const char *clave) -> std::string {
        char *v = nullptr;
        OrtStatus *st = a.ModelMetadataLookupCustomMetadataMap(meta, asignador, clave, &v);
        if (st) { a.ReleaseStatus(st); return {}; }
        if (!v) return {};
        std::string r(v); asignador->Free(asignador, v);
        return r;
    };
    auto entero = [&](const char *clave, int def) { auto v = leer(clave); return v.empty() ? def : std::atoi(v.c_str()); };
    d.frecuencia = entero("sample_rate", 16000);
    d.nFft = entero("n_fft", 320);
    d.salto = entero("hop_length", 160);
    d.ventanaLong = entero("window_length", d.nFft);
    d.tamEstado = entero("state_size", 0);
    const int erbEstado = entero("erb_norm_state_size", 0);
    const auto erbInit = leerLista(leer("erb_norm_init"));
    const auto specInit = leerLista(leer("spec_norm_init"));
    const std::string tipoVentana = leer("window_type");
    const bool centrada = entero("center", 1) != 0, normalizada = entero("normalized", 0) != 0;
    const std::string relleno = leer("pad_mode");
    a.ReleaseModelMetadata(meta);
    if (d.tamEstado <= 0 || d.ventanaLong != d.nFft || (d.nFft & 1) || !centrada || normalizada ||
        (!tipoVentana.empty() && tipoVentana != "vorbis") || (!relleno.empty() && relleno != "reflect") ||
        erbEstado < 0 || int64_t(erbInit.size()) > erbEstado || erbEstado + int64_t(specInit.size()) > d.tamEstado) {
        if (error) *error = "modelo DPDFNet con parámetros no admitidos";
        return nullptr;
    }
    d.bins = d.nFft / 2 + 1;
    d.estadoInicial.assign(size_t(d.tamEstado), 0.f);
    std::copy(erbInit.begin(), erbInit.end(), d.estadoInicial.begin());
    std::copy(specInit.begin(), specInit.end(), d.estadoInicial.begin() + erbEstado);
    // Ventana Vorbis (sherpa-onnx MakeVorbisWindow).
    d.ventana.resize(d.nFft);
    const float mitad = d.nFft / 2.0f;
    for (int i = 0; i < d.nFft; ++i) {
        const float s = std::sin(0.5f * float(kPi) * (i + 0.5f) / mitad);
        d.ventana[i] = std::sin(0.5f * float(kPi) * s * s);
    }
    d.fft = std::make_unique<FftMixta>(d.nFft);
    // Pasada de prueba con ceros: si el modelo no encaja (orden o forma de las entradas), falla aquí y se usa sherpa-onnx.
    std::vector<float> ceros(size_t(d.nFft) * 4, 0.f), salida;
    if (!r->procesar(0, ceros.data(), int64_t(ceros.size()), 0.f, salida, error)) return nullptr;
    return r;
}

DpdfNet::~DpdfNet() = default;
int DpdfNet::redes() const { return int(d_->sesiones.size()); }
int DpdfNet::frecuencia() const { return d_->frecuencia; }

bool DpdfNet::procesar(int red, const float *x, int64_t n, float limiteDb, std::vector<float> &y, std::string *error) {
    Impl &d = *d_;
    const OrtApi &a = *d.api;
    y.clear();
    if (red < 0 || red >= int(d.sesiones.size())) { if (error) *error = "red no válida"; return false; }
    const int nFft = d.nFft, salto = d.salto, bins = d.bins, pad = nFft / 2;
    if (n <= pad + 1) { y.assign(size_t(std::max<int64_t>(0, n)), 0.f); return true; }
    // Relleno por reflexión (kaldi-native-fbank Stft::Pad).
    std::vector<float> p(size_t(n + nFft));
    std::copy(x, x + n, p.begin() + pad);
    for (int i = 0; i < pad; ++i) {
        p[size_t(pad - 1 - i)] = x[1 + i];
        p[size_t(pad + n + i)] = x[n - 2 - i];
    }
    const int64_t np = n + nFft;
    const int64_t tramas = 1 + (np - nFft) / salto;
    const int64_t largo = nFft + (tramas - 1) * salto;
    std::vector<float> suma(size_t(largo), 0.f), denom(size_t(largo), 0.f);

    const bool limitar = limiteDb > 0.f && std::isfinite(limiteDb);
    const float alfa = limitar ? std::pow(10.f, -limiteDb / 20.f) : 0.f;
    // Espectros de entrada de las últimas kDesfaseLimite + 1 tramas (para el límite de atenuación).
    std::vector<float> histRe(size_t(kDesfaseLimite + 1) * bins), histIm(size_t(kDesfaseLimite + 1) * bins);

    std::vector<float> tmp(nFft), re(bins), im(bins), entrada(size_t(bins) * 2), salida(size_t(bins) * 2), marco(nFft);
    std::vector<std::complex<double>> c1(static_cast<size_t>(nFft)), c2(static_cast<size_t>(nFft));
    std::vector<float> estadoA(d.estadoInicial), estadoB(size_t(d.tamEstado));
    const int64_t formaSpec[4] = {1, 1, bins, 2};
    const int64_t formaEstado[1] = {d.tamEstado};
    const char *nombresEnt[2] = {d.entSpec.c_str(), d.entEstado.c_str()};
    const char *nombresSal[2] = {d.salSpec.c_str(), d.salEstado.c_str()};
    float *estEnt = estadoA.data(), *estSal = estadoB.data();

    for (int64_t f = 0; f < tramas; ++f) {
        const float *q = p.data() + f * salto;
        for (int t = 0; t < nFft; ++t) tmp[t] = q[t] * d.ventana[t];
        d.dft(tmp.data(), re.data(), im.data(), c1.data(), c2.data());
        const size_t h = size_t(f % (kDesfaseLimite + 1)) * bins;
        std::copy(re.begin(), re.end(), histRe.begin() + h);
        std::copy(im.begin(), im.end(), histIm.begin() + h);
        for (int k = 0; k < bins; ++k) { entrada[2 * k] = re[k]; entrada[2 * k + 1] = im[k]; }

        OrtValue *ent[2] = {nullptr, nullptr}, *sal[2] = {nullptr, nullptr};
        bool ok = d.bien(a.CreateTensorWithDataAsOrtValue(d.memoria, entrada.data(), entrada.size() * sizeof(float), formaSpec, 4,
                                                          ONNX_TENSOR_ELEMENT_DATA_TYPE_FLOAT, &ent[0]), error) &&
                  d.bien(a.CreateTensorWithDataAsOrtValue(d.memoria, estEnt, size_t(d.tamEstado) * sizeof(float), formaEstado, 1,
                                                          ONNX_TENSOR_ELEMENT_DATA_TYPE_FLOAT, &ent[1]), error) &&
                  d.bien(a.CreateTensorWithDataAsOrtValue(d.memoria, salida.data(), salida.size() * sizeof(float), formaSpec, 4,
                                                          ONNX_TENSOR_ELEMENT_DATA_TYPE_FLOAT, &sal[0]), error) &&
                  d.bien(a.CreateTensorWithDataAsOrtValue(d.memoria, estSal, size_t(d.tamEstado) * sizeof(float), formaEstado, 1,
                                                          ONNX_TENSOR_ELEMENT_DATA_TYPE_FLOAT, &sal[1]), error);
        // Salidas preparadas sobre nuestros búferes: el estado pasa de una trama a la siguiente sin copias.
        if (ok) ok = d.bien(a.Run(d.sesiones[size_t(red)], nullptr, nombresEnt, ent, 2, nombresSal, 2, sal), error);
        for (auto *v : ent) if (v) a.ReleaseValue(v);
        for (auto *v : sal) if (v) a.ReleaseValue(v);
        if (!ok) return false;
        std::swap(estEnt, estSal);

        for (int k = 0; k < bins; ++k) { re[k] = salida[2 * k]; im[k] = salida[2 * k + 1]; }
        if (limitar) {
            const int64_t fr = f - kDesfaseLimite;
            for (int k = 0; k < bins; ++k) {
                float nr = 0.f, ni = 0.f;
                if (fr >= 0) {
                    const size_t hh = size_t(fr % (kDesfaseLimite + 1)) * bins;
                    nr = histRe[hh + k]; ni = histIm[hh + k];
                }
                re[k] = alfa * nr + (1.f - alfa) * re[k];
                im[k] = alfa * ni + (1.f - alfa) * im[k];
            }
        }
        d.idft(re.data(), im.data(), marco.data(), c1.data(), c2.data());
        float *o = suma.data() + f * salto;
        float *dn = denom.data() + f * salto;
        for (int t = 0; t < nFft; ++t) { o[t] += marco[t] * d.ventana[t]; dn[t] += d.ventana[t] * d.ventana[t]; }
    }
    for (int64_t i = 0; i < largo; ++i) if (denom[size_t(i)] != 0.f) suma[size_t(i)] /= denom[size_t(i)];
    // Sin el relleno (center) y adelantada 2 ventanas (ShiftWaveform de sherpa-onnx), con ceros al final.
    const int64_t m = largo - nFft;
    const int64_t desplaza = int64_t(d.ventanaLong) * 2;
    y.assign(size_t(m), 0.f);
    for (int64_t i = 0; i + desplaza < m; ++i) y[size_t(i)] = suma[size_t(pad + desplaza + i)];
    return true;
}

std::vector<float> aplicarMascara(const float *mezcla, const float *mejorada, const float *canal, int64_t n, int frecuencia) {
    std::vector<float> salida(size_t(std::max<int64_t>(0, n)), 0.f);
    if (n <= 0) return salida;
    // Ventanas de ≈60 ms o más (16 kHz → 1024, 48 kHz → 4096). En el PC (DPDFNet 2, voz con ruido distinto en cada
    // canal) fue lo mejor: 256 → 1,7–2,7 dB por debajo de la red canal a canal; 1024 → 1,5 dB; suavizar en el tiempo o
    // endurecer la máscara empeora.
    int N = 256;
    while (N < frecuencia * 0.06) N *= 2;
    const int salto = N / 2, bins = N / 2 + 1;
    std::vector<float> w(N);
    for (int i = 0; i < N; ++i) w[i] = float(std::sin(kPi * i / N));  // raíz de Hann periódica: w² suma 1 al 50 %
    FftReal fft(N);
    std::vector<float> bm(N), be(N), bc(N), marco(N);
    std::vector<std::complex<float>> M(bins), E(bins), C(bins);
    std::vector<float> suma(size_t(n + N), 0.f), den(size_t(n + N), 0.f);
    // Tramas desde −N/2 (relleno de ceros) hasta cubrir el final.
    for (int64_t s = -salto; s < n; s += salto) {
        for (int i = 0; i < N; ++i) {
            const int64_t t = s + i;
            const bool dentro = t >= 0 && t < n;
            bm[i] = dentro ? mezcla[t] * w[i] : 0.f;
            be[i] = dentro ? mejorada[t] * w[i] : 0.f;
            bc[i] = dentro ? canal[t] * w[i] : 0.f;
        }
        fft.directa(bm.data(), M.data());
        fft.directa(be.data(), E.data());
        fft.directa(bc.data(), C.data());
        for (int k = 0; k < bins; ++k) {
            const float g = std::min(1.f, (std::abs(E[k]) + 1e-9f) / (std::abs(M[k]) + 1e-9f));
            C[k] *= g;
        }
        fft.inversa(C.data(), marco.data());
        for (int i = 0; i < N; ++i) {
            const int64_t t = s + i;
            if (t < 0 || t >= n) continue;
            suma[size_t(t)] += marco[i] * w[i];
            den[size_t(t)] += w[i] * w[i];
        }
    }
    for (int64_t t = 0; t < n; ++t) salida[size_t(t)] = den[size_t(t)] > 1e-6f ? suma[size_t(t)] / den[size_t(t)] : 0.f;
    return salida;
}

}  // namespace vozclara
