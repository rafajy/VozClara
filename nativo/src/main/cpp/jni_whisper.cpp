// Puente JNI con whisper.cpp: cargar modelo, transcribir con progreso, segmentos y cancelación.
#include <android/log.h>
#include <jni.h>

#include <atomic>
#include <cstring>
#include <string>
#include <vector>

#include "whisper.h"

#define ETIQUETA "VozClaraWhisper"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, ETIQUETA, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, ETIQUETA, __VA_ARGS__)

namespace {

struct Sesion {
    whisper_context *ctx = nullptr;
    std::atomic<bool> cancelar{false};
    // Modelo Silero (ggml) del VAD de whisper.cpp; vacío = sin VAD. Solo se usa fuera del vivo.
    std::string vad;
};

struct Llamada {
    JNIEnv *env;
    jobject oyente;
    jmethodID progreso;
    jmethodID segmento;
    Sesion *sesion;
    whisper_token eot;
    bool fallo = false;
};

void registro(ggml_log_level nivel, const char *texto, void *) {
    if (nivel >= GGML_LOG_LEVEL_WARN) LOGW("%s", texto);
}

jbyteArray aBytes(JNIEnv *env, const char *s) {
    const jsize n = jsize(s ? std::strlen(s) : 0);
    jbyteArray a = env->NewByteArray(n);
    if (n > 0) env->SetByteArrayRegion(a, 0, n, reinterpret_cast<const jbyte *>(s));
    return a;
}

void alNuevoSegmento(whisper_context *ctx, whisper_state *state, int nNuevos, void *datos) {
    auto *ll = static_cast<Llamada *>(datos);
    if (ll->fallo) return;
    JNIEnv *env = ll->env;
    const int total = whisper_full_n_segments_from_state(state);
    for (int s = total - nNuevos; s < total; ++s) {
        const int64_t t0 = whisper_full_get_segment_t0_from_state(state, s) * 10;
        const int64_t t1 = whisper_full_get_segment_t1_from_state(state, s) * 10;
        const char *texto = whisper_full_get_segment_text_from_state(state, s);
        const int nTok = whisper_full_n_tokens_from_state(state, s);
        std::string bytes;
        std::vector<jint> fines;
        std::vector<jlong> t0s, t1s;
        std::vector<jfloat> probs;
        for (int k = 0; k < nTok; ++k) {
            const whisper_token_data d = whisper_full_get_token_data_from_state(state, s, k);
            if (d.id >= ll->eot) continue;  // fichas especiales y marcas de tiempo
            const char *tt = whisper_full_get_token_text_from_state(ctx, state, s, k);
            bytes.append(tt ? tt : "");
            fines.push_back(jint(bytes.size()));
            t0s.push_back(jlong(whisper_full_get_token_t0_from_state(state, s, k) * 10));
            t1s.push_back(jlong(whisper_full_get_token_t1_from_state(state, s, k) * 10));
            probs.push_back(d.p);
        }
        const jsize n = jsize(fines.size());
        jbyteArray jTexto = aBytes(env, texto);
        jbyteArray jTok = aBytes(env, bytes.c_str());
        jintArray jFines = env->NewIntArray(n);
        jlongArray jT0 = env->NewLongArray(n);
        jlongArray jT1 = env->NewLongArray(n);
        jfloatArray jP = env->NewFloatArray(n);
        if (n > 0) {
            env->SetIntArrayRegion(jFines, 0, n, fines.data());
            env->SetLongArrayRegion(jT0, 0, n, t0s.data());
            env->SetLongArrayRegion(jT1, 0, n, t1s.data());
            env->SetFloatArrayRegion(jP, 0, n, probs.data());
        }
        env->CallVoidMethod(ll->oyente, ll->segmento, jlong(t0), jlong(t1), jTexto, jTok, jFines, jT0, jT1, jP);
        env->DeleteLocalRef(jTexto); env->DeleteLocalRef(jTok); env->DeleteLocalRef(jFines);
        env->DeleteLocalRef(jT0); env->DeleteLocalRef(jT1); env->DeleteLocalRef(jP);
        if (env->ExceptionCheck()) { ll->fallo = true; return; }
    }
}

void alProgreso(whisper_context *, whisper_state *, int progreso, void *datos) {
    auto *ll = static_cast<Llamada *>(datos);
    if (ll->fallo) return;
    ll->env->CallVoidMethod(ll->oyente, ll->progreso, jint(progreso));
    if (ll->env->ExceptionCheck()) { ll->fallo = true; }
}

// Para si se canceló la sesión o si falló un callback de esta llamada (la bandera de la sesión no se toca: en vivo
// la misma sesión transcribe muchos tramos y un fallo puntual no debe dejarla cancelada para siempre).
bool alAbortar(void *datos) {
    auto *ll = static_cast<Llamada *>(datos);
    return ll->fallo || ll->sesion->cancelar.load();
}

}  // namespace

extern "C" JNIEXPORT jlong JNICALL
Java_com_vozclara_nativo_Whisper_cargar(JNIEnv *env, jobject, jstring jRuta) {
    whisper_log_set(registro, nullptr);
    const char *ruta = env->GetStringUTFChars(jRuta, nullptr);
    whisper_context_params cp = whisper_context_default_params();
    cp.use_gpu = false;
    whisper_context *ctx = whisper_init_from_file_with_params(ruta, cp);
    env->ReleaseStringUTFChars(jRuta, ruta);
    if (!ctx) return 0;
    auto *s = new Sesion();
    s->ctx = ctx;
    return reinterpret_cast<jlong>(s);
}

extern "C" JNIEXPORT void JNICALL
Java_com_vozclara_nativo_Whisper_liberar(JNIEnv *, jobject, jlong h) {
    auto *s = reinterpret_cast<Sesion *>(h);
    if (!s) return;
    whisper_free(s->ctx);
    delete s;
}

extern "C" JNIEXPORT void JNICALL
Java_com_vozclara_nativo_Whisper_cancelar(JNIEnv *, jobject, jlong h) {
    auto *s = reinterpret_cast<Sesion *>(h);
    if (s) s->cancelar = true;
}

extern "C" JNIEXPORT void JNICALL
Java_com_vozclara_nativo_Whisper_fijarVad(JNIEnv *env, jobject, jlong h, jstring jRuta) {
    auto *s = reinterpret_cast<Sesion *>(h);
    if (!s) return;
    if (!jRuta) { s->vad.clear(); return; }
    const char *c = env->GetStringUTFChars(jRuta, nullptr);
    s->vad = c;
    env->ReleaseStringUTFChars(jRuta, c);
}

extern "C" void whisper_vozclara_fijar_hilos_max(const whisper_context *ctx, int n);

/** Tope de hilos para las ventanas siguientes de la transcripción en curso de [h] (0 = los pedidos). */
extern "C" JNIEXPORT void JNICALL
Java_com_vozclara_nativo_Whisper_fijarHilosMax(JNIEnv *, jobject, jlong h, jint n) {
    auto *s = reinterpret_cast<Sesion *>(h);
    whisper_vozclara_fijar_hilos_max(s ? s->ctx : nullptr, n);
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_vozclara_nativo_Whisper_infoSistema(JNIEnv *env, jobject) {
    return env->NewStringUTF(whisper_print_system_info());
}

/** Devuelve 0 si termina, 1 si se canceló y < 0 si falla. */
extern "C" JNIEXPORT jint JNICALL
Java_com_vozclara_nativo_Whisper_transcribir(JNIEnv *env, jobject, jlong h, jfloatArray jPcm, jint hilos,
                                              jint haz, jfloat temperatura, jfloat umbralNoVoz, jstring jPrompt,
                                              jint maxLongitud, jint audioCtx, jboolean sinContexto,
                                              jobject oyente) {
    auto *s = reinterpret_cast<Sesion *>(h);
    if (!s || !s->ctx) return -1;
    // La bandera no se reinicia aquí: cada trabajo crea su propia sesión (cargar) y una cancelación
    // que llegue antes de empezar la llamada no debe perderse.

    whisper_full_params p = whisper_full_default_params(haz > 1 ? WHISPER_SAMPLING_BEAM_SEARCH : WHISPER_SAMPLING_GREEDY);
    p.n_threads = hilos;
    p.language = "es";
    p.translate = false;
    p.detect_language = false;
    p.print_progress = false;
    p.print_realtime = false;
    p.print_special = false;
    p.print_timestamps = false;
    p.token_timestamps = true;
    // En vivo: cada fragmento es independiente (el contexto va en el prompt) y el codificador solo procesa
    // la duración del fragmento (audio_ctx) en lugar de 30 s, mucho más rápido.
    p.no_context = sinContexto == JNI_TRUE;
    if (audioCtx > 0) p.audio_ctx = audioCtx;
    if (sinContexto == JNI_TRUE) {
        // En vivo no se reintenta subiendo la temperatura: cada reintento decodifica 5 candidatos y, en tramos cortos
        // o dudosos, una sola frase tardaba más de 50 s en el móvil. Tope de fichas proporcional a la duración
        // (≈8 por segundo) para cortar bucles de repetición.
        p.temperature_inc = 0.0f;
        if (audioCtx > 0) p.max_tokens = audioCtx * 8 / 50 + 32;
        // Un solo segmento por tramo: con audio_ctx reducido, whisper avanzaba por el tramo en ventanas pequeñas
        // (un codificador por ventana) y un tramo de 13 s pasaba de 40 s en el móvil (fase 11).
        p.single_segment = true;
    }
    if (sinContexto != JNI_TRUE && !s->vad.empty()) {
        // VAD de whisper.cpp: solo se transcriben los tramos con voz (unidos con 0,1 s de silencio) y los tiempos de
        // segmentos y fichas se devuelven en la línea del audio original. Más rápido y sin texto inventado en silencios.
        p.vad = true;
        p.vad_model_path = s->vad.c_str();
        p.vad_params.min_silence_duration_ms = 500;
        p.vad_params.speech_pad_ms = 200;
    }
    if (haz > 1) p.beam_search.beam_size = haz;
    p.temperature = temperatura;
    p.no_speech_thold = umbralNoVoz;
    if (maxLongitud > 0) { p.max_len = maxLongitud; p.split_on_word = true; }

    std::string prompt;
    if (jPrompt) {
        const char *c = env->GetStringUTFChars(jPrompt, nullptr);
        prompt = c;
        env->ReleaseStringUTFChars(jPrompt, c);
        if (!prompt.empty()) p.initial_prompt = prompt.c_str();
    }

    jclass clase = env->GetObjectClass(oyente);
    Llamada ll{env, oyente, env->GetMethodID(clase, "progreso", "(I)V"),
               env->GetMethodID(clase, "segmento", "(JJ[B[B[I[J[J[F)V"), s, whisper_token_eot(s->ctx)};
    if (!ll.progreso || !ll.segmento) return -2;
    p.new_segment_callback = alNuevoSegmento;
    p.new_segment_callback_user_data = &ll;
    p.progress_callback = alProgreso;
    p.progress_callback_user_data = &ll;
    p.abort_callback = alAbortar;
    p.abort_callback_user_data = &ll;

    jsize n = env->GetArrayLength(jPcm);
    std::vector<float> pcm(static_cast<size_t>(n));
    env->GetFloatArrayRegion(jPcm, 0, n, pcm.data());

    const int r = whisper_full(s->ctx, p, pcm.data(), int(n));
    if (ll.fallo) return -3;
    if (s->cancelar.load()) return 1;
    if (r != 0) LOGW("whisper_full devolvió %d", r);
    return r == 0 ? 0 : -4;
}

// Corrección 11: KleidiAI sí/no para las siguientes cargas (las sesiones ya cargadas no cambian).
extern bool vozclara_sin_kleidiai;
extern "C" JNIEXPORT void JNICALL
Java_com_vozclara_nativo_Whisper_usarKleidiai(JNIEnv *, jobject, jboolean usar) {
    vozclara_sin_kleidiai = usar != JNI_TRUE;
}
