// Puente JNI del tratamiento de audio (DSP clásico por tramos).
#include <jni.h>

#include <string>
#include <vector>

#include "dsp/tramos.h"

using namespace vozclara;

namespace {

class OyenteJava : public OyenteProgreso {
public:
    OyenteJava(JNIEnv *env, jobject o) : env_(env), o_(o) {
        if (o_) {
            jclass c = env_->GetObjectClass(o_);
            metodo_ = env_->GetMethodID(c, "progreso", "(F)Z");
            env_->DeleteLocalRef(c);
        }
    }
    bool informar(double f) override {
        if (!o_ || !metodo_) return true;
        const jboolean seguir = env_->CallBooleanMethod(o_, metodo_, jfloat(f));
        if (env_->ExceptionCheck()) { env_->ExceptionClear(); return false; }
        return seguir == JNI_TRUE;
    }

private:
    JNIEnv *env_;
    jobject o_;
    jmethodID metodo_ = nullptr;
};

std::string texto(JNIEnv *env, jstring s) {
    const char *c = env->GetStringUTFChars(s, nullptr);
    std::string r(c ? c : "");
    if (c) env->ReleaseStringUTFChars(s, c);
    return r;
}

std::vector<float> flotantes(JNIEnv *env, jfloatArray a) {
    std::vector<float> v;
    if (!a) return v;
    const jsize n = env->GetArrayLength(a);
    v.resize(size_t(n));
    if (n > 0) env->GetFloatArrayRegion(a, 0, n, v.data());
    return v;
}

jlongArray largos(JNIEnv *env, jlong estado, const std::vector<int64_t> &q) {
    std::vector<jlong> v;
    v.push_back(estado);
    for (int64_t x : q) v.push_back(jlong(x));
    jlongArray a = env->NewLongArray(jsize(v.size()));
    env->SetLongArrayRegion(a, 0, jsize(v.size()), v.data());
    return a;
}

}  // namespace

extern "C" JNIEXPORT jlongArray JNICALL
Java_com_vozclara_nativo_Dsp_aplicar(JNIEnv *env, jobject, jstring entrada, jstring salida, jint fs, jint canales, jint tipo,
                                     jfloatArray parametros, jlong inicio, jlong fin, jint fundido, jobject oyente) {
    OyenteJava o(env, oyente);
    std::vector<int64_t> quitados;
    const int r = aplicarOperacion(texto(env, entrada).c_str(), texto(env, salida).c_str(), fs, canales, tipo,
                                   flotantes(env, parametros), inicio, fin, fundido, quitados, &o);
    return largos(env, r, quitados);
}

extern "C" JNIEXPORT jfloatArray JNICALL
Java_com_vozclara_nativo_Dsp_analizar(JNIEnv *env, jobject, jstring entrada, jint fs, jint canales, jlong inicio, jlong fin, jobject oyente) {
    OyenteJava o(env, oyente);
    Analisis a;
    const int r = analizarArchivo(texto(env, entrada).c_str(), fs, canales, inicio, fin, a, &o);
    if (r != TRAMO_OK) return nullptr;
    const float v[9] = {float(a.lufs), float(a.picoDb), float(a.ruidoDb), float(a.vozDb), float(a.snrDb),
                        float(a.zumbidoHz), float(a.zumbidoDb), float(a.saturacionPct), float(a.clicsPorMin)};
    jfloatArray res = env->NewFloatArray(9);
    env->SetFloatArrayRegion(res, 0, 9, v);
    return res;
}

extern "C" JNIEXPORT jlongArray JNICALL
Java_com_vozclara_nativo_Dsp_silencios(JNIEnv *env, jobject, jstring entrada, jint fs, jint canales, jfloatArray parametros, jlong inicio, jlong fin) {
    std::vector<int64_t> q;
    const int r = silenciosArchivo(texto(env, entrada).c_str(), fs, canales, flotantes(env, parametros), inicio, fin, q);
    return largos(env, r, q);
}
