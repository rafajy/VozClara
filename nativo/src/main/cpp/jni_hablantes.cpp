// Puente JNI de la segmentación de hablantes (pyannote con la API C de ONNX Runtime; bloque 3, H1).
#include <android/log.h>
#include <jni.h>

#include <string>
#include <vector>

#include "hablantes/segmentacion.h"

using namespace vozclara;

namespace {

std::string texto(JNIEnv *env, jstring s) {
    const char *c = env->GetStringUTFChars(s, nullptr);
    std::string r(c ? c : "");
    if (c) env->ReleaseStringUTFChars(s, c);
    return r;
}

void anotar(const std::string &m) { __android_log_print(ANDROID_LOG_WARN, "VozClaraHablantes", "%s", m.c_str()); }

}  // namespace

extern "C" JNIEXPORT jlong JNICALL
Java_com_vozclara_nativo_SegmentadorHablantes_crear(JNIEnv *env, jobject, jstring modelo, jint hilos) {
    std::string error;
    // libonnxruntime.so viene con sherpa-onnx (la misma que ya usa la app).
    auto s = Segmentador::crear("libonnxruntime.so", texto(env, modelo).c_str(), hilos, &error);
    if (!s) { anotar("No carga la segmentación: " + error); return 0; }
    return reinterpret_cast<jlong>(s.release());
}

extern "C" JNIEXPORT jlongArray JNICALL
Java_com_vozclara_nativo_SegmentadorHablantes_segmentar(JNIEnv *env, jobject, jlong h, jfloatArray muestras, jobject oyente) {
    auto *s = reinterpret_cast<Segmentador *>(h);
    if (!s || !muestras) return nullptr;
    const jsize n = env->GetArrayLength(muestras);
    std::vector<float> x(static_cast<size_t>(n));
    if (n > 0) env->GetFloatArrayRegion(muestras, 0, n, x.data());
    jmethodID metodo = nullptr;
    if (oyente) { jclass c = env->GetObjectClass(oyente); metodo = env->GetMethodID(c, "progreso", "(F)Z"); env->DeleteLocalRef(c); }
    std::vector<TramoVoz> tramos;
    std::string error;
    const bool ok = s->segmentar(x.data(), n, tramos, [&](double f) {
        if (!oyente || !metodo) return true;
        const jboolean seguir = env->CallBooleanMethod(oyente, metodo, jfloat(f));
        if (env->ExceptionCheck()) { env->ExceptionClear(); return false; }
        return seguir == JNI_TRUE;
    }, &error);
    if (!ok) { if (!error.empty()) anotar("Segmentación: " + error); return nullptr; }
    std::vector<jlong> v;
    for (const auto &t : tramos) { v.push_back(t.inicio); v.push_back(t.fin); }
    jlongArray r = env->NewLongArray(jsize(v.size()));
    if (!v.empty()) env->SetLongArrayRegion(r, 0, jsize(v.size()), v.data());
    return r;
}

extern "C" JNIEXPORT void JNICALL
Java_com_vozclara_nativo_SegmentadorHablantes_liberar(JNIEnv *, jobject, jlong h) {
    delete reinterpret_cast<Segmentador *>(h);
}
