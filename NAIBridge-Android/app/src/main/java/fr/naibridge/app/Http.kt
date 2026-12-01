package fr.naibridge.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

class StopException : IOException("Arrêt demandé")

class HttpStatusException(val code: Int, message: String) : IOException(message)

/** Minimal HTTP helper (HttpURLConnection, no redirects unless asked, size limits). */
object Http {
    const val USER_AGENT = "NAIBridge/1.1 (Android prompt research)"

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
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.instanceFollowRedirects = followRedirects
            connection.connectTimeout = minOf(timeoutMs, 15_000)
            connection.readTimeout = timeoutMs
            connection.requestMethod = method
            connection.setRequestProperty("User-Agent", USER_AGENT)
            headers.forEach { (k, v) -> connection.setRequestProperty(k, v) }
            if (body != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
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

    suspend fun text(url: String, method: String = "GET", body: String? = null, headers: Map<String, String> = emptyMap(), timeoutMs: Int = 25_000): String =
        String(request(url, method, body, headers, timeoutMs = timeoutMs, followRedirects = true), Charsets.UTF_8)

    /** Streams a response line by line (Ollama /api/pull). */
    suspend fun lines(url: String, body: String, onLine: suspend (String) -> Unit) = withContext(Dispatchers.IO) {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 15_000
            connection.readTimeout = 0
            connection.requestMethod = "POST"
            connection.doOutput = true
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

    /** Streams a file to disk, following redirects (GitHub release assets). */
    suspend fun download(url: String, target: java.io.File, progress: suspend (Long, Long) -> Unit) = withContext(Dispatchers.IO) {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.instanceFollowRedirects = true
            connection.connectTimeout = 15_000
            connection.readTimeout = 60_000
            connection.setRequestProperty("User-Agent", USER_AGENT)
            if (connection.responseCode !in 200..299) throw HttpStatusException(connection.responseCode, "HTTP ${connection.responseCode}")
            val total = connection.contentLengthLong
            target.parentFile?.mkdirs()
            connection.inputStream.use { input ->
                target.outputStream().use { output ->
                    val buffer = ByteArray(65536)
                    var done = 0L
                    var last = 0L
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        done += read
                        if (done - last > 512 * 1024) { last = done; withContext(Dispatchers.Main) { progress(done, total) } }
                    }
                }
            }
        } finally {
            connection.disconnect()
        }
    }
}
