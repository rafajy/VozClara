// Puente JNI de la mejora de voz por IA nativa (DPDFNet con pesos compartidos, corrección 9).
#include <android/log.h>
#include <jni.h>

#include <exception>
#include <memory>
#include <string>
#include <vector>

#include "mejora/dpdfnet.h"

using namespace vozclara;

namespace {

std::string texto(JNIEnv *env, jstring s) {
    const char *c = env->GetStringUTFChars(s, nullptr);
    std::string r(c ? c : "");
    if (c) env->ReleaseStringUTFChars(s, c);
    return r;
}

void anotar(const std::string &m) { __android_log_print(ANDROID_LOG_WARN, "VozClaraTratar", "%s", m.c_str()); }

std::vector<float> leer(JNIEnv *env, jfloatArray a) {
    const jsize n = a ? env->GetArrayLength(a) : 0;
    std::vector<float> v(static_cast<size_t>(n));
    if (n > 0) env->GetFloatArrayRegion(a, 0, n, v.data());
    return v;
}

jfloatArray crearArray(JNIEnv *env, const std::vector<float> &v) {
    jfloatArray r = env->NewFloatArray(jsize(v.size()));
    if (r && !v.empty()) env->SetFloatArrayRegion(r, 0, jsize(v.size()), v.data());
    return r;
}

}  // namespace

extern "C" JNIEXPORT jlong JNICALL
Java_com_vozclara_nativo_MejoraIa_crear(JNIEnv *env, jobject, jstring modelo, jint redes) {
    std::string error;
    // libonnxruntime.so viene con sherpa-onnx (la misma que ya usa la app).
    std::unique_ptr<DpdfNet> d;
    try { d = DpdfNet::crear("libonnxruntime.so", texto(env, modelo).c_str(), redes, &error); }
    catch (const std::exception &e) { error = e.what(); }
    if (!d) { anotar("No carga DPDFNet nativo: " + error); return 0; }
    return reinterpret_cast<jlong>(d.release());
}

extern "C" JNIEXPORT jint JNICALL
Java_com_vozclara_nativo_MejoraIa_frecuencia(JNIEnv *, jobject, jlong h) {
    auto *d = reinterpret_cast<DpdfNet *>(h);
    return d ? d->frecuencia() : 0;
}

extern "C" JNIEXPORT jfloatArray JNICALL
Java_com_vozclara_nativo_MejoraIa_procesar(JNIEnv *env, jobject, jlong h, jint red, jfloatArray muestras, jfloat limiteDb) {
    auto *d = reinterpret_cast<DpdfNet *>(h);
    if (!d || !muestras) return nullptr;
    try {
        const auto x = leer(env, muestras);
        std::vector<float> y;
        std::string error;
        if (!d->procesar(red, x.data(), int64_t(x.size()), limiteDb, y, &error)) { anotar("DPDFNet nativo: " + error); return nullptr; }
        return crearArray(env, y);
    } catch (const std::exception &e) {
        anotar(std::string("DPDFNet nativo: ") + e.what());
        return nullptr;
    }
}

extern "C" JNIEXPORT void JNICALL
Java_com_vozclara_nativo_MejoraIa_liberar(JNIEnv *, jobject, jlong h) {
    delete reinterpret_cast<DpdfNet *>(h);
}

extern "C" JNIEXPORT jfloatArray JNICALL
Java_com_vozclara_nativo_MejoraIa_mascara(JNIEnv *env, jobject, jfloatArray mezcla, jfloatArray mejorada, jfloatArray canal, jint fs) {
    try {
        const auto m = leer(env, mezcla), e = leer(env, mejorada), c = leer(env, canal);
        const size_t n = std::min(m.size(), std::min(e.size(), c.size()));
        return crearArray(env, aplicarMascara(m.data(), e.data(), c.data(), int64_t(n), fs));
    } catch (const std::exception &ex) {
        anotar(std::string("Máscara estéreo: ") + ex.what());
        return nullptr;
    }
}
