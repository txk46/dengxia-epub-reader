package app.dengxia.core.epub

import java.io.InputStream

/** 只读文件头取得图片宽高，不解码。返回 宽<<32|高，失败返回 0。 */
object ImageSize {
    fun read(input: InputStream): Long = try { input.buffered(16384).use { parse(it) } } catch (e: Exception) { 0L }

    private fun pack(w: Int, h: Int): Long = if (w <= 0 || h <= 0) 0 else (w.toLong() shl 32) or h.toLong()

    private fun parse(s: InputStream): Long {
        val h = ByteArray(32)
        var n = 0
        while (n < h.size) { val r = s.read(h, n, h.size - n); if (r < 0) break; n += r }
        if (n < 16) return 0
        fun u8(i: Int) = h[i].toInt() and 0xFF
        fun be16(i: Int) = (u8(i) shl 8) or u8(i + 1)
        fun be32(i: Int) = (be16(i) shl 16) or be16(i + 2)
        fun le16(i: Int) = (u8(i + 1) shl 8) or u8(i)
        fun le32(i: Int) = (le16(i + 2) shl 16) or le16(i)
        if (u8(0) == 0x89 && u8(1) == 0x50) return pack(be32(16), be32(20))                       // PNG
        if (u8(0) == 0x47 && u8(1) == 0x49) return pack(le16(6), le16(8))                         // GIF
        if (u8(0) == 0x42 && u8(1) == 0x4D) return pack(le32(18), Math.abs(le32(22)))             // BMP
        if (u8(0) == 0x52 && u8(8) == 0x57) {                                                     // WebP
            return when (String(h, 12, 4, Charsets.US_ASCII)) {
                "VP8 " -> pack(le16(26) and 0x3FFF, le16(28) and 0x3FFF)
                "VP8L" -> { val b = le32(21); pack((b and 0x3FFF) + 1, ((b ushr 14) and 0x3FFF) + 1) }
                "VP8X" -> pack((u8(24) or (u8(25) shl 8) or (u8(26) shl 16)) + 1, (u8(27) or (u8(28) shl 8) or (u8(29) shl 16)) + 1)
                else -> 0
            }
        }
        if (u8(0) == 0xFF && u8(1) == 0xD8) return jpeg(java.io.SequenceInputStream(h.inputStream(), s))
        val head = String(h, 0, n, Charsets.ISO_8859_1).trimStart('\u00EF', '\u00BB', '\u00BF', ' ', '\n', '\r')
        if (head.startsWith("<")) {
            val rest = ByteArray(4096); var m = 0
            while (m < rest.size) { val r = s.read(rest, m, rest.size - m); if (r < 0) break; m += r }
            return svg(String(h, 0, n, Charsets.UTF_8) + String(rest, 0, m, Charsets.UTF_8))
        }
        return 0
    }

    private fun jpeg(s: InputStream): Long {
        fun b(): Int { val r = s.read(); if (r < 0) throw java.io.EOFException(); return r }
        fun skip(k: Int) { var left = k; while (left > 0) { val r = s.skip(left.toLong()).toInt(); if (r <= 0) { b(); left-- } else left -= r } }
        b(); b()
        while (true) {
            var m = b()
            while (m != 0xFF) m = b()
            while (m == 0xFF) m = b()
            if (m == 0xD8 || m == 0x01 || m in 0xD0..0xD7) continue
            if (m == 0xD9 || m == 0xDA) return 0
            val len = (b() shl 8) or b()
            if (m in 0xC0..0xCF && m != 0xC4 && m != 0xC8 && m != 0xCC) { b(); val hh = (b() shl 8) or b(); val ww = (b() shl 8) or b(); return pack(ww, hh) }
            skip(len - 2)
        }
    }

    private fun svg(t: String): Long {
        val tag = Regex("<(?:svg:)?svg[^>]*>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)).find(t)?.value ?: return 0
        fun a(n: String) = Regex("\\b$n\\s*=\\s*[\"']([^\"']+)", RegexOption.IGNORE_CASE).find(tag)?.groupValues?.get(1)
        val w = a("width")?.removeSuffix("px")?.toFloatOrNull(); val h = a("height")?.removeSuffix("px")?.toFloatOrNull()
        if (w != null && h != null) return pack(w.toInt(), h.toInt())
        val vb = a("viewBox")?.trim()?.split(Regex("[\\s,]+"))?.mapNotNull { it.toFloatOrNull() }
        return if (vb != null && vb.size == 4) pack(vb[2].toInt(), vb[3].toInt()) else 0
    }
}
