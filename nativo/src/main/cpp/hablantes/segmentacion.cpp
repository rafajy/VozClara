#include "hablantes/segmentacion.h"

#include <dlfcn.h>

#include <algorithm>
#include <cmath>
#include <limits>

#include "ort/onnxruntime_c_api.h"

namespace vozclara {

namespace {

/** Hablante local dominante de una clase powerset de 3 hablantes con 2 a la vez como mucho (−1 = silencio). */
int dominante(int clase, int anterior) {
    switch (clase) {
        case 1: return 0;
        case 2: return 1;
        case 3: return 2;
        case 4: return (anterior == 0 || anterior == 1) ? anterior : 0;  // {0, 1}
        case 5: return (anterior == 0 || anterior == 2) ? anterior : 0;  // {0, 2}
        case 6: return (anterior == 1 || anterior == 2) ? anterior : 1;  // {1, 2}
        default: return -1;
    }
}

}  // namespace

struct Segmentador::Impl {
    void *lib = nullptr;
    const OrtApi *api = nullptr;
    OrtEnv *env = nullptr;
    OrtSessionOptions *opciones = nullptr;
    OrtSession *sesion = nullptr;
    OrtMemoryInfo *memoria = nullptr;
    std::string entrada, salida;

    bool bien(OrtStatus *s, std::string *error) {
        if (!s) return true;
        if (error) *error = api->GetErrorMessage(s);
        api->ReleaseStatus(s);
        return false;
    }

    ~Impl() {
        if (api) {
            if (memoria) api->ReleaseMemoryInfo(memoria);
            if (sesion) api->ReleaseSession(sesion);
            if (opciones) api->ReleaseSessionOptions(opciones);
            if (env) api->ReleaseEnv(env);
        }
        // La biblioteca no se descarga: sherpa-onnx la sigue usando.
    }
};

std::unique_ptr<Segmentador> Segmentador::crear(const char *libOrt, const char *modelo, int hilos, std::string *error) {
    std::unique_ptr<Segmentador> s(new Segmentador());
    s->d_ = std::make_unique<Impl>();
    Impl &d = *s->d_;
    d.lib = dlopen(libOrt, RTLD_NOW | RTLD_LOCAL);
    if (!d.lib) { if (error) *error = std::string("dlopen: ") + (dlerror() ?: "?"); return nullptr; }
    using FnBase = const OrtApiBase *(*)();
    auto base = reinterpret_cast<FnBase>(dlsym(d.lib, "OrtGetApiBase"));
    if (!base) { if (error) *error = "sin OrtGetApiBase"; return nullptr; }
    d.api = base()->GetApi(ORT_API_VERSION);
    if (!d.api) { if (error) *error = std::string("API de ONNX Runtime no compatible: ") + base()->GetVersionString(); return nullptr; }
    const OrtApi &a = *d.api;
    if (!d.bien(a.CreateEnv(ORT_LOGGING_LEVEL_ERROR, "vozclara", &d.env), error)) return nullptr;
    if (!d.bien(a.CreateSessionOptions(&d.opciones), error)) return nullptr;
    if (!d.bien(a.SetIntraOpNumThreads(d.opciones, std::max(1, hilos)), error)) return nullptr;
    if (!d.bien(a.SetInterOpNumThreads(d.opciones, 1), error)) return nullptr;
    if (!d.bien(a.SetSessionGraphOptimizationLevel(d.opciones, ORT_ENABLE_ALL), error)) return nullptr;
    if (!d.bien(a.CreateSession(d.env, modelo, d.opciones, &d.sesion), error)) return nullptr;
    if (!d.bien(a.CreateCpuMemoryInfo(OrtArenaAllocator, OrtMemTypeDefault, &d.memoria), error)) return nullptr;
    OrtAllocator *asignador = nullptr;
    if (!d.bien(a.GetAllocatorWithDefaultOptions(&asignador), error)) return nullptr;
    char *nombre = nullptr;
    if (!d.bien(a.SessionGetInputName(d.sesion, 0, asignador, &nombre), error)) return nullptr;
    d.entrada = nombre; asignador->Free(asignador, nombre);
    if (!d.bien(a.SessionGetOutputName(d.sesion, 0, asignador, &nombre), error)) return nullptr;
    d.salida = nombre; asignador->Free(asignador, nombre);
    return s;
}

Segmentador::~Segmentador() = default;

bool Segmentador::segmentar(const float *x, int64_t n, std::vector<TramoVoz> &tramos, const std::function<bool(double)> &progreso,
                            std::string *error) {
    tramos.clear();
    if (n <= 0) return true;
    Impl &d = *d_;
    const OrtApi &a = *d.api;
    std::vector<int64_t> inicios;
    for (int64_t s = 0;; s += kSalto) {
        if (s + kVentana >= n) { inicios.push_back(std::max<int64_t>(0, n - kVentana)); break; }
        inicios.push_back(s);
    }
    std::sort(inicios.begin(), inicios.end());
    inicios.erase(std::unique(inicios.begin(), inicios.end()), inicios.end());
    std::vector<std::vector<int8_t>> clases(inicios.size());
    // Bloque 6: las ventanas van en lotes de kLote por llamada al modelo (en el PC, con 4 hilos, 11,6 ms por ventana
    // frente a 24,3 de una en una: las convoluciones aprovechan mejor los hilos con más datos).
    std::vector<float> buf(size_t(kLote) * kVentana);
    const char *ent = d.entrada.c_str(), *sal = d.salida.c_str();
    for (size_t v0 = 0; v0 < inicios.size(); v0 += kLote) {
        const size_t lote = std::min<size_t>(kLote, inicios.size() - v0);
        for (size_t k = 0; k < lote; ++k) {
            const int64_t s = inicios[v0 + k];
            const int64_t m = std::min<int64_t>(kVentana, n - s);
            float *dst = buf.data() + k * kVentana;
            std::copy(x + s, x + s + m, dst);
            std::fill(dst + m, dst + kVentana, 0.0f);
        }
        const int64_t forma[3] = {int64_t(lote), 1, kVentana};
        OrtValue *tin = nullptr, *tout = nullptr;
        if (!d.bien(a.CreateTensorWithDataAsOrtValue(d.memoria, buf.data(), lote * kVentana * sizeof(float), forma, 3,
                                                     ONNX_TENSOR_ELEMENT_DATA_TYPE_FLOAT, &tin), error)) return false;
        const bool ok = d.bien(a.Run(d.sesion, nullptr, &ent, &tin, 1, &sal, 1, &tout), error);
        a.ReleaseValue(tin);
        if (!ok) return false;
        float *y = nullptr;
        OrtTensorTypeAndShapeInfo *info = nullptr;
        size_t dims = 0;
        int64_t forma2[3] = {0, 0, 0};
        bool bienForma = d.bien(a.GetTensorMutableData(tout, reinterpret_cast<void **>(&y)), error) &&
                         d.bien(a.GetTensorTypeAndShape(tout, &info), error) && d.bien(a.GetDimensionsCount(info, &dims), error) &&
                         dims == 3 && d.bien(a.GetDimensions(info, forma2, 3), error);
        if (info) a.ReleaseTensorTypeAndShapeInfo(info);
        if (!bienForma || forma2[0] != int64_t(lote) || forma2[2] != 7 || forma2[1] <= 0) {
            a.ReleaseValue(tout);
            if (error && error->empty()) *error = "salida inesperada del modelo de segmentación";
            return false;
        }
        const int64_t marcos = forma2[1], c = forma2[2];
        for (size_t k = 0; k < lote; ++k) {
            const int64_t m = std::min<int64_t>(kVentana, n - inicios[v0 + k]);
            const float *yk = y + int64_t(k) * marcos * c;
            auto &cl = clases[v0 + k];
            cl.assign(size_t(marcos), -1);
            for (int64_t f = 0; f < marcos; ++f) {
                // Marcos que caen en el relleno de ceros del final: fuera de la ventana.
                if (int64_t(f) * kPasoMarco + kCampoMarco / 2 >= m) break;
                const float *p = yk + f * c;
                cl[size_t(f)] = int8_t(std::max_element(p, p + c) - p);
            }
        }
        a.ReleaseValue(tout);
        if (progreso && !progreso(double(v0 + lote) / double(inicios.size()))) return false;
    }
    tramos = tramosDeClases(clases, inicios, n);
    return true;
}

std::vector<TramoVoz> Segmentador::tramosDeClases(const std::vector<std::vector<int8_t>> &clases, const std::vector<int64_t> &inicios, int64_t n) {
    const int64_t centro0 = kCampoMarco / 2;
    const int64_t G = std::max<int64_t>(0, (n - centro0 + kPasoMarco - 1) / kPasoMarco);
    // Las ventanas se solapan (cada marco está en 4) y no siempre coinciden: con eco, una ventana puede tomar por voz
    // continua lo que otra ve como pausa y cambio de hablante. Voz = mayoría estricta de las ventanas (un empate es pausa: corta); cambio de hablante = si
    // alguna ventana lo ve lejos de sus bordes (los hablantes locales no se corresponden entre ventanas, así que solo
    // se compara con el marco anterior de la misma ventana). Cortar de más no importa (el agrupamiento por huellas
    // vuelve a unir los trozos); juntar dos voces en un tramo no tendría arreglo.
    std::vector<int16_t> votosVoz(size_t(G), 0), ventanas(size_t(G), 0);
    std::vector<int8_t> voz(size_t(G), 0), cambio(size_t(G), 0);
    const int minVoz = int(std::lround(kVozMinima * 16000 / kPasoMarco));
    const int borde = int(std::lround(0.5 * 16000 / kPasoMarco));
    for (size_t v = 0; v < clases.size(); ++v) {
        const auto &cl = clases[v];
        // Hablante dominante por marco, sin tramos de menos de 0,3 s (toman el hablante anterior).
        std::vector<int> dom(cl.size(), -1);
        int ant = -1;
        for (size_t f = 0; f < cl.size(); ++f) { dom[f] = cl[f] < 0 ? -1 : dominante(cl[f], ant); if (dom[f] >= 0) ant = dom[f]; }
        for (size_t f = 0; f < dom.size();) {
            size_t g = f;
            while (g + 1 < dom.size() && dom[g + 1] == dom[f]) ++g;
            if (dom[f] >= 0 && int(g - f + 1) < minVoz) {
                int previo = -1;
                for (size_t k = f; k-- > 0;) if (dom[k] >= 0) { previo = dom[k]; break; }
                if (previo >= 0) for (size_t k = f; k <= g; ++k) dom[k] = previo;
            }
            f = g + 1;
        }
        size_t validos = 0;
        while (validos < cl.size() && cl[validos] >= 0) ++validos;
        int ultimo = -1;
        for (size_t f = 0; f < validos; ++f) {
            const int64_t t = inicios[v] + centro0 + int64_t(f) * kPasoMarco;
            const int64_t gi = (t - centro0 + kPasoMarco / 2) / kPasoMarco;
            const bool hayCambio = dom[f] >= 0 && ultimo >= 0 && dom[f] != ultimo;
            if (dom[f] >= 0) ultimo = dom[f];
            if (gi < 0 || gi >= G) continue;
            ventanas[size_t(gi)]++;
            if (cl[f] > 0) votosVoz[size_t(gi)]++;
            if (hayCambio && int(f) >= borde && f + size_t(borde) < validos) cambio[size_t(gi)] = 1;
        }
    }
    for (int64_t f = 0; f < G; ++f) voz[size_t(f)] = 2 * votosVoz[size_t(f)] > ventanas[size_t(f)];
    // Un mismo cambio visto por varias ventanas cae en marcos cercanos: se deja el primero de cada grupo (0,3 s).
    for (int64_t f = 0, ultimoCambio = -1000000; f < G; ++f) {
        if (!cambio[size_t(f)]) continue;
        if (f - ultimoCambio < minVoz) cambio[size_t(f)] = 0; else ultimoCambio = f;
    }
    // Silencios de menos de 0,5 s dentro de la voz se rellenan; voz de menos de 0,3 s se quita.
    const int minSil = int(std::lround(kSilencioMinimo * 16000 / kPasoMarco));
    for (int64_t f = 0; f < G;) {
        int64_t g = f;
        while (g + 1 < G && voz[size_t(g + 1)] == voz[size_t(f)]) ++g;
        if (!voz[size_t(f)] && f > 0 && g + 1 < G && g - f + 1 < minSil) for (int64_t k = f; k <= g; ++k) voz[size_t(k)] = 1;
        f = g + 1;
    }
    for (int64_t f = 0; f < G;) {
        int64_t g = f;
        while (g + 1 < G && voz[size_t(g + 1)] == voz[size_t(f)]) ++g;
        if (voz[size_t(f)] && g - f + 1 < minVoz) for (int64_t k = f; k <= g; ++k) voz[size_t(k)] = 0;
        f = g + 1;
    }
    std::vector<TramoVoz> r;
    auto inicioMarco = [&](int64_t g) { return std::clamp<int64_t>(centro0 + g * kPasoMarco - kPasoMarco / 2, 0, n); };
    for (int64_t f = 0; f < G;) {
        if (!voz[size_t(f)]) { ++f; continue; }
        int64_t g = f;
        while (g + 1 < G && voz[size_t(g + 1)] && !cambio[size_t(g + 1)]) ++g;
        const int64_t a = inicioMarco(f), b = g + 1 < G ? inicioMarco(g + 1) : n;
        if (b > a) r.push_back({a, b});
        f = g + 1;
    }
    return r;
}

}  // namespace vozclara
