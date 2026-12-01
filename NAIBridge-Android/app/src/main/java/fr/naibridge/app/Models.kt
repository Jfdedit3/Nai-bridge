package fr.naibridge.app

/** GGUF models offered for on-device inference (llama.cpp). All are Q4_K_M quantizations, URLs verified on Hugging Face. */
data class LocalModel(
    val id: String,
    val label: String,
    val repo: String,
    val file: String,
    val bytes: Long,
    val sha256: String,
    val context: Int,
    val note: String,
) {
    val url get() = "https://huggingface.co/$repo/resolve/main/$file?download=true"
    val page get() = "https://huggingface.co/$repo"
    /** Primary Hugging Face URL, then the same path without ?download=true, then the hf-mirror.com entry. */
    val sources get() = listOf(
        url,
        "https://huggingface.co/$repo/resolve/main/$file",
        "https://hf-mirror.com/$repo/resolve/main/$file?download=true",
    )
}

/** Ollama models, same catalog as the Windows assistant (used with a remote Ollama server). */
data class OllamaModel(val name: String, val download: String, val context: Int)

object Catalog {
    val local = listOf(
        LocalModel("dolphin3-llama3.2-1b", "Dolphin 3.0 Llama 3.2 1B", "bartowski/Dolphin3.0-Llama3.2-1B-GGUF",
            "Dolphin3.0-Llama3.2-1B-Q4_K_M.gguf", 807_697_440L, "7ed39ee0638e18d3e47bf12e60e917c792ca5332606a72bd1882ab1f62a13a7a", 4096,
            "Le plus rapide, pour téléphones 4 Go de RAM"),
        LocalModel("dolphin3-qwen2.5-1.5b", "Dolphin 3.0 Qwen2.5 1.5B", "bartowski/Dolphin3.0-Qwen2.5-1.5B-GGUF",
            "Dolphin3.0-Qwen2.5-1.5B-Q4_K_M.gguf", 986_051_648L, "7caa630a60c8831a509e2663e1761355fa24bcf6ccc03e3cc767e5b5747a3be5", 4096,
            "Rapide, bon compromis"),
        LocalModel("dolphin2.9.4-gemma2-2b", "Dolphin 2.9.4 Gemma 2 2B", "bartowski/dolphin-2.9.4-gemma2-2b-GGUF",
            "dolphin-2.9.4-gemma2-2b-Q4_K_M.gguf", 1_708_586_240L, "eab9dd37a1fbeaa318cdee9243851f7dcc7504f80380ce3ad0e45d295d898a59", 4096,
            "6 Go de RAM conseillés"),
        LocalModel("dolphin2.6-phi2", "Dolphin 2.6 Phi-2 2.7B", "TheBloke/dolphin-2_6-phi-2-GGUF",
            "dolphin-2_6-phi-2.Q4_K_M.gguf", 1_789_240_608L, "556ed75d68896499ef73ea77dcb30af0e9d302088b34ca9d401872f60188d1e0", 2048,
            "Équivalent de dolphin-phi:2.7b (Windows), contexte court"),
        LocalModel("dolphin3-qwen2.5-3b", "Dolphin 3.0 Qwen2.5 3B", "bartowski/Dolphin3.0-Qwen2.5-3b-GGUF",
            "Dolphin3.0-Qwen2.5-3b-Q4_K_M.gguf", 1_929_906_144L, "0cb1908c5f444e1dc2c5b5619d62ac4957a22ad39cd42f2d0b48e2d8b1c358ab", 4096,
            "8 Go de RAM conseillés"),
        LocalModel("dolphin3-llama3.2-3b", "Dolphin 3.0 Llama 3.2 3B", "bartowski/Dolphin3.0-Llama3.2-3B-GGUF",
            "Dolphin3.0-Llama3.2-3B-Q4_K_M.gguf", 2_019_382_400L, "5d6d02eeefa1ab5dbf23f97afdf5c2c95ad3d946dc3b6e9ab72e6c1637d54177", 4096,
            "Le plus fiable sur téléphone, 8 Go de RAM conseillés"),
        LocalModel("llama3.2-3b-instruct", "Llama 3.2 3B Instruct", "bartowski/Llama-3.2-3B-Instruct-GGUF",
            "Llama-3.2-3B-Instruct-Q4_K_M.gguf", 2_019_377_696L, "6c1a2b41161032677be168d354123594c0e6e67d2b9227c84f296ad037c728ff", 4096,
            "Modèle Meta officiel (filtré)"),
        LocalModel("gemma2-2b-it", "Gemma 2 2B Instruct", "bartowski/gemma-2-2b-it-GGUF",
            "gemma-2-2b-it-Q4_K_M.gguf", 1_708_582_752L, "e0aee85060f168f0f2d8473d7ea41ce2f3230c1bc1374847505ea599288a7787", 4096,
            "Modèle Google officiel (filtré)"),
    )

    val ollama = listOf(
        OllamaModel("dolphin-phi:2.7b", "1,6 Go", 2048),
        OllamaModel("wizard-vicuna-uncensored:7b", "3,8 Go", 2048),
        OllamaModel("dolphin-mistral:7b", "4,1 Go", 4096),
        OllamaModel("dolphin-llama3:8b", "4,7 Go", 4096),
        OllamaModel("dolphin3:8b", "4,9 Go", 4096),
        OllamaModel("CognitiveComputations/dolphin-mistral-nemo:latest", "7 Go", 8192),
        OllamaModel("wizard-vicuna-uncensored:13b", "7,4 Go", 2048),
        OllamaModel("dolphin-mixtral:8x7b", "26 Go", 32768),
    )

    const val DEFAULT_LOCAL = "dolphin3-llama3.2-3b"
    /** Lightest on-device model, shown with a « Recommandé » badge in the catalog. */
    const val RECOMMENDED_LOCAL = "dolphin3-llama3.2-1b"
}

/** One entry of the assistant's model list. */
sealed class ModelChoice {
    abstract val key: String
    abstract val name: String
    abstract val context: Int
    abstract val installed: Boolean

    data class Local(val model: LocalModel, val path: String?, val custom: Boolean = false) : ModelChoice() {
        override val key get() = "local:" + model.id
        override val name get() = model.label
        override val context get() = model.context
        override val installed get() = path != null
        override fun toString() = "📱 " + model.label + " (" + gb(model.bytes) + ")"
    }

    data class Ollama(val model: OllamaModel, val bytes: Long?) : ModelChoice() {
        override val key get() = "ollama:" + model.name
        override val name get() = model.name
        override val context get() = model.context
        override val installed get() = bytes != null
        override fun toString() = "🖥 Ollama (PC) — " + model.name
    }

    companion object {
        fun gb(bytes: Long) = String.format(java.util.Locale.FRANCE, "%.2f Go", bytes / 1e9)
    }
}

data class ChatMessage(val role: String, val content: String)
data class Generation(val text: String, val reason: String)
data class GenOptions(val context: Int, val numPredict: Int, val temperature: Float, val topP: Float = 0.9f, val repeatPenalty: Float = 1.15f, val repeatLastN: Int = 128)
