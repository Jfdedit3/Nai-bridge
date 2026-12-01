package fr.naibridge.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

class StopException : IOException("Arrêt demandé")

class HttpStatusException(val code: Int, message: String) : IOException(message)

/** Bytes copied so far, expected total (0 if unknown), and instantaneous speed. */
data class DownloadProgress(val done: Long, val total: Long, val speedBps: Long) {
    fun percent(): Int = if (total > 0) (done * 100 / total).toInt().coerceIn(0, 100) else -1

    fun label(): String {
        val amount = if (total > 0) "${mb(done)} / ${mb(total)}" else mb(done)
        val speed = if (speedBps >= 1_000_000L)
            String.format(Locale.FRANCE, "%.1f Mo/s", speedBps / 1e6)
        else
            String.format(Locale.FRANCE, "%.0f Ko/s", (speedBps / 1000.0).coerceAtLeast(0.0))
        return "Téléchargement — $amount ($speed)"
    }

    companion object {
        fun mb(bytes: Long) = String.format(Locale.FRANCE, "%.1f Mo", bytes / 1e6)
    }
}

/** Minimal HTTP helper (HttpURLConnection, size limits, manual redirects). */
object Http {
    const val USER_AGENT = "NAIBridge/1.1 (Android; like wget) prompt research"
    private const val MAX_REDIRECTS = 8
    private const val STALL_MS = 30_000L

    suspend fun request(
        url: String,
        method: String = "GET",
        body: String? = null,
        headers: Map<String, String> = emptyMap(),
        limit: Int = 8_000_000,
        timeoutMs: Int = 25_000,
        followRedirects: Boolean = false,
        stopped: () -> Boolean = { false },
    ): ByteArray = withContext(Dispatchers.IO) {
        val connection = open(url, method, headers, followRedirects, timeoutMs, rangeStart = null)
        try {
            val code = connection.responseCode
            if (code !in 200..299) {
                val detail = try { connection.errorStream?.use { String(it.readBytes().take(300).toByteArray()) } } catch (_: Exception) { null }
                throw HttpStatusException(code, "HTTP $code" + (if (detail.isNullOrBlank()) "" else " : $detail"))
            }
            connection.inputStream.use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(65536)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    if (stopped()) throw StopException()
                    val read = input.read(buffer)
                    if (read < 0) break
                    if (output.size() + read > limit) throw IOException("Fichier trop volumineux")
                    output.write(buffer, 0, read)
                }
                output.toByteArray()
            }
        } finally {
            connection.disconnect()
        }
    }

    suspend fun text(url: String, method: String = "GET", body: String? = null, headers: Map<String, String> = emptyMap(), timeoutMs: Int = 25_000): String {
        if (body != null) return postText(url, body, headers, timeoutMs)
        return String(request(url, method, null, headers, timeoutMs = timeoutMs, followRedirects = true), Charsets.UTF_8)
    }

    private suspend fun postText(url: String, body: String, headers: Map<String, String>, timeoutMs: Int): String = withContext(Dispatchers.IO) {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.instanceFollowRedirects = true
            connection.connectTimeout = minOf(timeoutMs, 15_000)
            connection.readTimeout = timeoutMs
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.setRequestProperty("User-Agent", USER_AGENT)
            connection.setRequestProperty("Content-Type", "application/json")
            headers.forEach { (k, v) -> connection.setRequestProperty(k, v) }
            connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            if (code !in 200..299) {
                val detail = try { connection.errorStream?.use { String(it.readBytes().take(300).toByteArray()) } } catch (_: Exception) { null }
                throw HttpStatusException(code, "HTTP $code" + (if (detail.isNullOrBlank()) "" else " : $detail"))
            }
            String(connection.inputStream.readBytes(), Charsets.UTF_8)
        } finally {
            connection.disconnect()
        }
    }

    /** Streams a response line by line (Ollama /api/pull). */
    suspend fun lines(url: String, body: String, onLine: suspend (String) -> Unit) = withContext(Dispatchers.IO) {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 15_000
            connection.readTimeout = 0
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.setRequestProperty("User-Agent", USER_AGENT)
            connection.setRequestProperty("Content-Type", "application/json")
            connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            if (connection.responseCode !in 200..299) throw HttpStatusException(connection.responseCode, "HTTP ${connection.responseCode}")
            connection.inputStream.bufferedReader().use { reader ->
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val line = reader.readLine() ?: break
                    onLine(line)
                }
            }
        } finally {
            connection.disconnect()
        }
    }

    /** Streams a file to disk, following redirects (GitHub release assets, Hugging Face). */
    suspend fun download(url: String, target: File, progress: suspend (Long, Long) -> Unit) {
        val part = File(target.path + ".part")
        downloadResumable(listOf(url), part) { p ->
            withContext(Dispatchers.Main) { progress(p.done, p.total) }
        }
        rename(part, target)
    }

    /**
     * Downloads [part], following HTTPS redirects across hosts, resuming with HTTP Range
     * if [part] already has bytes, and trying each URL in [urls] until one succeeds.
     */
    suspend fun downloadResumable(
        urls: List<String>,
        part: File,
        expected: Long? = null,
        progress: suspend (DownloadProgress) -> Unit = {},
    ) = withContext(Dispatchers.IO) {
        if (urls.isEmpty()) throw IOException("Aucune adresse de téléchargement.")
        part.parentFile?.mkdirs()
        val errors = mutableListOf<String>()
        for ((index, url) in urls.withIndex()) {
            currentCoroutineContext().ensureActive()
            try {
                fetchOne(url, part, expected, progress)
                return@withContext
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                val label = e.message ?: e.javaClass.simpleName
                errors += "source ${index + 1} : $label"
            }
        }
        throw IOException("Téléchargement impossible. " + errors.joinToString(" · ") + " Vérifiez la connexion, puis réessayez.")
    }

    private suspend fun fetchOne(
        url: String,
        part: File,
        expected: Long?,
        progress: suspend (DownloadProgress) -> Unit,
    ) {
        if (expected != null && part.exists() && part.length() == expected) return
        if (expected != null && part.exists() && part.length() > expected) part.delete()
        val already = if (part.exists()) part.length() else 0L
        val connection = open(url, "GET", emptyMap(), followRedirects = true, timeoutMs = 60_000, rangeStart = if (already > 0) already else null)
        try {
            val code = connection.responseCode
            if (code !in 200..299) {
                val detail = try { connection.errorStream?.use { String(it.readBytes().take(200).toByteArray()) } } catch (_: Exception) { null }
                throw HttpStatusException(code, "HTTP $code" + (if (detail.isNullOrBlank()) "" else " : $detail"))
            }
            val start: Long
            val total: Long
            when (code) {
                206 -> {
                    start = already
                    total = parseTotal(connection.getHeaderField("Content-Range"), connection.contentLengthLong, already)
                }
                else -> {
                    if (already > 0) part.delete()
                    start = 0L
                    val length = connection.contentLengthLong
                    total = when {
                        length > 0 -> length
                        expected != null -> expected
                        else -> 0L
                    }
                }
            }
            if (expected != null && total > 0 && total != expected) {
                throw IOException("Taille inattendue : ${total} octets au lieu de $expected.")
            }
            RandomAccessFile(part, "rw").use { file ->
                file.seek(start)
                connection.inputStream.use { input ->
                    val buffer = ByteArray(64 * 1024)
                    var done = start
                    var lastReport = start
                    var windowStart = done
                    var windowAt = System.nanoTime()
                    var lastByteAt = System.currentTimeMillis()
                    progress(DownloadProgress(done, total, 0))
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val now = System.currentTimeMillis()
                        if (now - lastByteAt > STALL_MS) throw IOException("Aucune donnée reçue depuis 30 s.")
                        val read = input.read(buffer)
                        if (read < 0) break
                        file.write(buffer, 0, read)
                        done += read
                        lastByteAt = now
                        if (done - lastReport >= 256 * 1024 || (total > 0 && done >= total)) {
                            val elapsed = (System.nanoTime() - windowAt).coerceAtLeast(1L)
                            val speed = ((done - windowStart) * 1_000_000_000L) / elapsed
                            progress(DownloadProgress(done, total, speed))
                            lastReport = done
                            windowStart = done
                            windowAt = System.nanoTime()
                        }
                    }
                    file.fd.sync()
                }
            }
            if (expected != null && part.length() != expected) {
                throw IOException("Fichier incomplet (${part.length()} / $expected octets).")
            }
            progress(DownloadProgress(part.length(), if (total > 0) total else part.length(), 0))
        } finally {
            connection.disconnect()
        }
    }

    private fun parseTotal(contentRange: String?, contentLength: Long, already: Long): Long {
        val m = contentRange?.let { Regex("bytes \\d+-\\d+/(\\d+)").find(it) }
        if (m != null) return m.groupValues[1].toLong()
        return if (contentLength > 0) already + contentLength else 0L
    }

    /**
     * Opens [url], optionally following 301/302/303/307/308 across hosts (HTTPS to HTTPS).
     * Range is re-applied after every hop so a resumed download still works behind a CDN redirect.
     */
    fun open(
        url: String,
        method: String = "GET",
        headers: Map<String, String> = emptyMap(),
        followRedirects: Boolean = true,
        timeoutMs: Int = 25_000,
        rangeStart: Long? = null,
    ): HttpURLConnection {
        var current = url
        repeat(MAX_REDIRECTS + 1) { hop ->
            val connection = URL(current).openConnection() as HttpURLConnection
            connection.instanceFollowRedirects = false
            connection.connectTimeout = minOf(timeoutMs, 15_000)
            connection.readTimeout = timeoutMs
            connection.requestMethod = method
            connection.setRequestProperty("User-Agent", USER_AGENT)
            connection.setRequestProperty("Accept", "*/*")
            headers.forEach { (k, v) -> connection.setRequestProperty(k, v) }
            if (rangeStart != null && rangeStart > 0) connection.setRequestProperty("Range", "bytes=$rangeStart-")
            val code = try {
                connection.responseCode
            } catch (e: Exception) {
                connection.disconnect()
                throw e
            }
            val redirect = followRedirects && hop < MAX_REDIRECTS && code in REDIRECTS
            if (!redirect) return connection
            val location = connection.getHeaderField("Location")
            connection.disconnect()
            if (location.isNullOrBlank()) throw IOException("Redirection HTTP $code sans adresse.")
            current = URL(URL(current), location).toString()
        }
        throw IOException("Trop de redirections pour $url")
    }

    fun rename(from: File, to: File) {
        to.parentFile?.mkdirs()
        if (from.renameTo(to)) return
        from.copyTo(to, overwrite = true)
        from.delete()
        if (!to.exists()) throw IOException("Impossible d'enregistrer ${to.name}.")
    }

    private val REDIRECTS = setOf(301, 302, 303, 307, 308)
}
