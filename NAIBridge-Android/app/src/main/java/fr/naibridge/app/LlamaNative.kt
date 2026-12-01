package fr.naibridge.app

/** JNI bridge to llama.cpp. Only call this from the :llm process (LlmService). */
object LlamaNative {
    fun interface ProgressListener {
        /** generated = tokens produced so far, promptTokens = prompt tokens processed. */
        fun onProgress(generated: Int, promptTokens: Int)
    }

    @Volatile private var initialized = false

    @Synchronized
    fun ensureInit(nativeLibDir: String, crashLogPath: String) {
        if (initialized) return
        try {
            loadOptional("c++_shared")
            loadOptional("ggml-base")
            loadOptional("ggml")
            loadOptional("llama")
            loadOptional("llama-common")
            System.loadLibrary("nai_llama")
            nativeInit(nativeLibDir, crashLogPath)
            initialized = true
            try { CrashLog.append("llama.cpp prêt. ${nativeSystemInfo()}") } catch (_: Throwable) {}
        } catch (t: Throwable) {
            CrashLog.append("Échec du chargement des bibliothèques natives (dossier $nativeLibDir)", t)
            throw IllegalStateException(
                "Impossible de charger le moteur IA sur ce téléphone : ${t.message ?: t.javaClass.simpleName}",
                t,
            )
        }
    }

    private fun loadOptional(name: String) {
        try {
            System.loadLibrary(name)
        } catch (t: UnsatisfiedLinkError) {
            CrashLog.append("Bibliothèque optionnelle non chargée : $name (${t.message})")
        }
    }

    external fun nativeInit(nativeLibDir: String, crashLogPath: String)
    external fun nativeSystemInfo(): String
    external fun nativeLoad(path: String): Boolean
    external fun nativeUnload()
    external fun nativeCancel()
    external fun nativeGenerate(
        roles: Array<String>, contents: Array<String>, nCtx: Int, nPredict: Int,
        temperature: Float, topP: Float, repeatPenalty: Float, repeatLastN: Int,
        listener: ProgressListener?,
    ): Array<String>
}
