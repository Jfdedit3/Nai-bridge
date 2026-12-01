package fr.naibridge.app

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class HttpDownloadTest {
    @Test fun catalogSourcesPointAtHuggingFaceAndMirror() {
        val model = Catalog.local.first { it.id == Catalog.RECOMMENDED_LOCAL }
        assertEquals(3, model.sources.size)
        assertTrue(model.sources[0].startsWith("https://huggingface.co/bartowski/Dolphin3.0-Llama3.2-1B-GGUF/"))
        assertTrue(model.sources[0].endsWith("?download=true"))
        assertEquals(model.sources[1], model.sources[0].removeSuffix("?download=true"))
        assertTrue(model.sources[2].startsWith("https://hf-mirror.com/bartowski/Dolphin3.0-Llama3.2-1B-GGUF/"))
        Catalog.local.forEach { m -> assertEquals(3, m.sources.size) }
    }

    @Test fun followsCrossHostRedirectAndWritesFile() = withServers { a, b ->
        val payload = ByteArray(200_000) { (it % 251).toByte() }
        b.handle("/file.bin") { send(200, payload) }
        a.handle("/go") { redirect(302, "http://127.0.0.1:${b.port}/file.bin") }
        val part = File(dir, "out.part")
        runBlocking { Http.downloadResumable(listOf("http://127.0.0.1:${a.port}/go"), part, payload.size.toLong()) }
        assertTrue(part.exists())
        assertEquals(payload.toList(), part.readBytes().toList())
    }

    @Test fun resumesFromPartialFileWithRange() = withServers { a, _ ->
        val payload = ByteArray(80_000) { (it % 199).toByte() }
        a.handle("/model.gguf") { range(payload) }
        val part = File(dir, "model.gguf.part")
        part.writeBytes(payload.copyOfRange(0, 30_000))
        val reports = mutableListOf<DownloadProgress>()
        runBlocking { Http.downloadResumable(listOf("http://127.0.0.1:${a.port}/model.gguf"), part, payload.size.toLong()) { reports += it } }
        assertEquals(payload.toList(), part.readBytes().toList())
        assertTrue("progress should start at the resumed offset", reports.first().done >= 30_000)
        assertEquals(payload.size.toLong(), part.length())
    }

    @Test fun fallsBackToSecondUrlWhenFirstFails() = withServers { a, b ->
        val payload = "GGUF-fallback-ok".toByteArray()
        a.handle("/missing") { send(500, "boom".toByteArray()) }
        b.handle("/ok") { send(200, payload) }
        val part = File(dir, "fb.part")
        runBlocking {
            Http.downloadResumable(
                listOf("http://127.0.0.1:${a.port}/missing", "http://127.0.0.1:${b.port}/ok"),
                part,
                payload.size.toLong(),
            )
        }
        assertEquals(payload.toList(), part.readBytes().toList())
    }

    @Test fun reportsErrorWhenEveryUrlFails() = withServers { a, b ->
        a.handle("/a") { send(404, "no".toByteArray()) }
        b.handle("/b") { send(403, "nope".toByteArray()) }
        val part = File(dir, "none.part")
        try {
            runBlocking {
                Http.downloadResumable(
                    listOf("http://127.0.0.1:${a.port}/a", "http://127.0.0.1:${b.port}/b"),
                    part,
                    4,
                )
            }
            fail("should have thrown")
        } catch (e: Exception) {
            assertTrue(e.message!!.contains("source 1"))
            assertTrue(e.message!!.contains("source 2"))
        }
    }

    private val dir: File get() = File(System.getProperty("java.io.tmpdir"), "nai-http-tests").apply { mkdirs() }

    private fun withServers(test: (TinyServer, TinyServer) -> Unit) {
        TinyServer().use { a ->
            TinyServer().use { b ->
                test(a, b)
            }
        }
    }
}

/** Minimal HTTP/1.1 server so unit tests do not depend on jdk.httpserver (absent from the Android test classpath). */
private class TinyServer : AutoCloseable {
    private val socket = ServerSocket(0)
    private val routes = HashMap<String, (TinyExchange) -> Unit>()
    private val pool = Executors.newCachedThreadPool()
    val port: Int get() = socket.localPort

    init {
        thread(isDaemon = true, name = "tiny-http-$port") {
            try {
                while (!socket.isClosed) {
                    val client = try { socket.accept() } catch (_: Exception) { break }
                    pool.execute { serve(client) }
                }
            } catch (_: Exception) { }
        }
    }

    fun handle(path: String, body: TinyExchange.() -> Unit) {
        routes[path] = body
    }

    private fun serve(client: Socket) {
        client.soTimeout = 5_000
        try {
            val input = BufferedInputStream(client.getInputStream())
            val headerBytes = ByteArrayOutputStream()
            var last = 0
            while (true) {
                val b = input.read()
                if (b < 0) return
                headerBytes.write(b)
                if (last == '\n'.code && b == '\n'.code) break
                last = if (b == '\r'.code) last else b
            }
            val header = headerBytes.toString(StandardCharsets.US_ASCII.name())
            val requestLine = header.lineSequence().firstOrNull().orEmpty()
            val parts = requestLine.split(' ')
            val path = parts.getOrNull(1)?.substringBefore('?') ?: "/"
            val headers = HashMap<String, String>()
            header.lineSequence().drop(1).forEach { line ->
                val i = line.indexOf(':')
                if (i > 0) headers[line.substring(0, i).trim().lowercase()] = line.substring(i + 1).trim()
            }
            val exchange = TinyExchange(client.getOutputStream(), path, headers)
            val handler = routes[path]
            if (handler == null) exchange.send(404, "not found".toByteArray())
            else handler(exchange)
        } catch (_: Exception) {
        } finally {
            try { client.close() } catch (_: Exception) { }
        }
    }

    override fun close() {
        try { socket.close() } catch (_: Exception) { }
        pool.shutdownNow()
        pool.awaitTermination(1, TimeUnit.SECONDS)
    }
}

private class TinyExchange(
    private val output: OutputStream,
    val path: String,
    val headers: Map<String, String>,
) {
    fun header(name: String): String? = headers[name.lowercase()]

    fun send(code: Int, body: ByteArray, extra: Map<String, String> = emptyMap()) {
        val reason = when (code) {
            200 -> "OK"; 206 -> "Partial Content"; 302 -> "Found"; 403 -> "Forbidden"; 404 -> "Not Found"; 500 -> "Error"
            else -> "OK"
        }
        val text = StringBuilder()
        text.append("HTTP/1.1 $code $reason\r\n")
        text.append("Content-Type: application/octet-stream\r\n")
        text.append("Content-Length: ${body.size}\r\n")
        extra.forEach { (k, v) -> text.append("$k: $v\r\n") }
        text.append("Connection: close\r\n\r\n")
        output.write(text.toString().toByteArray(StandardCharsets.US_ASCII))
        output.write(body)
        output.flush()
    }

    fun redirect(code: Int, location: String) {
        val text = "HTTP/1.1 $code Found\r\nLocation: $location\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
        output.write(text.toByteArray(StandardCharsets.US_ASCII))
        output.flush()
    }

    fun range(payload: ByteArray) {
        val header = header("Range")
        if (header != null) {
            val start = Regex("bytes=(\\d+)-").find(header)!!.groupValues[1].toInt()
            val slice = payload.copyOfRange(start, payload.size)
            send(206, slice, mapOf("Content-Range" to "bytes $start-${payload.size - 1}/${payload.size}"))
        } else {
            send(200, payload)
        }
    }
}
