// Afinidad de CPU del hilo actual (bloque 4 de rendimiento). Android puede limitar los núcleos que usa un proceso o
// un hilo (cpuset del grupo en que lo pone el sistema); si se lanzan más hilos de cálculo que núcleos permitidos, las
// esperas entre hilos de ggml y ONNX Runtime se disparan. Los hilos que crean whisper.cpp y ONNX Runtime heredan la
// afinidad del hilo que los crea, así que basta con fijarla en el hilo que llama.
#include <jni.h>
#include <sched.h>
#include <vector>

extern "C" JNIEXPORT jintArray JNICALL
Java_com_vozclara_nativo_NucleosCpu_afinidad(JNIEnv *env, jobject) {
    cpu_set_t c;
    CPU_ZERO(&c);
    std::vector<jint> v;
    if (sched_getaffinity(0, sizeof(c), &c) == 0) {
        for (int i = 0; i < CPU_SETSIZE && v.size() < 64; ++i) if (CPU_ISSET(i, &c)) v.push_back(i);
    }
    jintArray r = env->NewIntArray(static_cast<jsize>(v.size()));
    if (r && !v.empty()) env->SetIntArrayRegion(r, 0, static_cast<jsize>(v.size()), v.data());
    return r;
}

/** Fija la afinidad del hilo actual; el núcleo la recorta a los núcleos que permite su cpuset (falla si no queda ninguno). */
extern "C" JNIEXPORT jboolean JNICALL
Java_com_vozclara_nativo_NucleosCpu_fijarAfinidad(JNIEnv *env, jobject, jintArray jCpus) {
    if (!jCpus) return JNI_FALSE;
    jsize n = env->GetArrayLength(jCpus);
    if (n <= 0) return JNI_FALSE;
    std::vector<jint> v(static_cast<size_t>(n));
    env->GetIntArrayRegion(jCpus, 0, n, v.data());
    cpu_set_t c;
    CPU_ZERO(&c);
    for (jint i : v) if (i >= 0 && i < CPU_SETSIZE) CPU_SET(i, &c);
    return sched_setaffinity(0, sizeof(c), &c) == 0 ? JNI_TRUE : JNI_FALSE;
}
