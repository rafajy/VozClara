cmake_minimum_required(VERSION 3.22.1)
project(vozclara_nativo LANGUAGES C CXX)

# Fase 01: solo un puente JNI de prueba. whisper.cpp y el DSP llegan en las fases 05 y 10.
add_library(vozclara_nativo SHARED jni_prueba.cpp)
target_compile_options(vozclara_nativo PRIVATE -Wall -Wextra)
find_library(log-lib log)
target_link_libraries(vozclara_nativo ${log-lib})
