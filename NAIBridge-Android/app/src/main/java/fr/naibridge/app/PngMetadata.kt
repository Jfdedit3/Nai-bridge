package fr.naibridge.app

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.zip.GZIPInputStream
import java.util.zip.InflaterInputStream

/**
 * NovelAI metadata reader, ported from Bridge.Metadata (Windows):
 * PNG tEXt/zTXt "Comment" chunks, then the "stealth_pngcomp" alpha-channel payload.
 */
object PngMetadata {
    /** Pixel access for the stealth payload: column-major order, alpha LSB. */
    interface AlphaSource {
        val width: Int
        val height: Int
        fun alpha(x: Int, y: Int): Int
    }

    private val PNG = byteArrayOf(137.toByte(), 80, 78, 71, 13, 10, 26, 10)
    private val EDIT_KEYS = setOf("img2img", "image2image", "inpaint", "infill", "outpaint", "vibe_transfer", "vibes")
    private val EDIT_MARKERS = listOf("img2img", "image2image", "inpaint", "infill", "outpaint", "vibe")

    private fun active(v: Any?): Boolean = when (v) {
        null, JSONObject.NULL -> false
        is JSONArray -> v.length() > 0
        is JSONObject -> v.length() > 0
        is Boolean -> v
        is Number -> v.toDouble() > 0
        else -> v.toString().isNotBlank()
    }

    fun edited(node: Any?): Boolean {
        if (node !is JSONObject) return false
        for (key in node.keys()) {
            val value = node.opt(key)
            val k = key.lowercase()
            if ((k.startsWith("reference_") || k.startsWith("director_reference_") || k in EDIT_KEYS) && active(value)) return true
            if ((k == "request_type" || k == "model_name") && EDIT_MARKERS.any { (value?.toString() ?: "").contains(it, ignoreCase = true) }) return true
            if (value is JSONObject && edited(value)) return true
        }
        return false
    }

    private fun accept(node: Any?, allowModified: Boolean): JSONObject? =
        if (node is JSONObject && PostPolicy.acceptMetadata(node.has("prompt") || node.has("v4_prompt"), edited(node), allowModified)) node else null

    private fun inflate(bytes: ByteArray, gzip: Boolean): ByteArray {
        val source: InputStream = if (gzip) GZIPInputStream(ByteArrayInputStream(bytes)) else InflaterInputStream(ByteArrayInputStream(bytes))
        source.use { input ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                if (output.size() + read > 2_000_000) throw IllegalStateException("Métadonnées trop volumineuses")
                output.write(buffer, 0, read)
            }
            return output.toByteArray()
        }
    }

    fun big(bytes: ByteArray, offset: Int): Long =
        ((bytes[offset].toLong() and 0xff) shl 24) or ((bytes[offset + 1].toLong() and 0xff) shl 16) or
            ((bytes[offset + 2].toLong() and 0xff) shl 8) or (bytes[offset + 3].toLong() and 0xff)

    private fun parse(text: String): Any? = JSONTokener(text).nextValue()

    fun isPng(bytes: ByteArray) = bytes.size >= 24 && bytes.copyOfRange(0, 8).contentEquals(PNG)

    /** Text chunk pass. Returns (software, comment). */
    fun textChunks(bytes: ByteArray): Pair<String, String>? {
        if (!isPng(bytes)) return null
        var software = ""
        var comment = ""
        var p = 8
        while (p + 12 <= bytes.size) {
            val size = big(bytes, p)
            if (size > bytes.size - p - 12) return null
            val length = size.toInt()
            val kind = String(bytes, p + 4, 4, Charsets.US_ASCII)
            if (kind == "tEXt" || kind == "zTXt") {
                val body = bytes.copyOfRange(p + 8, p + 8 + length)
                val z = body.indexOf(0.toByte())
                if (z >= 0) {
                    val key = String(body, 0, z, Charsets.US_ASCII)
                    val text = if (kind == "zTXt") inflate(body.copyOfRange(minOf(z + 2, body.size), body.size), false)
                    else body.copyOfRange(z + 1, body.size)
                    val value = String(text, Charsets.UTF_8)
                    if (key == "Software") software = value
                    if (key == "Comment") comment = value
                }
            }
            p += length + 12
            if (kind == "IEND") break
        }
        return software to comment
    }

    /** Image dimensions accepted for the stealth pass (same limits as Windows). */
    fun stealthAllowed(bytes: ByteArray): Boolean {
        val w = big(bytes, 16)
        val h = big(bytes, 20)
        return w in 1..12000 && h in 1..12000 && w * h <= 36_000_000
    }

    fun metadata(bytes: ByteArray, allowModified: Boolean, decode: (ByteArray) -> AlphaSource?): JSONObject? {
        val (software, comment) = textChunks(bytes) ?: return null
        if (software == "NovelAI" && comment.isNotEmpty()) return accept(parse(comment), allowModified)
        if (!stealthAllowed(bytes)) return null
        val image = decode(bytes) ?: return null
        return stealth(image, allowModified)
    }

    fun stealth(image: AlphaSource, allowModified: Boolean): JSONObject? {
        val hidden = ByteArrayOutputStream()
        var bit = 0
        var current = 0
        var required = 19
        var header: ByteArray? = null
        for (x in 0 until image.width) for (y in 0 until image.height) {
            current = ((current shl 1) or (image.alpha(x, y) and 1)) and 0xff
            if (++bit != 8) continue
            hidden.write(current)
            bit = 0
            current = 0
            val count = hidden.size()
            if (count == 15 && String(hidden.toByteArray(), Charsets.US_ASCII) != "stealth_pngcomp") return null
            if (count == 19) {
                header = hidden.toByteArray()
                val bits = big(header, 15)
                if (bits % 8 != 0L || bits / 8 > 2_000_000) return null
                required = 19 + (bits / 8).toInt()
            }
            if (count >= required) {
                val all = hidden.toByteArray()
                val outer = parse(String(inflate(all.copyOfRange(19, all.size), true), Charsets.UTF_8)) as? JSONObject ?: return null
                if (outer.optString("Software") != "NovelAI") return null
                val inner = outer.opt("Comment")
                return accept(if (inner is String) parse(inner) else inner, allowModified)
            }
        }
        return null
    }
}
