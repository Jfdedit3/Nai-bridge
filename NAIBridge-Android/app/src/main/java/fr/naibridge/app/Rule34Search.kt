package fr.naibridge.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URI
import java.net.URLEncoder

/** Port of Bridge.Search / Fetch (Windows): collects 50 originals with verified NovelAI metadata. */
class Rule34Search(private val imagesDir: File) {
    private class Token { @Volatile var stopped = false }
    @Volatile private var current: Token? = null

    /** Same as Bridge.Stop on Windows: the running search returns what it already validated. */
    fun stop() { current?.stopped = true }

    data class Result(val items: JSONArray, val cursor: Int, val exhausted: Boolean)

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    private suspend fun fetch(url: String, limit: Int, token: Token): ByteArray {
        val uri = URI(url)
        val host = uri.host ?: ""
        if (uri.scheme != "https" || !(host == "rule34.xxx" || host.endsWith(".rule34.xxx"))) throw IllegalStateException("Hôte refusé")
        return Http.request(url, limit = limit, timeoutMs = 45_000, stopped = { token.stopped })
    }

    private fun decodeAlpha(bytes: ByteArray): PngMetadata.AlphaSource? {
        val options = BitmapFactory.Options().apply {
            inPremultiplied = false
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return null
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        bitmap.recycle()
        return object : PngMetadata.AlphaSource {
            override val width = w
            override val height = h
            override fun alpha(x: Int, y: Int) = pixels[y * w + x] ushr 24
        }
    }

    suspend fun search(cursorStart: Int, medium: String?, userId: String, apiKey: String, progress: (Int) -> Unit): Result {
        if (userId.isBlank() || apiKey.isBlank()) throw IllegalStateException("Identifiants Rule34 manquants : ouvrez Réglages et saisissez votre User ID et votre clé API.")
        imagesDir.mkdirs()
        current?.stopped = true
        val token = Token()
        current = token
        var cursor = cursorStart
        val tags = PostPolicy.searchTags(medium)
        val items = JSONArray()
        var exhausted = false
        try {
            while (items.length() < 50) {
                currentCoroutineContext().ensureActive()
                if (token.stopped) break
                val url = "https://api.rule34.xxx/index.php?page=dapi&s=post&q=index&json=1&limit=50&pid=" + cursor / 50 +
                    "&tags=" + enc(tags) + "&user_id=" + enc(userId) + "&api_key=" + enc(apiKey)
                val raw = String(fetch(url, 4_000_000, token), Charsets.UTF_8).trim()
                val posts = if (raw.isEmpty()) JSONArray() else (org.json.JSONTokener(raw).nextValue() as? JSONArray
                    ?: throw IllegalStateException("Réponse Rule34 inattendue (identifiants refusés ?) : " + raw.take(160)))
                val offset = cursor % 50
                if (offset >= posts.length()) { exhausted = true; break }
                for (i in offset until posts.length()) {
                    currentCoroutineContext().ensureActive()
                    if (token.stopped) throw StopException()
                    cursor++
                    try {
                        val post = posts.getJSONObject(i)
                        val id = post.opt("id")?.toString() ?: ""
                        if (id.isEmpty() || !id.all { it in '0'..'9' }) continue
                        val bytes = fetch(post.getString("file_url"), 40_000_000, token)
                        val allowModified = PostPolicy.allowModified(post.opt("owner") as? String)
                        val meta = withContext(Dispatchers.Default) { PngMetadata.metadata(bytes, allowModified, ::decodeAlpha) } ?: continue
                        File(imagesDir, "$id.png").writeBytes(bytes)
                        items.put(JSONObject()
                            .put("id", id)
                            .put("preview", post.optString("preview_url").ifEmpty { post.getString("file_url") })
                            .put("meta", meta)
                            .put("modifiedException", allowModified && PngMetadata.edited(meta)))
                        progress(items.length())
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: StopException) {
                        throw e
                    } catch (_: Exception) { /* Ignore incompatible originals and transient candidate failures. */ }
                    catch (_: OutOfMemoryError) { /* Very large originals are skipped on phones. */ }
                    if (items.length() == 50) break
                }
                if (posts.length() < 50) { exhausted = true; break }
            }
        } catch (_: StopException) { }
        return Result(items, cursor, exhausted)
    }

    fun cached(id: String): File {
        if (id.isEmpty() || !id.all { it in '0'..'9' }) throw IllegalStateException("Identifiant invalide")
        val file = File(imagesDir, "$id.png")
        if (!file.exists()) throw IllegalStateException("Image absente du cache")
        return file
    }
}
