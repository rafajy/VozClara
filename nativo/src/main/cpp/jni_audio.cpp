// Puente JNI del remuestreador (DSP propio en C++).
#include <jni.h>

#include <vector>

#include "dsp/remuestreador.h"

using vozclara::Remuestreador;

namespace {
jfloatArray aJava(JNIEnv *env, const std::vector<float> &v) {
    jfloatArray a = env->NewFloatArray(jsize(v.size()));
    if (!v.empty()) env->SetFloatArrayRegion(a, 0, jsize(v.size()), v.data());
    return a;
}
}  // namespace

extern "C" JNIEXPORT jlong JNICALL
Java_com_vozclara_nativo_Remuestreador_crear(JNIEnv *, jobject, jint fin, jint fout) {
    return reinterpret_cast<jlong>(new Remuestreador(fin, fout));
}

extern "C" JNIEXPORT jfloatArray JNICALL
Java_com_vozclara_nativo_Remuestreador_procesar(JNIEnv *env, jobject, jlong h, jfloatArray jEntrada, jint n) {
    auto *r = reinterpret_cast<Remuestreador *>(h);
    std::vector<float> entrada(static_cast<size_t>(n > 0 ? n : 0));
    if (n > 0) env->GetFloatArrayRegion(jEntrada, 0, n, entrada.data());
    std::vector<float> salida;
    r->procesar(entrada.data(), entrada.size(), salida);
    return aJava(env, salida);
}

extern "C" JNIEXPORT jfloatArray JNICALL
Java_com_vozclara_nativo_Remuestreador_terminar(JNIEnv *env, jobject, jlong h) {
    auto *r = reinterpret_cast<Remuestreador *>(h);
    std::vector<float> salida;
    r->terminar(salida);
    return aJava(env, salida);
}

extern "C" JNIEXPORT void JNICALL
Java_com_vozclara_nativo_Remuestreador_liberar(JNIEnv *, jobject, jlong h) {
    delete reinterpret_cast<Remuestreador *>(h);
}
