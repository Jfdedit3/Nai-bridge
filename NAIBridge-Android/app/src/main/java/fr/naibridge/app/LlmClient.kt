package fr.naibridge.app

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Runs prompts either on the phone (llama.cpp) or on an Ollama server. */
class LlmClient(private val context: Context, private val prefs: AppPrefs) {
    @OptIn(ExperimentalCoroutinesApi::class)
    private val engine = Dispatchers.IO.limitedParallelism(1)
    private var loadedPath: String? = null

    val ollamaUrl get() = prefs.ollamaUrl

    // ---------- Ollama (remote) ----------
    suspend fun ollamaTags(): Map<String, Long> {
        val base = ollamaUrl
        if (base.isBlank()) return emptyMap()
        val doc = JSONObject(withTimeout(8_000) { Http.text("$base/api/tags", timeoutMs = 8_000) })
        val installed = HashMap<String, Long>()
        val models = doc.optJSONArray("models") ?: JSONArray()
        for (i in 0 until models.length()) {
            val m = models.getJSONObject(i)
            if (m.has("name") && m.has("size")) installed[m.getString("name")] = m.getLong("size")
        }
        return installed
    }

    suspend fun ollamaPull(name: String, progress: (Int, String) -> Unit) {
        val layers = HashMap<String, Pair<Long, Long>>()
        var success = false
        Http.lines("$ollamaUrl/api/pull", JSONObject().put("model", name).put("stream", true).toString()) { line ->
            if (line.isBlank()) return@lines
            val root = JSONObject(line)
            if (root.has("error")) throw IllegalStateException(root.getString("error"))
            val message = root.optString("status")
            if (root.has("digest") && root.has("total")) {
                layers[root.getString("digest")] = root.getLong("total") to root.optLong("completed", 0)
                val all = layers.values.sumOf { it.first }
                val done = layers.values.sumOf { it.second }
                val pct = if (all > 0) (done * 100.0 / all).toInt().coerceIn(0, 100) else 0
                withContext(Dispatchers.Main) { progress(pct, String.format(java.util.Locale.FRANCE, "%s — %.2f/%.2f Go (couches connues)", message, done / 1e9, all / 1e9)) }
            } else withContext(Dispatchers.Main) { progress(-1, message) }
            if (message == "success") success = true
        }
        if (!success) throw IllegalStateException("Téléchargement non confirmé.")
    }

    // ---------- shared API (mirrors LocalGenerate / api/chat on Windows) ----------
    suspend fun generate(choice: ModelChoice, system: String, prompt: String, options: GenOptions, status: (String) -> Unit): Generation =
        when (choice) {
            is ModelChoice.Ollama -> withTimeout(8 * 60_000) {
                val body = JSONObject().put("model", choice.name).put("system", system).put("prompt", prompt).put("stream", false)
                    .put("options", ollamaOptions(options))
                val d = JSONObject(Http.text("$ollamaUrl/api/generate", "POST", body.toString(), timeoutMs = 8 * 60_000))
                Generation(d.optString("response").trim(), d.optString("done_reason", "inconnu"))
            }
            is ModelChoice.Local -> local(choice, listOf(ChatMessage("system", system), ChatMessage("user", prompt)), options, status)
        }

    suspend fun chat(choice: ModelChoice, messages: List<ChatMessage>, options: GenOptions, status: (String) -> Unit): Generation =
        when (choice) {
            is ModelChoice.Ollama -> withTimeout(8 * 60_000) {
                val array = JSONArray()
                messages.forEach { array.put(JSONObject().put("role", it.role).put("content", it.content)) }
                val body = JSONObject().put("model", choice.name).put("messages", array).put("stream", false).put("options", ollamaOptions(options))
                val d = JSONObject(Http.text("$ollamaUrl/api/chat", "POST", body.toString(), timeoutMs = 8 * 60_000))
                Generation(d.optJSONObject("message")?.optString("content")?.trim() ?: "", d.optString("done_reason", "inconnu"))
            }
            is ModelChoice.Local -> local(choice, messages, options, status)
        }

    private fun ollamaOptions(o: GenOptions) = JSONObject().put("num_ctx", o.context).put("num_predict", o.numPredict)
        .put("temperature", o.temperature.toDouble()).put("repeat_penalty", o.repeatPenalty.toDouble())
        .put("repeat_last_n", o.repeatLastN).put("top_p", o.topP.toDouble())

    // ---------- on-device (llama.cpp) ----------
    private suspend fun local(choice: ModelChoice.Local, messages: List<ChatMessage>, o: GenOptions, status: (String) -> Unit): Generation {
        val path = choice.path ?: throw IllegalStateException("Modèle absent du téléphone : téléchargez-le d'abord.")
        return withTimeout(8 * 60_000) {
            coroutineScope {
                val watcher = launch { try { awaitCancellation() } finally { LlamaNative.nativeCancel() } }
                try {
                    withContext(engine) {
                        LlamaNative.ensureInit(context.applicationInfo.nativeLibraryDir)
                        if (loadedPath != path) {
                            post(status, "Chargement de ${choice.name} en mémoire…")
                            loadedPath = null
                            if (!LlamaNative.nativeLoad(path)) throw IllegalStateException("Impossible de charger le modèle (fichier abîmé ou mémoire insuffisante).")
                            loadedPath = path
                        }
                        val result = LlamaNative.nativeGenerate(
                            messages.map { it.role }.toTypedArray(), messages.map { it.content }.toTypedArray(),
                            o.context, o.numPredict, o.temperature, o.topP, o.repeatPenalty, o.repeatLastN,
                        ) { generated, prompt ->
                            post(status, if (generated == 0) "Lecture du prompt… $prompt tokens" else "Rédaction… $generated tokens")
                        }
                        val reason = result[1]
                        if (reason.startsWith("error:")) throw IllegalStateException("llama.cpp : " + reason.removePrefix("error:"))
                        if (reason == "cancel") throw kotlinx.coroutines.CancellationException("Annulé")
                        Generation(result[0].trim(), reason)
                    }
                } finally {
                    watcher.cancel()
                }
            }
        }
    }

    private fun post(status: (String) -> Unit, text: String) {
        CoroutineScope(Dispatchers.Main).launch { status(text) }
    }

    fun unloadLocal() {
        CoroutineScope(engine).launch {
            if (loadedPath != null) { LlamaNative.nativeUnload(); loadedPath = null }
        }
    }

    fun modelsDir(): File = File(context.getExternalFilesDir(null) ?: context.filesDir, "models").apply { mkdirs() }
}
