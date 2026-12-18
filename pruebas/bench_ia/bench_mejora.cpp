// Banco de pruebas de la IA del tratamiento (bloque 7): mide en el móvil cuántas tramas por segundo da un modelo de
// mejora de voz trama a trama (DPDFNet: [1,1,F,2] + estado plano) con N redes de 1 hilo a la vez, cada una con su
// sesión de ONNX Runtime (como hace sherpa-onnx) o compartiendo los pesos preempaquetados. Sirve para saber si con 8
// redes el móvil está limitado por la memoria (los ≈10 MB de pesos se leen en cada trama) y si compensan pesos int8.
//
// Uso (adb shell, con libonnxruntime.so en el mismo directorio):
//   LD_LIBRARY_PATH=. ./bench_mejora modelo.onnx segundos [compartir 0|1] [redes...]
// Salida: una línea por número de redes con tramas/s en total, por red, y RTF equivalente (10 ms por trama).
#include <dlfcn.h>
#include <atomic>
#include <chrono>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <string>
#include <thread>
#include <vector>
#include "onnxruntime_c_api.h"

static const OrtApi *api = nullptr;
static void ok(OrtStatus *s, const char *que) {
    if (s) { fprintf(stderr, "%s: %s\n", que, api->GetErrorMessage(s)); exit(1); }
}

int main(int argc, char **argv) {
    if (argc < 3) { fprintf(stderr, "uso: %s modelo.onnx segundos [compartir] [redes...]\n", argv[0]); return 2; }
    const char *modelo = argv[1];
    const double segundos = atof(argv[2]);
    const bool compartir = argc > 3 && atoi(argv[3]) != 0;
    std::vector<int> listaRedes;
    for (int i = 4; i < argc; ++i) listaRedes.push_back(atoi(argv[i]));
    if (listaRedes.empty()) listaRedes = {1, 2, 4, 6, 8};

    void *lib = dlopen("libonnxruntime.so", RTLD_NOW);
    if (!lib) { fprintf(stderr, "dlopen: %s\n", dlerror()); return 1; }
    auto base = reinterpret_cast<const OrtApiBase *(*)()>(dlsym(lib, "OrtGetApiBase"));
    api = base()->GetApi(ORT_API_VERSION);
    if (!api) { fprintf(stderr, "versión de la API no admitida\n"); return 1; }
    printf("ORT %s · modelo %s · pesos %s\n", base()->GetVersionString(), modelo, compartir ? "compartidos" : "por sesión");

    OrtEnv *env; ok(api->CreateEnv(ORT_LOGGING_LEVEL_ERROR, "bench", &env), "env");
    OrtSessionOptions *so; ok(api->CreateSessionOptions(&so), "so");
    ok(api->SetIntraOpNumThreads(so, 1), "intra");
    ok(api->SetInterOpNumThreads(so, 1), "inter");
    ok(api->SetSessionGraphOptimizationLevel(so, ORT_ENABLE_ALL), "opt");
    ok(api->SetSessionExecutionMode(so, ORT_SEQUENTIAL), "seq");
    OrtPrepackedWeightsContainer *pp = nullptr;
    if (compartir) ok(api->CreatePrepackedWeightsContainer(&pp), "prepack");

    OrtAllocator *alloc; ok(api->GetAllocatorWithDefaultOptions(&alloc), "alloc");
    OrtMemoryInfo *mem; ok(api->CreateCpuMemoryInfo(OrtArenaAllocator, OrtMemTypeDefault, &mem), "mem");

    for (int redes : listaRedes) {
        std::vector<OrtSession *> ses(redes);
        auto t0 = std::chrono::steady_clock::now();
        for (int r = 0; r < redes; ++r) {
            if (pp) ok(api->CreateSessionWithPrepackedWeightsContainer(env, modelo, so, pp, &ses[r]), "sesión");
            else ok(api->CreateSession(env, modelo, so, &ses[r]), "sesión");
        }
        double carga = std::chrono::duration<double>(std::chrono::steady_clock::now() - t0).count();
        // Formas de las entradas (spec [1,1,F,2] y estado [S]); nombres.
        char *nIn0, *nIn1, *nOut0, *nOut1;
        ok(api->SessionGetInputName(ses[0], 0, alloc, &nIn0), "in0");
        ok(api->SessionGetInputName(ses[0], 1, alloc, &nIn1), "in1");
        ok(api->SessionGetOutputName(ses[0], 0, alloc, &nOut0), "out0");
        ok(api->SessionGetOutputName(ses[0], 1, alloc, &nOut1), "out1");
        auto forma = [&](size_t i) {
            OrtTypeInfo *ti; ok(api->SessionGetInputTypeInfo(ses[0], i, &ti), "ti");
            const OrtTensorTypeAndShapeInfo *tsi; ok(api->CastTypeInfoToTensorInfo(ti, &tsi), "tsi");
            size_t nd; ok(api->GetDimensionsCount(tsi, &nd), "nd");
            std::vector<int64_t> d(nd); ok(api->GetDimensions(tsi, d.data(), nd), "dims");
            api->ReleaseTypeInfo(ti);
            for (auto &v : d) if (v <= 0) v = 1;
            return d;
        };
        auto f0 = forma(0), f1 = forma(1);
        size_t n0 = 1, n1 = 1; for (auto v : f0) n0 *= v; for (auto v : f1) n1 *= v;
        std::atomic<long> tramas{0};
        std::atomic<bool> parar{false};
        std::vector<std::thread> hilos;
        for (int r = 0; r < redes; ++r) {
            hilos.emplace_back([&, r] {
                std::vector<float> spec(n0, 0.f), estado(n1, 0.f);
                unsigned semilla = 1234 + r;
                const char *ins[] = {nIn0, nIn1}; const char *outs[] = {nOut0, nOut1};
                long propias = 0;
                while (!parar.load(std::memory_order_relaxed)) {
                    for (auto &v : spec) { semilla = semilla * 1103515245u + 12345u; v = ((semilla >> 9) & 1023) / 102400.f - 0.005f; }
                    OrtValue *vi[2] = {nullptr, nullptr}, *vo[2] = {nullptr, nullptr};
                    ok(api->CreateTensorWithDataAsOrtValue(mem, spec.data(), n0 * 4, f0.data(), f0.size(), ONNX_TENSOR_ELEMENT_DATA_TYPE_FLOAT, &vi[0]), "t0");
                    ok(api->CreateTensorWithDataAsOrtValue(mem, estado.data(), n1 * 4, f1.data(), f1.size(), ONNX_TENSOR_ELEMENT_DATA_TYPE_FLOAT, &vi[1]), "t1");
                    ok(api->Run(ses[r], nullptr, ins, vi, 2, outs, 2, vo), "run");
                    float *ns; ok(api->GetTensorMutableData(vo[1], (void **)&ns), "data");
                    memcpy(estado.data(), ns, n1 * 4);
                    for (auto *v : vi) api->ReleaseValue(v);
                    for (auto *v : vo) api->ReleaseValue(v);
                    ++propias;
                }
                tramas += propias;
            });
        }
        auto ini = std::chrono::steady_clock::now();
        std::this_thread::sleep_for(std::chrono::duration<double>(segundos));
        parar = true;
        for (auto &h : hilos) h.join();
        double t = std::chrono::duration<double>(std::chrono::steady_clock::now() - ini).count();
        double tps = tramas.load() / t;
        printf("redes %d: %.0f tramas/s (%.0f por red) · RTF conjunto %.3f · carga %.2f s\n", redes, tps, tps / redes, 100.0 / tps, carga);
        fflush(stdout);
        for (auto *s : ses) api->ReleaseSession(s);
        alloc->Free(alloc, nIn0); alloc->Free(alloc, nIn1); alloc->Free(alloc, nOut0); alloc->Free(alloc, nOut1);
    }
    return 0;
}
