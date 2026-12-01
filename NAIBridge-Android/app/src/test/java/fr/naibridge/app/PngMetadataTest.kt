package fr.naibridge.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.json.JSONObject
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import java.util.zip.GZIPOutputStream

class PngMetadataTest {
    private fun chunk(out: ByteArrayOutputStream, kind: String, body: ByteArray) {
        val len = body.size
        out.write(byteArrayOf((len ushr 24).toByte(), (len ushr 16).toByte(), (len ushr 8).toByte(), len.toByte()))
        val typed = kind.toByteArray(Charsets.US_ASCII) + body
        out.write(typed)
        val crc = CRC32().apply { update(typed) }.value.toInt()
        out.write(byteArrayOf((crc ushr 24).toByte(), (crc ushr 16).toByte(), (crc ushr 8).toByte(), crc.toByte()))
    }

    private fun png(vararg text: Pair<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(137.toByte(), 80, 78, 71, 13, 10, 26, 10))
        chunk(out, "IHDR", byteArrayOf(0, 0, 0, 8, 0, 0, 0, 8, 8, 6, 0, 0, 0))
        for ((k, v) in text) chunk(out, "tEXt", k.toByteArray() + byteArrayOf(0) + v.toByteArray(Charsets.UTF_8))
        chunk(out, "IEND", ByteArray(0))
        return out.toByteArray()
    }

    @Test fun readsNovelAiTextChunk() {
        val bytes = png("Software" to "NovelAI", "Comment" to "{\"prompt\":\"1girl\",\"steps\":28}")
        val meta = PngMetadata.metadata(bytes, false) { null }
        assertNotNull(meta)
        assertEquals("1girl", meta!!.getString("prompt"))
    }

    @Test fun refusesEditedImagesUnlessAllowed() {
        val comment = "{\"prompt\":\"1girl\",\"request_type\":\"Img2ImgRequest\"}"
        val bytes = png("Software" to "NovelAI", "Comment" to comment)
        assertNull(PngMetadata.metadata(bytes, false) { null })
        assertNotNull(PngMetadata.metadata(bytes, true) { null })
        assertTrue(PngMetadata.edited(JSONObject("{\"reference_image_multiple\":[\"x\"]}")))
        assertFalse(PngMetadata.edited(JSONObject("{\"reference_image_multiple\":[]}")))
    }

    @Test fun readsStealthAlphaPayload() {
        val json = "{\"Software\":\"NovelAI\",\"Comment\":\"{\\\"prompt\\\":\\\"stealth\\\"}\"}"
        val gz = ByteArrayOutputStream().also { GZIPOutputStream(it).use { z -> z.write(json.toByteArray()) } }.toByteArray()
        val bits = gz.size * 8
        val payload = "stealth_pngcomp".toByteArray() + byteArrayOf((bits ushr 24).toByte(), (bits ushr 16).toByte(), (bits ushr 8).toByte(), bits.toByte()) + gz
        val height = 64
        val width = payload.size * 8 / height + 1
        val alpha = IntArray(width * height) { 254 }
        var n = 0
        loop@ for (x in 0 until width) for (y in 0 until height) {
            if (n >= payload.size * 8) break@loop
            val bit = (payload[n / 8].toInt() shr (7 - n % 8)) and 1
            alpha[y * width + x] = 254 or bit
            n++
        }
        val source = object : PngMetadata.AlphaSource {
            override val width = width
            override val height = height
            override fun alpha(x: Int, y: Int) = alpha[y * width + x]
        }
        val meta = PngMetadata.stealth(source, false)
        assertNotNull(meta)
        assertEquals("stealth", meta!!.getString("prompt"))
    }
}
