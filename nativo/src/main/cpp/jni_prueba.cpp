#include <jni.h>
#include <string>

// Puente JNI de prueba: confirma que la librería nativa se carga y devuelve su versión y ABI.
extern "C" JNIEXPORT jstring JNICALL
Java_com_vozclara_nativo_Nativo_version(JNIEnv *env, jobject /* this */) {
#if defined(__aarch64__)
    const char *abi = "arm64-v8a";
#else
    const char *abi = "otra";
#endif
    std::string texto = std::string("vozclara_nativo 0.1 (") + abi + ")";
    return env->NewStringUTF(texto.c_str());
}

extern "C" JNIEXPORT jint JNICALL
Java_com_vozclara_nativo_Nativo_sumar(JNIEnv * /* env */, jobject /* this */, jint a, jint b) {
    return a + b;
}
