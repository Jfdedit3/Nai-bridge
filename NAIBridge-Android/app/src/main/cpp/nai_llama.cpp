// On-device inference for NAI Bridge (Android), built on llama.cpp.
// One model is kept loaded; each request gets a fresh context so requests never share state.
#include <android/log.h>
#include <fcntl.h>
#include <jni.h>
#include <signal.h>
#include <ucontext.h>
#include <unistd.h>

#include <algorithm>
#include <atomic>
#include <cstring>
#include <exception>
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

// Async-signal-safe crash log so a SIGILL/SIGSEGV is written before the :llm
// process dies. The UI process then reads this file and shows a French error.
static char g_crash_path[512];
static int g_crash_fd = -1;
static struct sigaction g_prev_crash[32];

static void crash_write(int fd, const char *s) {
    if (fd < 0 || !s) return;
    size_t n = strlen(s);
    while (n > 0) {
        ssize_t w = write(fd, s, n);
        if (w <= 0) break;
        s += (size_t) w;
        n -= (size_t) w;
    }
}

static void crash_write_dec(int fd, long v) {
    char buf[32];
    int i = 0;
    if (v < 0) { crash_write(fd, "-"); v = -v; }
    if (v == 0) buf[i++] = '0';
    while (v > 0 && i < (int) sizeof(buf) - 1) { buf[i++] = (char) ('0' + (v % 10)); v /= 10; }
    for (int a = 0, b = i - 1; a < b; a++, b--) { char tmp = buf[a]; buf[a] = buf[b]; buf[b] = tmp; }
    buf[i] = 0;
    crash_write(fd, buf);
}

static void crash_write_hex(int fd, unsigned long v) {
    crash_write(fd, "0x");
    char buf[17];
    const char *digits = "0123456789abcdef";
    for (int i = 15; i >= 0; i--) { buf[15 - i] = digits[(v >> (i * 4)) & 0xF]; }
    buf[16] = 0;
    crash_write(fd, buf);
}

static const char *signal_name(int sig) {
    switch (sig) {
        case SIGILL: return "SIGILL";
        case SIGSEGV: return "SIGSEGV";
        case SIGABRT: return "SIGABRT";
        case SIGBUS: return "SIGBUS";
        case SIGFPE: return "SIGFPE";
        default: return "signal";
    }
}

static void handle_native_crash(int sig, siginfo_t *info, void *uc) {
    int fd = g_crash_fd;
    if (fd < 0 && g_crash_path[0]) fd = open(g_crash_path, O_WRONLY | O_CREAT | O_APPEND, 0644);
    if (fd >= 0) {
        crash_write(fd, "\nNATIVE_CRASH signal=");
        crash_write_dec(fd, sig);
        crash_write(fd, " ");
        crash_write(fd, signal_name(sig));
        crash_write(fd, " addr=");
        crash_write_hex(fd, (unsigned long) (info ? info->si_addr : nullptr));
#if defined(__aarch64__)
        if (uc) {
            auto *ctx = (ucontext_t *) uc;
            crash_write(fd, " pc=");
            crash_write_hex(fd, (unsigned long) ctx->uc_mcontext.pc);
        }
#endif
        crash_write(fd, "\n");
        fsync(fd);
        if (fd != g_crash_fd) close(fd);
    }
    // Re-raise so the process still dies; the UI process observes binder death.
    if (sig >= 0 && sig < 32) sigaction(sig, &g_prev_crash[sig], nullptr);
    raise(sig);
}

static void install_crash_handler(const char *path) {
    if (path && path[0]) {
        strncpy(g_crash_path, path, sizeof(g_crash_path) - 1);
        g_crash_path[sizeof(g_crash_path) - 1] = 0;
        if (g_crash_fd >= 0) close(g_crash_fd);
        g_crash_fd = open(g_crash_path, O_WRONLY | O_CREAT | O_APPEND, 0644);
    }
    struct sigaction sa;
    memset(&sa, 0, sizeof(sa));
    sa.sa_sigaction = handle_native_crash;
    sa.sa_flags = SA_SIGINFO | SA_RESETHAND;
    sigemptyset(&sa.sa_mask);
    const int signals[] = { SIGILL, SIGSEGV, SIGABRT, SIGBUS, SIGFPE };
    for (int s : signals) {
        if (s >= 0 && s < 32) sigaction(s, &sa, &g_prev_crash[s]);
    }
}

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

static void call_progress(JNIEnv *env, jobject listener, jmethodID on_progress, int generated, int prompt) {
    if (!listener || !on_progress) return;
    env->CallVoidMethod(listener, on_progress, generated, prompt);
    if (env->ExceptionCheck()) {
        env->ExceptionDescribe();
        env->ExceptionClear();
    }
}

static bool ends_with(const std::string &value, const char *suffix) {
    const size_t n = std::char_traits<char>::length(suffix);
    return value.size() >= n && value.compare(value.size() - n, n, suffix) == 0;
}

extern "C" JNIEXPORT void JNICALL
Java_fr_naibridge_app_LlamaNative_nativeInit(JNIEnv *env, jobject, jstring native_lib_dir, jstring crash_log_path) {
    try {
        std::lock_guard<std::mutex> guard(g_lock);
        if (g_backend_ready) return;
        install_crash_handler(jstring_to_std(env, crash_log_path).c_str());
        llama_log_set(log_callback, nullptr);
        // Single conservative armv8-a backend is linked in. Do not dlopen
        // armv8.2/armv9 variants: scoring them SIGILL'd on older CPUs.
        (void) native_lib_dir;
        LOGI("llama_backend_init (armv8-a, no KleidiAI, no OpenMP)");
        llama_backend_init();
        g_backend_ready = true;
    } catch (const std::exception &e) {
        LOGE("nativeInit exception: %s", e.what());
        jclass ex = env->FindClass("java/lang/IllegalStateException");
        env->ThrowNew(ex, e.what());
    } catch (...) {
        LOGE("nativeInit unknown exception");
        jclass ex = env->FindClass("java/lang/IllegalStateException");
        env->ThrowNew(ex, "Échec de l'initialisation du moteur IA.");
    }
}

extern "C" JNIEXPORT jstring JNICALL
Java_fr_naibridge_app_LlamaNative_nativeSystemInfo(JNIEnv *env, jobject) {
    try {
        return env->NewStringUTF(llama_print_system_info());
    } catch (...) {
        return env->NewStringUTF("");
    }
}

extern "C" JNIEXPORT jboolean JNICALL
Java_fr_naibridge_app_LlamaNative_nativeLoad(JNIEnv *env, jobject, jstring jpath) {
    try {
        std::lock_guard<std::mutex> guard(g_lock);
        if (g_model) { llama_model_free(g_model); g_model = nullptr; }
        std::string path = jstring_to_std(env, jpath);
        if (path.empty() || ends_with(path, ".part") || !ends_with(path, ".gguf")) {
            LOGE("Refusing to load %s", path.c_str());
            return JNI_FALSE;
        }
        llama_model_params params = llama_model_default_params();
        params.load_mode = LLAMA_LOAD_MODE_MMAP;
        LOGI("Loading model %s (mmap)", path.c_str());
        g_model = llama_model_load_from_file(path.c_str(), params);
        if (!g_model) {
            LOGE("mmap load failed, retrying without mmap");
            params.load_mode = LLAMA_LOAD_MODE_NONE;
            g_model = llama_model_load_from_file(path.c_str(), params);
        }
        if (!g_model) LOGE("Unable to load %s", path.c_str());
        return g_model != nullptr;
    } catch (const std::exception &e) {
        LOGE("nativeLoad exception: %s", e.what());
        if (g_model) { llama_model_free(g_model); g_model = nullptr; }
        return JNI_FALSE;
    } catch (...) {
        LOGE("nativeLoad unknown exception");
        if (g_model) { llama_model_free(g_model); g_model = nullptr; }
        return JNI_FALSE;
    }
}

extern "C" JNIEXPORT void JNICALL
Java_fr_naibridge_app_LlamaNative_nativeUnload(JNIEnv *, jobject) {
    try {
        std::lock_guard<std::mutex> guard(g_lock);
        if (g_model) { llama_model_free(g_model); g_model = nullptr; }
    } catch (...) {
        LOGE("nativeUnload exception");
        g_model = nullptr;
    }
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

struct ContextGuard {
    llama_context *ctx = nullptr;
    ~ContextGuard() { if (ctx) llama_free(ctx); }
};

struct SamplerGuard {
    common_sampler *sampler = nullptr;
    ~SamplerGuard() { if (sampler) common_sampler_free(sampler); }
};

// Returns [text, reason] where reason is "stop", "length", "cancel" or "error:<message>".
extern "C" JNIEXPORT jobjectArray JNICALL
Java_fr_naibridge_app_LlamaNative_nativeGenerate(
        JNIEnv *env, jobject, jobjectArray jroles, jobjectArray jcontents,
        jint n_ctx_requested, jint n_predict, jfloat temp, jfloat top_p,
        jfloat repeat_penalty, jint repeat_last_n, jobject listener) {
    try {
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
        const int n_ctx = std::max(512, std::min({(int) n_ctx_requested, 2048, trained > 0 ? trained : 2048}));
        const int n_cpu = (int) sysconf(_SC_NPROCESSORS_ONLN);
        const int n_threads = std::max(1, std::min(4, n_cpu > 0 ? n_cpu : 2));
        const int batch_size = 128;
        llama_context_params cparams = llama_context_default_params();
        cparams.n_ctx = n_ctx;
        cparams.n_batch = batch_size;
        cparams.n_ubatch = batch_size;
        cparams.n_threads = n_threads;
        cparams.n_threads_batch = n_threads;

        ContextGuard ctx_guard;
        ctx_guard.ctx = llama_init_from_model(g_model, cparams);
        if (!ctx_guard.ctx) return result_pair(env, "", "error:mémoire insuffisante pour créer le contexte");
        llama_context *ctx = ctx_guard.ctx;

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
            return result_pair(env, "", "error:demande trop longue pour le contexte du modèle");
        }

        jclass listener_class = listener ? env->GetObjectClass(listener) : nullptr;
        jmethodID on_progress = listener_class ? env->GetMethodID(listener_class, "onProgress", "(II)V") : nullptr;

        common_batch batch(ctx);
        for (int i = 0; i < (int) tokens.size(); i += batch_size) {
            if (g_cancel) return result_pair(env, "", "cancel");
            const int n = std::min((int) tokens.size() - i, batch_size);
            batch.clear();
            for (int j = 0; j < n; j++) batch.add(tokens[i + j], i + j, 0, i + j == (int) tokens.size() - 1);
            if (llama_process(ctx, LLAMA_PROCESS_TYPE_DECODE, batch.get()) != 0) {
                return result_pair(env, "", "error:échec du traitement du prompt");
            }
            call_progress(env, listener, on_progress, 0, i + n);
        }

        common_params_sampling sparams;
        sparams.temp = temp;
        sparams.top_p = top_p;
        sparams.penalty_repeat = repeat_penalty;
        sparams.penalty_last_n = repeat_last_n;
        SamplerGuard sampler_guard;
        sampler_guard.sampler = common_sampler_init(g_model, sparams);
        if (!sampler_guard.sampler) return result_pair(env, "", "error:impossible d'initialiser l'échantillonneur");
        const llama_vocab *vocab = llama_model_get_vocab(g_model);

        std::string out;
        std::string reason = "length";
        llama_pos pos = (llama_pos) tokens.size();
        for (int generated = 0; generated < max_new; generated++) {
            if (g_cancel) { reason = "cancel"; break; }
            const llama_token id = common_sampler_sample(sampler_guard.sampler, ctx, -1);
            common_sampler_accept(sampler_guard.sampler, id, true);
            if (llama_vocab_is_eog(vocab, id)) { reason = "stop"; break; }
            out += common_token_to_piece(ctx, id);
            batch.clear();
            batch.add(id, pos++, 0, true);
            if (llama_process(ctx, LLAMA_PROCESS_TYPE_DECODE, batch.get()) != 0) { reason = "error:échec de génération"; break; }
            if (generated % 4 == 0) call_progress(env, listener, on_progress, generated + 1, (jint) tokens.size());
        }
        return result_pair(env, out, reason);
    } catch (const std::exception &e) {
        LOGE("nativeGenerate exception: %s", e.what());
        return result_pair(env, "", std::string("error:") + e.what());
    } catch (...) {
        LOGE("nativeGenerate unknown exception");
        return result_pair(env, "", "error:erreur interne du moteur IA");
    }
}
