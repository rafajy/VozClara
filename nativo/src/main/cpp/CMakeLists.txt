cmake_minimum_required(VERSION 3.22.1)
project(vozclara_nativo LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)

# whisper.cpp y ggml se compilan SIEMPRE optimizados (también en debug): sin -O3 la transcripción
# sería decenas de veces más lenta. Las banderas de compilación posteriores ganan a las de CMAKE_*_FLAGS_DEBUG.
add_compile_options(-O3 -DNDEBUG -ffunction-sections -fdata-sections)

# ---- whisper.cpp v1.9.6 (copia fijada en ./whisper, sin backends de GPU) ----
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(WHISPER_ALL_WARNINGS OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_IS_DEV OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(GGML_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
# NEON + producto escalar (dotprod) + fp16: todos los SoC arm64 de gama media/alta desde 2018.
# i8mm no se activa: daría SIGILL en SoC anteriores a 2021 (ver docs/DECISIONES.md).
set(GGML_CPU_ARM_ARCH "armv8.2-a+dotprod+fp16" CACHE STRING "" FORCE)
# Corrección 11: núcleos KleidiAI de ARM (v1.32.0, copia en ./kleidiai sin pruebas ni documentación). Eligen en tiempo
# de ejecución i8mm/dotprod/SME según el procesador (sin riesgo de SIGILL) para q8_0 y f16. Se pueden desactivar en
# cada carga (Whisper.usarKleidiai) para comparar en el laboratorio.
set(GGML_CPU_KLEIDIAI ON CACHE BOOL "" FORCE)
set(FETCHCONTENT_SOURCE_DIR_KLEIDIAI "${CMAKE_CURRENT_SOURCE_DIR}/kleidiai" CACHE PATH "" FORCE)
add_subdirectory(whisper EXCLUDE_FROM_ALL)

# ---- Librería de VozClara ----
add_library(vozclara_nativo SHARED
        jni_prueba.cpp
        jni_whisper.cpp
        jni_audio.cpp
        jni_dsp.cpp
        jni_hablantes.cpp
        jni_mejora.cpp
        mejora/dpdfnet.cpp
        jni_cpu.cpp
        hablantes/segmentacion.cpp
        dsp/remuestreador.cpp
        dsp/fft.cpp
        dsp/sonoridad.cpp
        dsp/efectos.cpp
        dsp/tramos.cpp)
target_include_directories(vozclara_nativo PRIVATE ${CMAKE_CURRENT_SOURCE_DIR})
target_compile_options(vozclara_nativo PRIVATE -Wall -Wextra)
find_library(log-lib log)
target_link_libraries(vozclara_nativo whisper ${log-lib} android dl)
target_link_options(vozclara_nativo PRIVATE -Wl,--gc-sections -Wl,--exclude-libs,ALL)
