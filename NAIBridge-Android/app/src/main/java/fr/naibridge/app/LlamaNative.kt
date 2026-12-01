package fr.naibridge.app

/** JNI bridge to llama.cpp (see src/main/cpp/nai_llama.cpp). */
object LlamaNative {
    fun interface ProgressListener {
        /** generated = tokens produced so far, promptTokens = prompt tokens processed. */
        fun onProgress(generated: Int, promptTokens: Int)
    }

    @Volatile private var initialized = false

    @Synchronized
    fun ensureInit(nativeLibDir: String) {
        if (initialized) return
        System.loadLibrary("nai_llama")
        nativeInit(nativeLibDir)
        initialized = true
    }

    external fun nativeInit(nativeLibDir: String)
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
