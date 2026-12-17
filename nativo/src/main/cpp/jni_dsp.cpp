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

extern "C" JNIEXPORT jlong JNICALL
Java_com_vozclara_nativo_Dsp_aplicarCadena(JNIEnv *env, jobject, jstring entrada, jstring salida, jint fs, jint canales, jintArray tipos,
                                           jobjectArray parametros, jlongArray inicios, jlongArray fines, jintArray fundidos, jobject oyente) {
    const jsize n = env->GetArrayLength(tipos);
    if (env->GetArrayLength(parametros) != n || env->GetArrayLength(inicios) != n || env->GetArrayLength(fines) != n ||
        env->GetArrayLength(fundidos) != n) return TRAMO_ERROR_TIPO;
    std::vector<jint> t(static_cast<size_t>(n)), fu(static_cast<size_t>(n));
    std::vector<jlong> a(static_cast<size_t>(n)), b(static_cast<size_t>(n));
    if (n > 0) {
        env->GetIntArrayRegion(tipos, 0, n, t.data());
        env->GetIntArrayRegion(fundidos, 0, n, fu.data());
        env->GetLongArrayRegion(inicios, 0, n, a.data());
        env->GetLongArrayRegion(fines, 0, n, b.data());
    }
    std::vector<PasoCadena> pasos;
    for (jsize k = 0; k < n; ++k) {
        auto p = static_cast<jfloatArray>(env->GetObjectArrayElement(parametros, k));
        pasos.push_back({int(t[size_t(k)]), flotantes(env, p), int64_t(a[size_t(k)]), int64_t(b[size_t(k)]), int(fu[size_t(k)])});
        if (p) env->DeleteLocalRef(p);
    }
    OyenteJava o(env, oyente);
    return aplicarCadena(texto(env, entrada).c_str(), texto(env, salida).c_str(), fs, canales, pasos, &o);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_vozclara_nativo_Dsp_necesitaAnalisis(JNIEnv *env, jobject, jint tipo, jfloatArray parametros, jint fs, jint canales) {
    return necesitaAnalisis(tipo, flotantes(env, parametros), fs, canales) ? JNI_TRUE : JNI_FALSE;
}
