// Registro (log) de los módulos JNI: en Android va a logcat; en el escritorio (Linux), a la salida de errores.
#pragma once
#if defined(__ANDROID__)
#include <android/log.h>
#else
#include <cstdarg>
#include <cstdio>
enum { ANDROID_LOG_DEBUG = 3, ANDROID_LOG_INFO = 4, ANDROID_LOG_WARN = 5, ANDROID_LOG_ERROR = 6 };
static inline int __android_log_print(int nivel, const char *etiqueta, const char *formato, ...) {
    if (nivel < ANDROID_LOG_INFO) return 0;
    std::fprintf(stderr, "%s: ", etiqueta);
    va_list a;
    va_start(a, formato);
    int n = std::vfprintf(stderr, formato, a);
    va_end(a);
    std::fputc('\n', stderr);
    return n;
}
#endif
