using System.IO.Compression;
using System.Text;
using System.Text.Json.Nodes;

namespace NAIBridge.Linux;

internal static class PngMetadata
{
    internal static bool Active(JsonNode? v) => v switch
    {
        null => false,
        JsonArray a => a.Count > 0,
        JsonObject o => o.Count > 0,
        JsonValue j when j.TryGetValue<bool>(out var b) => b,
        JsonValue j when j.TryGetValue<double>(out var n) => n > 0,
        _ => !string.IsNullOrWhiteSpace(v.ToString())
    };

    internal static bool Edited(JsonNode? node)
    {
        if (node is not JsonObject o) return false;
        foreach (var (key, value) in o)
        {
            var k = key.ToLowerInvariant();
            if ((k.StartsWith("reference_") || k.StartsWith("director_reference_")
                || new[] { "img2img", "image2image", "inpaint", "infill", "outpaint", "vibe_transfer", "vibes" }.Contains(k)) && Active(value))
                return true;
            if (new[] { "request_type", "model_name" }.Contains(k)
                && new[] { "img2img", "image2image", "inpaint", "infill", "outpaint", "vibe" }.Any(s => (value?.ToString() ?? "").Contains(s, StringComparison.OrdinalIgnoreCase)))
                return true;
            if (value is JsonObject && Edited(value)) return true;
        }
        return false;
    }

    static byte[] Inflate(byte[] bytes, bool gzip)
    {
        using var source = new MemoryStream(bytes);
        using Stream decoder = gzip ? new GZipStream(source, CompressionMode.Decompress) : new ZLibStream(source, CompressionMode.Decompress);
        using var output = new MemoryStream();
        var buffer = new byte[8192];
        int read;
        while ((read = decoder.Read(buffer)) > 0)
        {
            if (output.Length + read > 2_000_000) throw new Exception("Métadonnées trop volumineuses");
            output.Write(buffer, 0, read);
        }
        return output.ToArray();
    }

    static JsonNode? Accept(JsonNode? node, bool allowModified) =>
        node is JsonObject o && PostPolicy.AcceptMetadata(
            o.ContainsKey("prompt") || o.ContainsKey("v4_prompt"), Edited(o), allowModified) ? node : null;

    static uint Big(byte[] bytes, int offset) => System.Buffers.Binary.BinaryPrimitives.ReadUInt32BigEndian(bytes.AsSpan(offset, 4));

    internal static JsonNode? Metadata(byte[] bytes, bool allowModified = false)
    {
        if (bytes.Length < 24 || !bytes.AsSpan(0, 8).SequenceEqual(new byte[] { 137, 80, 78, 71, 13, 10, 26, 10 })) return null;
        string software = "", comment = "";
        for (int p = 8; p + 12 <= bytes.Length;)
        {
            uint size = Big(bytes, p);
            if (size > bytes.Length - p - 12) return null;
            int length = (int)size;
            string kind = Encoding.ASCII.GetString(bytes, p + 4, 4);
            if (kind is "tEXt" or "zTXt")
            {
                var body = bytes.AsSpan(p + 8, length).ToArray();
                int z = Array.IndexOf(body, (byte)0);
                if (z >= 0)
                {
                    var key = Encoding.ASCII.GetString(body, 0, z);
                    byte[] text = kind == "zTXt" ? Inflate(body[(z + 2)..], false) : body[(z + 1)..];
                    string value = Encoding.UTF8.GetString(text);
                    if (key == "Software") software = value;
                    if (key == "Comment") comment = value;
                }
            }
            p += length + 12;
            if (kind == "IEND") break;
        }
        if (software == "NovelAI" && comment.Length > 0) return Accept(JsonNode.Parse(comment), allowModified);
        uint width = Big(bytes, 16), height = Big(bytes, 20);
        if (width > 12000 || height > 12000 || (ulong)width * height > 36_000_000) return null;
        if (!TryDecodeAlpha(bytes, (int)width, (int)height, out var alpha)) return null;
        var hidden = new List<byte>();
        int bit = 0;
        byte current = 0;
        int required = 19;
        for (int x = 0; x < width; x++)
        for (int y = 0; y < height; y++)
        {
            current = (byte)((current << 1) | (alpha[y * (int)width + x] & 1));
            if (++bit != 8) continue;
            hidden.Add(current);
            bit = 0;
            current = 0;
            if (hidden.Count == 15 && Encoding.ASCII.GetString(hidden.ToArray()) != "stealth_pngcomp") return null;
            if (hidden.Count == 19)
            {
                uint bits = Big(hidden.ToArray(), 15);
                if (bits % 8 != 0 || bits / 8 > 2_000_000) return null;
                required = 19 + (int)(bits / 8);
            }
            if (hidden.Count >= required)
            {
                var outer = JsonNode.Parse(Inflate(hidden.Skip(19).ToArray(), true));
                if (outer?["Software"]?.ToString() != "NovelAI") return null;
                var inner = outer["Comment"];
                return Accept(inner is JsonValue ? JsonNode.Parse(inner.ToString()) : inner?.DeepClone(), allowModified);
            }
        }
        return null;
    }

    static bool TryDecodeAlpha(byte[] bytes, int width, int height, out byte[] alpha)
    {
        alpha = Array.Empty<byte>();
        if (bytes.Length < 33) return false;
        byte bitDepth = bytes[24], colorType = bytes[25], compression = bytes[26], filter = bytes[27], interlace = bytes[28];
        if (bitDepth != 8 || compression != 0 || filter != 0 || interlace != 0) return false;
        int channels = colorType switch { 0 => 1, 2 => 3, 3 => 1, 4 => 2, 6 => 4, _ => 0 };
        if (channels == 0) return false;
        var idat = new MemoryStream();
        byte[]? palette = null;
        byte[]? trns = null;
        for (int p = 8; p + 12 <= bytes.Length;)
        {
            uint size = Big(bytes, p);
            if (size > bytes.Length - p - 12) return false;
            int length = (int)size;
            string kind = Encoding.ASCII.GetString(bytes, p + 4, 4);
            var body = bytes.AsSpan(p + 8, length);
            if (kind == "IDAT") idat.Write(body);
            else if (kind == "PLTE") palette = body.ToArray();
            else if (kind == "tRNS") trns = body.ToArray();
            p += length + 12;
            if (kind == "IEND") break;
        }
        byte[] raw;
        try { raw = Inflate(idat.ToArray(), false); }
        catch { return false; }
        int stride = width * channels;
        var pixels = new byte[height * stride];
        int src = 0;
        var prev = new byte[stride];
        var row = new byte[stride];
        for (int y = 0; y < height; y++)
        {
            if (src + 1 + stride > raw.Length) return false;
            byte f = raw[src++];
            Buffer.BlockCopy(raw, src, row, 0, stride);
            src += stride;
            Unfilter(f, row, prev, channels);
            Buffer.BlockCopy(row, 0, pixels, y * stride, stride);
            Buffer.BlockCopy(row, 0, prev, 0, stride);
        }
        alpha = new byte[width * height];
        for (int y = 0; y < height; y++)
        for (int x = 0; x < width; x++)
        {
            int i = y * stride + x * channels;
            alpha[y * width + x] = colorType switch
            {
                6 => pixels[i + 3],
                4 => pixels[i + 1],
                3 => PaletteAlpha(palette, trns, pixels[i]),
                _ => 255
            };
        }
        return true;
    }

    static byte PaletteAlpha(byte[]? palette, byte[]? trns, byte index)
    {
        if (trns is not null && index < trns.Length) return trns[index];
        return 255;
    }

    static void Unfilter(byte type, byte[] row, byte[] prev, int bpp)
    {
        for (int i = 0; i < row.Length; i++)
        {
            byte a = i >= bpp ? row[i - bpp] : (byte)0;
            byte b = prev[i];
            byte c = i >= bpp ? prev[i - bpp] : (byte)0;
            row[i] = type switch
            {
                0 => row[i],
                1 => (byte)(row[i] + a),
                2 => (byte)(row[i] + b),
                3 => (byte)(row[i] + ((a + b) / 2)),
                4 => (byte)(row[i] + Paeth(a, b, c)),
                _ => row[i]
            };
        }
    }

    static byte Paeth(byte a, byte b, byte c)
    {
        int p = a + b - c, pa = Math.Abs(p - a), pb = Math.Abs(p - b), pc = Math.Abs(p - c);
        if (pa <= pb && pa <= pc) return a;
        if (pb <= pc) return b;
        return c;
    }
}
