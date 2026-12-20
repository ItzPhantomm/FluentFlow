#include <jni.h>
#include <string>
#include <vector>
#include <mutex>
#include <algorithm>
#include <thread>
#include "whisper.h"

namespace {
std::mutex g_mutex;
whisper_context* g_ctx = nullptr;
std::string g_loaded_path;
}

extern "C" {

JNIEXPORT jboolean JNICALL
Java_com_fluentflow_app_audio_WhisperNative_nativeLoadModel(
    JNIEnv* env,
    jclass /*clazz*/,
    jstring modelPath
) {
    if (!modelPath) return JNI_FALSE;
    const char* raw = env->GetStringUTFChars(modelPath, nullptr);
    std::string path(raw ? raw : "");
    env->ReleaseStringUTFChars(modelPath, raw);
    if (path.empty()) return JNI_FALSE;

    std::lock_guard<std::mutex> lock(g_mutex);
    if (g_ctx != nullptr && g_loaded_path == path) {
        return JNI_TRUE;
    }
    if (g_ctx != nullptr) {
        whisper_free(g_ctx);
        g_ctx = nullptr;
        g_loaded_path.clear();
    }

    whisper_context_params cparams = whisper_context_default_params();
    cparams.use_gpu = false;
    cparams.flash_attn = false;
    g_ctx = whisper_init_from_file_with_params(path.c_str(), cparams);
    if (!g_ctx) return JNI_FALSE;

    g_loaded_path = path;
    return JNI_TRUE;
}

JNIEXPORT jstring JNICALL
Java_com_fluentflow_app_audio_WhisperNative_nativeTranscribePcm16(
    JNIEnv* env,
    jclass /*clazz*/,
    jshortArray pcm16,
    jstring languageHint
) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_ctx || !pcm16) {
        return env->NewStringUTF("");
    }

    const jsize n = env->GetArrayLength(pcm16);
    if (n <= 1600) { // < 0.1s at 16kHz
        return env->NewStringUTF("");
    }

    std::vector<jshort> raw(static_cast<size_t>(n));
    env->GetShortArrayRegion(pcm16, 0, n, raw.data());

    std::vector<float> pcmf32(static_cast<size_t>(n));
    for (jsize i = 0; i < n; ++i) {
        pcmf32[static_cast<size_t>(i)] = static_cast<float>(raw[static_cast<size_t>(i)]) / 32768.0f;
    }

    std::string lang = "en";
    if (languageHint) {
        const char* lc = env->GetStringUTFChars(languageHint, nullptr);
        if (lc && lc[0] != '\0') {
            std::string tmp(lc);
            if (tmp == "auto") {
                lang = "auto";
            } else if (tmp.size() >= 2) {
                lang = tmp.substr(0, 2);
            }
        }
        env->ReleaseStringUTFChars(languageHint, lc);
    }

    const int hw = static_cast<int>(std::thread::hardware_concurrency());
    const int n_threads = std::max(2, std::min(6, hw > 0 ? hw : 4));

    whisper_full_params wparams = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    wparams.n_threads = n_threads;
    wparams.print_progress = false;
    wparams.print_special = false;
    wparams.print_realtime = false;
    wparams.print_timestamps = false;
    wparams.translate = false;
    wparams.no_context = true;
    wparams.single_segment = false;
    wparams.suppress_blank = true;
    wparams.suppress_nst = true;
    wparams.language = (lang == "auto") ? "auto" : lang.c_str();
    wparams.greedy.best_of = 1;

    if (whisper_full(g_ctx, wparams, pcmf32.data(), static_cast<int>(pcmf32.size())) != 0) {
        return env->NewStringUTF("");
    }

    std::string out;
    const int n_segments = whisper_full_n_segments(g_ctx);
    for (int i = 0; i < n_segments; ++i) {
        const char* seg = whisper_full_get_segment_text(g_ctx, i);
        if (seg) {
            out += seg;
        }
    }

    // Trim leading/trailing spaces
    const size_t first = out.find_first_not_of(" \t\n\r");
    if (first == std::string::npos) return env->NewStringUTF("");
    const size_t last = out.find_last_not_of(" \t\n\r");
    out = out.substr(first, last - first + 1);
    return env->NewStringUTF(out.c_str());
}

JNIEXPORT void JNICALL
Java_com_fluentflow_app_audio_WhisperNative_nativeFree(
    JNIEnv* /*env*/,
    jclass /*clazz*/
) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (g_ctx != nullptr) {
        whisper_free(g_ctx);
        g_ctx = nullptr;
        g_loaded_path.clear();
    }
}

} // extern "C"
