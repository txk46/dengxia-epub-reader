package app.dengxia.reader.reader

import app.dengxia.core.epub.EpubBook
import app.dengxia.core.html.Section
import app.dengxia.core.layout.*
import app.dengxia.reader.data.Prefs
import java.nio.ByteBuffer

/** 书中的位置：第几个内容文件、文件内第几个字。与字号、字体无关。 */
class Pos(@JvmField val spine: Int, @JvmField val offset: Int) {
    override fun equals(other: Any?) = other is Pos && other.spine == spine && other.offset == offset
    override fun hashCode() = spine * 31 + offset
}

/** 屏幕版面：版心大小与位置（实际像素）。 */
class Geo(val w: Int, val h: Int, val double: Boolean, val cfg: LayoutConfig, val colX: FloatArray, val top: Float, val fonts: Triple<String, String, Boolean>) {
    /** 排版结果的身份，换了任何影响分页的设置都会变。 */
    val key = "3|$w|$h|$double|${cfg.hashCode()}|${cfg.width}|${cfg.height}|$fonts"
    val u = h / 1080f

    companion object {
        private val OUTER = intArrayOf(64, 100, 144, 196)
        private val GUTTER = intArrayOf(84, 112, 144, 184)
        private val SINGLE = intArrayOf(110, 220, 330, 440)

        /** 按当前设置计算版面。 */
        fun of(w: Int, h: Int): Geo {
            val u = h / 1080f; val W = w / u
            val fs = Prefs.size.toFloat(); val m = Prefs.margin.coerceIn(0, 3)
            val double = Prefs.double && W > 1300
            val top = 80f; val bottom = if (Prefs.footer == 0 && !Prefs.clock) 80f else 100f
            val height = 1080f - top - bottom
            val avail = if (double) (W - 2 * OUTER[m] - GUTTER[m]) / 2 else W - 2 * SINGLE[m]
            val col = Math.floor((avail / fs).toDouble()).toFloat().coerceAtLeast(6f) * fs        // 宽度取整数个字，行尾才齐
            val xs = if (double) floatArrayOf((W - 2 * col - GUTTER[m]) / 2, (W + GUTTER[m]) / 2) else floatArrayOf((W - col) / 2)
            // 微调行距，让整页文字正好填满版心
            val lh = fs * Prefs.line; val n = Math.floor(((height - fs) / lh).toDouble()).toInt() + 1
            val line = if (n >= 4) (height - fs) / (n - 1) / fs else Prefs.line
            val book = Prefs.cjkFont == "book"; val cjk = if (book) "sans" else Prefs.cjkFont
            val latin = when (Prefs.latinFont) { "auto" -> if (cjk == "serif" || cjk == "kai") "literata" else cjk; "same" -> cjk; else -> Prefs.latinFont }
            val cfg = LayoutConfig(col * u, height * u, fs * u, line, Prefs.gap, Prefs.indent, Prefs.justify, true, Prefs.publisher, book || Prefs.publisher, Prefs.weight)
            return Geo(w, h, double, cfg, FloatArray(xs.size) { xs[it] * u }, top * u, Triple(cjk, latin, book || Prefs.publisher))
        }
    }
}

/** 一个排版单元：一章，或超长章节里的一段。 */
class PageUnit(@JvmField val spine: Int, @JvmField val chunk: Int, @JvmField val chunks: Int, @JvmField val section: Section, @JvmField val pages: List<Page>, double: Boolean) {
    /** 每个展开页的第一页。整页图片独占一屏。 */
    @JvmField val first: IntArray
    init {
        val f = ArrayList<Int>(); var i = 0
        while (i < pages.size) { f.add(i); i += if (double && !pages[i].single && i + 1 < pages.size && !pages[i + 1].single) 2 else 1 }
        first = f.toIntArray()
    }
    fun spreadAt(offset: Int): Int {
        val pg = Layouter.pageOf(pages, offset); var lo = 0; var hi = first.size - 1
        while (lo < hi) { val m = (lo + hi + 1) ushr 1; if (first[m] <= pg) lo = m else hi = m - 1 }
        return maxOf(0, lo)
    }
}

/** 一屏内容：单页，或左右两页。 */
class Spread(@JvmField val unit: PageUnit, @JvmField val i: Int) {
    val a get() = unit.first[i]
    val b get() = if (i + 1 < unit.first.size) unit.first[i + 1] else unit.pages.size
    val pages: List<Page> get() = unit.pages.subList(a, b)
    val start get() = unit.pages[a].start
    val end get() = unit.pages[b - 1].end
    val pos get() = Pos(unit.spine, start)
    fun same(o: Spread) = o.unit.spine == unit.spine && o.start == start
}

/** 全书页数统计结果。 */
class Counts(val units: Array<IntArray>, val tocPage: IntArray) {
    private val base = IntArray(units.size + 1)
    init { for (i in units.indices) base[i + 1] = base[i] + units[i].sum() }
    val total get() = base[units.size]
    fun pageOf(s: Spread): Int { var n = base[s.unit.spine]; val u = units[s.unit.spine]; for (k in 0 until minOf(s.unit.chunk, u.size)) n += u[k]; return n + s.a + 1 }

    /** 第 n 页在哪个文件、哪一段、段内第几页。 */
    fun locate(n: Int): Triple<Int, Int, Int> {
        var x = (n - 1).coerceIn(0, maxOf(0, total - 1)); var i = 0
        while (i < units.size - 1 && base[i + 1] <= x) i++
        x -= base[i]; var k = 0; val u = units[i]
        while (k < u.size - 1 && x >= u[k]) { x -= u[k]; k++ }
        return Triple(i, k, x)
    }

    fun toBytes(): ByteArray {
        val b = ByteBuffer.allocate(4 * (2 + units.size + units.sumOf { it.size } + tocPage.size))
        b.putInt(units.size); for (u in units) { b.putInt(u.size); for (x in u) b.putInt(x) }
        b.putInt(tocPage.size); for (x in tocPage) b.putInt(x)
        return b.array()
    }
    companion object {
        fun from(a: ByteArray): Counts? = try { val b = ByteBuffer.wrap(a); Counts(Array(b.int) { IntArray(b.int) { b.int } }, IntArray(b.int) { b.int }) } catch (e: Exception) { null }
    }
}

/** 用各章文件大小估算全书进度，不必等页数统计完。 */
class Weights(book: EpubBook) {
    private val at = DoubleArray(book.spine.size + 1)
    init { for (i in book.spine.indices) at[i + 1] = at[i] + (if (book.spine[i].linear) book.spine[i].size.toDouble() else 1.0) }
    private val sum get() = at[at.size - 1]
    fun percent(spine: Int, offset: Int, length: Int): Float = ((at[spine] + (at[spine + 1] - at[spine]) * (if (length > 0) offset.toDouble() / length else 0.0)) / sum).toFloat().coerceIn(0f, 1f)
    /** 进度对应的章节和章内比例。 */
    fun locate(p: Float): Pair<Int, Float> {
        val x = p.coerceIn(0f, 1f) * sum; var i = 0
        while (i < at.size - 2 && at[i + 1] <= x) i++
        return i to ((x - at[i]) / (at[i + 1] - at[i])).toFloat().coerceIn(0f, 1f)
    }
}
