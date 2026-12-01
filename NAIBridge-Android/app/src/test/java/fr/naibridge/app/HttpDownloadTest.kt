package fr.naibridge.app

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.net.InetSocketAddress
import java.util.concurrent.Executors

class HttpDownloadTest {
    @Test fun catalogSourcesPointAtHuggingFaceAndMirror() {
        val model = Catalog.local.first { it.id == Catalog.RECOMMENDED_LOCAL }
        assertEquals(3, model.sources.size)
        assertTrue(model.sources[0].startsWith("https://huggingface.co/bartowski/Dolphin3.0-Llama3.2-1B-GGUF/"))
        assertTrue(model.sources[0].endsWith("?download=true"))
        assertEquals(model.sources[1], model.sources[0].removeSuffix("?download=true"))
        assertTrue(model.sources[2].startsWith("https://hf-mirror.com/bartowski/Dolphin3.0-Llama3.2-1B-GGUF/"))
        Catalog.local.forEach { m ->
            assertEquals(m.bytes, m.bytes)
            assertEquals(3, m.sources.size)
        }
    }

    @Test fun followsCrossHostRedirectAndWritesFile() = withServers { a, b ->
        val payload = ByteArray(200_000) { (it % 251).toByte() }
        b.handler("/file.bin") { send(200, payload) }
        a.handler("/go") { redirect(302, "http://127.0.0.1:${b.port}/file.bin") }
        val part = File(dir, "out.part")
        runBlocking { Http.downloadResumable(listOf("http://127.0.0.1:${a.port}/go"), part, payload.size.toLong()) }
        assertTrue(part.exists())
        assertEquals(payload.toList(), part.readBytes().toList())
    }

    @Test fun resumesFromPartialFileWithRange() = withServers { a, _ ->
        val payload = ByteArray(80_000) { (it % 199).toByte() }
        a.handler("/model.gguf") { range(payload) }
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
        a.handler("/missing") { send(500, "boom".toByteArray()) }
        b.handler("/ok") { send(200, payload) }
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
        a.handler("/a") { send(404, "no".toByteArray()) }
        b.handler("/b") { send(403, "nope".toByteArray()) }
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

    private fun withServers(test: (Server, Server) -> Unit) {
        Server().use { a ->
            Server().use { b ->
                test(a, b)
            }
        }
    }

    private class Server : AutoCloseable {
        private val http = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            executor = Executors.newCachedThreadPool()
            start()
        }
        val port: Int get() = http.address.port
        fun handler(path: String, body: com.sun.net.httpserver.HttpExchange.() -> Unit) {
            http.createContext(path) { ex ->
                try { ex.body() } catch (_: Exception) { ex.close() }
            }
        }
        override fun close() {
            http.stop(0)
            (http.executor as? java.util.concurrent.ExecutorService)?.shutdownNow()
        }
    }
}

private fun com.sun.net.httpserver.HttpExchange.send(code: Int, body: ByteArray, headers: Map<String, String> = emptyMap()) {
    headers.forEach { (k, v) -> responseHeaders.add(k, v) }
    responseHeaders.add("Content-Type", "application/octet-stream")
    sendResponseHeaders(code, body.size.toLong())
    responseBody.use { it.write(body) }
}

private fun com.sun.net.httpserver.HttpExchange.redirect(code: Int, location: String) {
    responseHeaders.add("Location", location)
    sendResponseHeaders(code, -1)
    close()
}

private fun com.sun.net.httpserver.HttpExchange.range(payload: ByteArray) {
    val header = requestHeaders.getFirst("Range")
    if (header != null) {
        val start = Regex("bytes=(\\d+)-").find(header)!!.groupValues[1].toInt()
        val slice = payload.copyOfRange(start, payload.size)
        responseHeaders.add("Content-Range", "bytes $start-${payload.size - 1}/${payload.size}")
        send(206, slice)
    } else {
        send(200, payload)
    }
}
