package app.dengxia.core.html

/** 标签属性。数量很少,用数组线性查找比哈希表省内存。 */
class Attrs {
    private var names = arrayOfNulls<String>(8)
    private var values = arrayOfNulls<String>(8)
    var size = 0
        private set

    fun clear() { size = 0 }

    fun add(name: String, value: String) {
        for (i in 0 until size) if (names[i] == name) return
        if (size == names.size) {
            names = names.copyOf(size * 2); values = values.copyOf(size * 2)
        }
        names[size] = name; values[size] = value; size++
    }

    operator fun get(name: String): String? {
        for (i in 0 until size) if (names[i] == name) return values[i]
        return null
    }

    fun nameAt(i: Int): String = names[i]!!
    fun valueAt(i: Int): String = values[i]!!

    /** 普通 href 或带任意前缀的 xlink:href。 */
    fun href(): String? {
        get("href")?.let { return it }
        for (i in 0 until size) if (names[i]!!.endsWith(":href")) return values[i]
        return null
    }

    fun copy(): Attrs { val a = Attrs(); for (i in 0 until size) a.add(names[i]!!, values[i]!!); return a }
}

interface MarkupHandler {
    /** [attrs] 会被复用,需要留存时请 copy()。 */
    fun onStart(name: String, attrs: Attrs, selfClosing: Boolean)
    fun onEnd(name: String)
    /** 一段文字可能分多次送达;[decoded] 内已没有实体。 */
    fun onText(src: CharSequence, start: Int, end: Int)
}

/**
 * 容错的 HTML / XHTML / XML 流式分词器。
 * 不建 DOM,边读边回调,所以几百万字符的单个文件也只占一份源文本的内存。
 */
class HtmlTokenizer(private val src: String, private val handler: MarkupHandler) {
    private val n = src.length
    private val attrs = Attrs()

    /**
     * 从左往右找同一个标记,记住上次找到的位置。后面没有了就不再找,
     * 否则每段文字都要一路扫到文末,几十万字的单章会慢上几十倍。
     */
    private inner class Ahead(private val mark: String) {
        private var at = -2
        fun from(i: Int): Int { if (at != -1 && at < i) at = src.indexOf(mark, i); return at }
    }
    private val amps = Ahead("&"); private val commentEnds = Ahead("-->"); private val cdataEnds = Ahead("]]>")

    fun run() {
        var i = 0
        while (i < n) {
            val lt = src.indexOf('<', i)
            if (lt < 0) { text(i, n); return }
            if (lt > i) text(i, lt)
            i = markup(lt)
        }
    }

    private fun markup(lt: Int): Int {
        if (lt + 1 >= n) { handler.onText(src, lt, n); return n }
        val c = src[lt + 1]
        return when {
            c == '!' -> declaration(lt)
            c == '?' -> {
                val gt = src.indexOf('>', lt + 2)
                if (gt < 0) n else if (src.startsWith("?>", gt + 1)) gt + 3 else gt + 1
            }
            c == '/' -> endTag(lt)
            isNameStart(c) -> startTag(lt)
            else -> { handler.onText(src, lt, lt + 1); lt + 1 }
        }
    }

    private fun declaration(lt: Int): Int {
        if (src.startsWith("<!--", lt)) {
            val end = commentEnds.from(lt + 4)
            if (end >= 0) return end + 3
            val gt = src.indexOf('>', lt)
            return if (gt < 0) n else gt + 1
        }
        if (src.startsWith("<![CDATA[", lt)) {
            val end = cdataEnds.from(lt + 9)
            val stop = if (end < 0) n else end
            if (stop > lt + 9) handler.onText(src, lt + 9, stop)
            return if (end < 0) n else end + 3
        }
        // DOCTYPE 可能带内部子集 [ ... ]
        var j = lt + 2; var depth = 0
        while (j < n) {
            when (src[j]) {
                '[' -> depth++
                ']' -> depth--
                '>' -> if (depth <= 0) return j + 1
            }
            j++
        }
        val gt = src.indexOf('>', lt)
        return if (gt < 0) n else gt + 1
    }

    private fun endTag(lt: Int): Int {
        var j = lt + 2
        val s = j
        while (j < n && src[j] != '>' && !src[j].isWhitespace() && src[j] != '<') j++
        val name = localName(s, j)
        while (j < n && src[j] != '>' && src[j] != '<') j++
        if (name.isNotEmpty()) handler.onEnd(name)
        return if (j < n && src[j] == '>') j + 1 else j
    }

    private fun startTag(lt: Int): Int {
        var j = lt + 1
        while (j < n && isNameChar(src[j])) j++
        val name = localName(lt + 1, j)
        attrs.clear()
        var selfClose = false
        while (j < n) {
            val c = src[j]
            if (c == '>') { j++; break }
            if (c == '<') break                     // 标签没闭合就遇到下一个标签
            if (c == '/') { selfClose = j + 1 < n && src[j + 1] == '>'; j++; continue }
            if (c.isWhitespace()) { j++; continue }
            val ns = j
            while (j < n && src[j] != '=' && src[j] != '>' && src[j] != '/' && src[j] != '<' && !src[j].isWhitespace()) j++
            if (j == ns) { j++; continue }
            val an = lower(ns, j)
            var k = j
            while (k < n && src[k].isWhitespace()) k++
            if (k < n && src[k] == '=') {
                k++
                while (k < n && src[k].isWhitespace()) k++
                if (k < n && (src[k] == '"' || src[k] == '\'')) {
                    val e = src.indexOf(src[k], k + 1)
                    val stop = if (e < 0) n else e
                    attrs.add(an, decode(src, k + 1, stop))
                    j = if (e < 0) n else e + 1
                } else {
                    val vs = k
                    while (k < n && src[k] != '>' && !src[k].isWhitespace()) k++
                    var ve = k
                    if (ve > vs && src[ve - 1] == '/' && k < n && src[k] == '>') { ve--; selfClose = true }
                    attrs.add(an, decode(src, vs, ve)); j = k
                }
            } else attrs.add(an, "")
        }
        handler.onStart(name, attrs, selfClose)
        if (!selfClose && (name == "style" || name == "script")) return rawText(name, j)
        return j
    }

    /** style / script 的内容不解析标签。 */
    private fun rawText(name: String, from: Int): Int {
        var e = from
        while (true) {
            e = src.indexOf("</", e)
            if (e < 0) { e = n; break }
            if (src.regionMatches(e + 2, name, 0, name.length, ignoreCase = true)) break
            e += 2
        }
        if (name == "style" && e > from) handler.onText(src, from, e)
        handler.onEnd(name)
        if (e >= n) return n
        val gt = src.indexOf('>', e)
        return if (gt < 0) n else gt + 1
    }

    private fun text(from: Int, to: Int) {
        var i = from
        while (i < to) {
            val amp = amps.from(i)
            if (amp < 0 || amp >= to) { handler.onText(src, i, to); return }
            if (amp > i) handler.onText(src, i, amp)
            val semi = entityEnd(src, amp, to)
            if (semi < 0) { handler.onText(src, amp, amp + 1); i = amp + 1 } else {
                val s = entity(src, amp, semi)
                if (s == null) { handler.onText(src, amp, amp + 1); i = amp + 1 } else {
                    handler.onText(s, 0, s.length); i = semi + 1
                }
            }
        }
    }

    private fun localName(s: Int, e: Int): String {
        var st = s
        for (k in s until e) if (src[k] == ':') {
            val p = src.substring(s, k).lowercase()
            if (p in KNOWN_PREFIX || (p.startsWith("ns") && p.length <= 4)) st = k + 1
            break
        }
        return lower(st, e)
    }

    private fun lower(s: Int, e: Int): String {
        var up = false
        for (k in s until e) if (src[k] in 'A'..'Z') { up = true; break }
        val r = src.substring(s, e)
        return (if (up) r.lowercase() else r).intern0()
    }

    private val pool = HashMap<String, String>()
    private fun String.intern0(): String = pool.getOrPut(this) { this }

    companion object {
        private val KNOWN_PREFIX = setOf("svg", "xhtml", "html", "h", "opf", "ncx", "dc", "ocf", "odc", "container", "xhtm")

        private fun isNameStart(c: Char) = c in 'a'..'z' || c in 'A'..'Z' || c == '_' || c.code > 0xBF
        private fun isNameChar(c: Char) = !(c.isWhitespace() || c == '>' || c == '/' || c == '<' || c == '=' || c == '"' || c == '\'')

        private fun entityEnd(s: CharSequence, amp: Int, to: Int): Int {
            var k = amp + 1
            val lim = minOf(to, amp + 12)
            while (k < lim) {
                val c = s[k]
                if (c == ';') return if (k > amp + 1) k else -1
                if (!(c.isLetterOrDigit() || c == '#')) return -1
                k++
            }
            return -1
        }

        private fun entity(s: CharSequence, amp: Int, semi: Int): String? {
            if (s[amp + 1] == '#') {
                val hex = semi > amp + 2 && (s[amp + 2] == 'x' || s[amp + 2] == 'X')
                val num = s.subSequence(amp + (if (hex) 3 else 2), semi).toString()
                var cp = num.toIntOrNull(if (hex) 16 else 10) ?: return null
                if (cp in 0x80..0x9F) cp = WIN1252[cp - 0x80].code
                if (cp == 0 || cp in 0xD800..0xDFFF || cp > 0x10FFFF) return "\uFFFD"
                return String(Character.toChars(cp))
            }
            return Entities.lookup(s.subSequence(amp + 1, semi).toString())?.toString()
        }

        private const val WIN1252 =
            "\u20AC\u0081\u201A\u0192\u201E\u2026\u2020\u2021\u02C6\u2030\u0160\u2039\u0152\u008D\u017D\u008F" +
                "\u0090\u2018\u2019\u201C\u201D\u2022\u2013\u2014\u02DC\u2122\u0161\u203A\u0153\u009D\u017E\u0178"

        /** 解码一段文字里的实体。 */
        fun decode(s: CharSequence, from: Int, to: Int): String {
            var has = false
            for (k in from until to) if (s[k] == '&') { has = true; break }
            if (!has) return s.subSequence(from, to).toString()
            val sb = StringBuilder(to - from)
            var i = from
            while (i < to) {
                val c = s[i]
                if (c == '&') {
                    val semi = entityEnd(s, i, to)
                    val r = if (semi > 0) entity(s, i, semi) else null
                    if (r != null) { sb.append(r); i = semi + 1; continue }
                }
                sb.append(c); i++
            }
            return sb.toString()
        }
    }
}

/** 把字节按正确编码转成文字:BOM、XML 声明、meta charset,最后退回 UTF-8 / GB18030。 */
object TextDecoder {
    fun decode(b: ByteArray): String {
        if (b.size >= 3 && b[0] == 0xEF.toByte() && b[1] == 0xBB.toByte() && b[2] == 0xBF.toByte()) return String(b, 3, b.size - 3, Charsets.UTF_8)
        if (b.size >= 2 && b[0] == 0xFF.toByte() && b[1] == 0xFE.toByte()) return String(b, 2, b.size - 2, Charsets.UTF_16LE)
        if (b.size >= 2 && b[0] == 0xFE.toByte() && b[1] == 0xFF.toByte()) return String(b, 2, b.size - 2, Charsets.UTF_16BE)
        if (b.size >= 4 && b[0] == 0x3C.toByte() && b[1] == 0.toByte()) return String(b, Charsets.UTF_16LE)
        if (isUtf8(b)) return String(b, Charsets.UTF_8)
        val head = String(b, 0, minOf(b.size, 1024), Charsets.ISO_8859_1)
        val m = Regex("(?:encoding|charset)\\s*=\\s*[\"']?([\\w-]+)", RegexOption.IGNORE_CASE).find(head)?.groupValues?.get(1)
        val cs = m?.let { name ->
            val fix = if (name.equals("gb2312", true) || name.equals("gbk", true)) "GB18030" else name
            runCatching { charset(fix) }.getOrNull()
        }
        if (cs != null && cs != Charsets.UTF_8) return String(b, cs)
        // 声明为 UTF-8 但有少量坏字节:坏得不多就仍按 UTF-8
        val s = String(b, Charsets.UTF_8)
        var bad = 0
        for (c in s) if (c == '\uFFFD') bad++
        return if (bad * 200 < s.length) s else String(b, runCatching { charset("GB18030") }.getOrDefault(Charsets.ISO_8859_1))
    }

    private fun isUtf8(b: ByteArray): Boolean {
        var i = 0
        while (i < b.size) {
            val c = b[i].toInt() and 0xFF
            val len = when { c < 0x80 -> 1; c in 0xC2..0xDF -> 2; c in 0xE0..0xEF -> 3; c in 0xF0..0xF4 -> 4; else -> return false }
            if (i + len > b.size) return false
            for (k in 1 until len) if ((b[i + k].toInt() and 0xC0) != 0x80) return false
            i += len
        }
        return true
    }
}
