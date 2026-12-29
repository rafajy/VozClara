# VozClara para Linux x86_64: la misma biblioteca nativa que en Android (whisper.cpp, DSP, hablantes, mejora de voz),
# compilada desde las fuentes de nativo/src/main/cpp. Base x86-64-v3 (AVX2, FMA, F16C: procesadores desde 2013–2015).
cmake_minimum_required(VERSION 3.22.1)
project(vozclara_nativo LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)
set(FUENTES ${CMAKE_CURRENT_SOURCE_DIR}/../../nativo/src/main/cpp)

add_compile_options(-O3 -DNDEBUG -ffunction-sections -fdata-sections)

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
set(GGML_AVX ON CACHE BOOL "" FORCE)
set(GGML_AVX2 ON CACHE BOOL "" FORCE)
set(GGML_FMA ON CACHE BOOL "" FORCE)
set(GGML_F16C ON CACHE BOOL "" FORCE)
set(GGML_BMI2 ON CACHE BOOL "" FORCE)
add_subdirectory(${FUENTES}/whisper whisper EXCLUDE_FROM_ALL)

# Solo las cabeceras de JNI (jni.h, jni_md.h) del JDK: no hace falta AWT.
if(NOT JAVA_HOME)
    set(JAVA_HOME $ENV{JAVA_HOME})
endif()
set(JNI_INCLUDE_DIRS ${JAVA_HOME}/include ${JAVA_HOME}/include/linux)

add_library(vozclara_nativo SHARED
        ${FUENTES}/jni_prueba.cpp
        ${FUENTES}/jni_whisper.cpp
        ${FUENTES}/jni_audio.cpp
        ${FUENTES}/jni_dsp.cpp
        ${FUENTES}/jni_hablantes.cpp
        ${FUENTES}/jni_mejora.cpp
        ${FUENTES}/mejora/dpdfnet.cpp
        ${FUENTES}/jni_cpu.cpp
        ${FUENTES}/hablantes/segmentacion.cpp
        ${FUENTES}/dsp/remuestreador.cpp
        ${FUENTES}/dsp/fft.cpp
        ${FUENTES}/dsp/sonoridad.cpp
        ${FUENTES}/dsp/efectos.cpp
        ${FUENTES}/dsp/tramos.cpp)
target_include_directories(vozclara_nativo PRIVATE ${FUENTES} ${JNI_INCLUDE_DIRS})
target_compile_options(vozclara_nativo PRIVATE -Wall -Wextra)
target_link_libraries(vozclara_nativo whisper dl pthread)
target_link_options(vozclara_nativo PRIVATE -Wl,--gc-sections -Wl,--exclude-libs,ALL -static-libstdc++ -static-libgcc)
