package app.dengxia.reader.data

import app.dengxia.reader.App

/** 汉字拼音首字母，用于在电视上只按几个字母就能搜书、搜正文。 */
object Pinyin {
    private val tab: ByteArray by lazy { App.ctx.assets.open("pinyin.bin").use { it.readBytes() } }
    private const val A = 0x4DBF - 0x3400 + 1
    private const val N = A + (0x9FFF - 0x4E00 + 1)
    private val multi: HashMap<Char, Char> by lazy {
        val m = HashMap<Char, Char>(); var i = N
        while (i + 2 < tab.size) { m[(((tab[i].toInt() and 255) shl 8) or (tab[i + 1].toInt() and 255)).toChar()] = ('a'.code - 1 + tab[i + 2]).toChar(); i += 3 }
        m
    }

    /** 首字母小写；不是汉字返回 \u0000。 */
    fun initial(c: Char): Char {
        val x = c.code
        val k = if (x in 0x4E00..0x9FFF) A + x - 0x4E00 else if (x in 0x3400..0x4DBF) x - 0x3400 else return '\u0000'
        val v = tab[k].toInt(); return if (v == 0) '\u0000' else ('a'.code - 1 + v).toChar()
    }

    /** 按键 q（小写字母、数字或汉字）能否对上字符 c,多音字任一读音都算。 */
    fun match(c: Char, q: Char): Boolean {
        if (c == q) return true
        val x = c.code
        if (x < 0x3400) return c.lowercaseChar() == q || c.isDigit() && c == q
        return initial(c) == q || multi[c] == q
    }

    /** 标题转成首字母串，如「百年孤独」→ bngd。 */
    fun key(s: String): String {
        val sb = StringBuilder()
        for (c in s) { val i = initial(c); if (i != '\u0000') sb.append(i) else if (c.isLetterOrDigit()) sb.append(c.lowercaseChar()) }
        return sb.toString()
    }

    /** 在文字里找 q:连续匹配，跳过夹在中间的标点和空白。返回命中的终点，没命中返回 -1。 */
    fun matchAt(t: CharSequence, from: Int, q: String): Int {
        var i = from; var k = 0
        while (k < q.length) {
            if (i >= t.length) return -1
            val c = t[i]
            if (match(c, q[k])) { i++; k++; continue }
            if (k > 0 && !c.isLetterOrDigit()) { i++; if (i - from > q.length * 3 + 4) return -1; continue }
            return -1
        }
        return i
    }
    fun contains(t: CharSequence, q: String): Boolean { for (i in t.indices) if (matchAt(t, i, q) > 0) return true; return false }
}
