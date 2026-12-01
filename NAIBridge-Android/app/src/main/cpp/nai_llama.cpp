// On-device inference for NAI Bridge (Android), built on llama.cpp.
// One model is kept loaded; each request gets a fresh context so requests never share state.
#include <android/log.h>
#include <jni.h>
#include <unistd.h>

#include <algorithm>
#include <atomic>
#include <mutex>
#include <string>
#include <vector>

#include "chat.h"
#include "common.h"
#include "llama.h"
#include "sampling.h"

#define TAG "NAILlama"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

static std::mutex g_lock;
static llama_model *g_model = nullptr;
static std::atomic<bool> g_cancel{false};
static bool g_backend_ready = false;

static void log_callback(ggml_log_level level, const char *text, void *) {
    if (level >= GGML_LOG_LEVEL_WARN) __android_log_print(ANDROID_LOG_WARN, TAG, "%s", text);
}

static std::string jstring_to_std(JNIEnv *env, jstring value) {
    if (!value) return "";
    const char *chars = env->GetStringUTFChars(value, nullptr);
    std::string result(chars ? chars : "");
    if (chars) env->ReleaseStringUTFChars(value, chars);
    return result;
}

// Modified UTF-8 (JNI) cannot carry 4-byte sequences: build Java strings from UTF-8 bytes.
static jstring std_to_jstring(JNIEnv *env, const std::string &value) {
    jbyteArray bytes = env->NewByteArray((jsize) value.size());
    env->SetByteArrayRegion(bytes, 0, (jsize) value.size(), (const jbyte *) value.data());
    jclass string_class = env->FindClass("java/lang/String");
    jmethodID ctor = env->GetMethodID(string_class, "<init>", "([BLjava/lang/String;)V");
    jstring charset = env->NewStringUTF("UTF-8");
    auto result = (jstring) env->NewObject(string_class, ctor, bytes, charset);
    env->DeleteLocalRef(bytes);
    env->DeleteLocalRef(charset);
    env->DeleteLocalRef(string_class);
    return result;
}

static jobjectArray result_pair(JNIEnv *env, const std::string &text, const std::string &reason) {
    jclass string_class = env->FindClass("java/lang/String");
    jobjectArray out = env->NewObjectArray(2, string_class, nullptr);
    env->SetObjectArrayElement(out, 0, std_to_jstring(env, text));
    env->SetObjectArrayElement(out, 1, env->NewStringUTF(reason.c_str()));
    return out;
}

extern "C" JNIEXPORT void JNICALL
Java_fr_naibridge_app_LlamaNative_nativeInit(JNIEnv *env, jobject, jstring native_lib_dir) {
    std::lock_guard<std::mutex> guard(g_lock);
    if (g_backend_ready) return;
    llama_log_set(log_callback, nullptr);
    std::string dir = jstring_to_std(env, native_lib_dir);
    LOGI("Loading ggml backends from %s", dir.c_str());
    ggml_backend_load_all_from_path(dir.c_str());
    llama_backend_init();
    g_backend_ready = true;
}

extern "C" JNIEXPORT jstring JNICALL
Java_fr_naibridge_app_LlamaNative_nativeSystemInfo(JNIEnv *env, jobject) {
    return env->NewStringUTF(llama_print_system_info());
}

extern "C" JNIEXPORT jboolean JNICALL
Java_fr_naibridge_app_LlamaNative_nativeLoad(JNIEnv *env, jobject, jstring jpath) {
    std::lock_guard<std::mutex> guard(g_lock);
    if (g_model) { llama_model_free(g_model); g_model = nullptr; }
    std::string path = jstring_to_std(env, jpath);
    llama_model_params params = llama_model_default_params();
    g_model = llama_model_load_from_file(path.c_str(), params);
    if (!g_model) LOGE("Unable to load %s", path.c_str());
    return g_model != nullptr;
}

extern "C" JNIEXPORT void JNICALL
Java_fr_naibridge_app_LlamaNative_nativeUnload(JNIEnv *, jobject) {
    std::lock_guard<std::mutex> guard(g_lock);
    if (g_model) { llama_model_free(g_model); g_model = nullptr; }
}

extern "C" JNIEXPORT void JNICALL
Java_fr_naibridge_app_LlamaNative_nativeCancel(JNIEnv *, jobject) {
    g_cancel = true;
}

static std::string chatml(const std::vector<common_chat_msg> &messages) {
    std::string out;
    for (const auto &m : messages) out += "<|im_start|>" + m.role + "\n" + m.content + "<|im_end|>\n";
    out += "<|im_start|>assistant\n";
    return out;
}

// Returns [text, reason] where reason is "stop", "length", "cancel" or "error:<message>".
extern "C" JNIEXPORT jobjectArray JNICALL
Java_fr_naibridge_app_LlamaNative_nativeGenerate(
        JNIEnv *env, jobject, jobjectArray jroles, jobjectArray jcontents,
        jint n_ctx_requested, jint n_predict, jfloat temp, jfloat top_p,
        jfloat repeat_penalty, jint repeat_last_n, jobject listener) {
    std::lock_guard<std::mutex> guard(g_lock);
    g_cancel = false;
    if (!g_model) return result_pair(env, "", "error:aucun modèle chargé");

    std::vector<common_chat_msg> messages;
    const jsize count = env->GetArrayLength(jroles);
    for (jsize i = 0; i < count; i++) {
        common_chat_msg msg;
        msg.role = jstring_to_std(env, (jstring) env->GetObjectArrayElement(jroles, i));
        msg.content = jstring_to_std(env, (jstring) env->GetObjectArrayElement(jcontents, i));
        messages.push_back(msg);
    }

    const int trained = llama_model_n_ctx_train(g_model);
    const int n_ctx = std::max(512, std::min((int) n_ctx_requested, trained > 0 ? trained : (int) n_ctx_requested));
    const int n_threads = std::max(2, std::min(6, (int) sysconf(_SC_NPROCESSORS_ONLN) - 2));
    llama_context_params cparams = llama_context_default_params();
    cparams.n_ctx = n_ctx;
    cparams.n_batch = 512;
    cparams.n_ubatch = 512;
    cparams.n_threads = n_threads;
    cparams.n_threads_batch = n_threads;
    llama_context *ctx = llama_init_from_model(g_model, cparams);
    if (!ctx) return result_pair(env, "", "error:mémoire insuffisante pour créer le contexte");

    std::string prompt;
    auto templates = common_chat_templates_init(g_model, "");
    if (templates && common_chat_templates_was_explicit(templates.get())) {
        std::vector<common_chat_msg> past;
        for (size_t i = 0; i < messages.size(); i++) {
            const bool last = i + 1 == messages.size();
            prompt += common_chat_format_single(templates.get(), past, messages[i], last, false);
            past.push_back(messages[i]);
        }
    } else {
        prompt = chatml(messages);  // Dolphin models use ChatML.
    }

    llama_tokens tokens = common_tokenize(ctx, prompt, true, true);
    const int budget = n_ctx - 8;
    int max_new = std::max(16, std::min((int) n_predict, budget - (int) tokens.size()));
    if ((int) tokens.size() + 16 > budget) {
        llama_free(ctx);
        return result_pair(env, "", "error:demande trop longue pour le contexte du modèle");
    }

    jclass listener_class = listener ? env->GetObjectClass(listener) : nullptr;
    jmethodID on_progress = listener_class ? env->GetMethodID(listener_class, "onProgress", "(II)V") : nullptr;

    common_batch batch(ctx);
    const int batch_size = 512;
    for (int i = 0; i < (int) tokens.size(); i += batch_size) {
        if (g_cancel) { llama_free(ctx); return result_pair(env, "", "cancel"); }
        const int n = std::min((int) tokens.size() - i, batch_size);
        batch.clear();
        for (int j = 0; j < n; j++) batch.add(tokens[i + j], i + j, 0, i + j == (int) tokens.size() - 1);
        if (llama_process(ctx, LLAMA_PROCESS_TYPE_DECODE, batch.get()) != 0) {
            llama_free(ctx);
            return result_pair(env, "", "error:échec du traitement du prompt");
        }
        if (on_progress) env->CallVoidMethod(listener, on_progress, 0, i + n);
    }

    common_params_sampling sparams;
    sparams.temp = temp;
    sparams.top_p = top_p;
    sparams.penalty_repeat = repeat_penalty;
    sparams.penalty_last_n = repeat_last_n;
    common_sampler *sampler = common_sampler_init(g_model, sparams);
    const llama_vocab *vocab = llama_model_get_vocab(g_model);

    std::string out;
    std::string reason = "length";
    llama_pos pos = (llama_pos) tokens.size();
    for (int generated = 0; generated < max_new; generated++) {
        if (g_cancel) { reason = "cancel"; break; }
        const llama_token id = common_sampler_sample(sampler, ctx, -1);
        common_sampler_accept(sampler, id, true);
        if (llama_vocab_is_eog(vocab, id)) { reason = "stop"; break; }
        out += common_token_to_piece(ctx, id);
        batch.clear();
        batch.add(id, pos++, 0, true);
        if (llama_process(ctx, LLAMA_PROCESS_TYPE_DECODE, batch.get()) != 0) { reason = "error:échec de génération"; break; }
        if (on_progress && (generated % 4 == 0)) env->CallVoidMethod(listener, on_progress, generated + 1, (jint) tokens.size());
    }
    common_sampler_free(sampler);
    llama_free(ctx);
    return result_pair(env, out, reason);
}
