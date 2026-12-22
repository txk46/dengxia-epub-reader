package app.dengxia.core.layout

import app.dengxia.core.html.*

/** 一次测量或绘制所用的字体。同样的规格只建一个实例,测量端可按实例缓存。 */
class FontSpec(
    @JvmField val cjk: Boolean, @JvmField val family: String?, @JvmField val weight: Int, @JvmField val italic: Boolean,
    @JvmField val mono: Boolean, @JvmField val size: Float,
) { @JvmField var tag: Any? = null }

interface TextMeasurer {
    /** 逐 char 的宽度写入 [out],从 [at] 开始。代理对的宽度记在前一个 char 上。 */
    fun measure(text: CharArray, start: Int, end: Int, font: FontSpec, out: FloatArray, at: Int)
    /** 标点墨迹左侧的空白(像素)。 */
    fun leftBlank(c: Char, font: FontSpec): Float
    /** 标点墨迹右侧的空白(像素)。 */
    fun rightBlank(c: Char, font: FontSpec): Float
}

data class LayoutConfig(
    val width: Float, val height: Float,
    val fontSize: Float,
    val lineHeight: Float = 1.75f,
    val paraGap: Float = 0.35f,          // 段间距,em
    val indent: Int = INDENT_AUTO,
    val justify: Boolean = true,
    val hyphenate: Boolean = true,
    val publisher: Boolean = false,      // 保留原书样式
    val embeddedFonts: Boolean = false,
    val weight: Int = 400,
    val monoLatin: Boolean = false,
) {
    companion object { const val INDENT_AUTO = 0; const val INDENT_TWO = 1; const val INDENT_NONE = 2 }
}

/** 全书正文的共同特征,用来把"这本书的正常正文"归一到用户选择的字号与版式。 */
class BookMetrics(
    @JvmField val bodySize: Float = 1f, @JvmField val bodyIndent: Float = 0f,
    @JvmField val insetL: Float = 0f, @JvmField val insetR: Float = 0f, @JvmField val cjk: Boolean = true,
) {
    companion object {
        fun of(sections: List<Section>, lang: String): BookMetrics {
            val size = HashMap<Float, Int>(); val ind = HashMap<Float, Int>(); val li = HashMap<Float, Int>(); val ri = HashMap<Float, Int>()
            var cjk = 0; var latin = 0
            for (s in sections) s.forEachPara { p ->
                if (!p.blank) {
                    val n = p.text.size
                    var k = 0; while (k < n) { val c = p.text[k]; if (Cjk.isCjk(c)) cjk++ else if (c.isLetter()) latin++; k += 3 }
                    if (p.heading == 0 && p.align != Align.CENTER && p.align != Align.RIGHT) {
                        for (r in p.runStyle.indices) { val e = if (r + 1 < p.runAt.size) p.runAt[r + 1] else n; size.merge(p.runStyle[r].size, e - p.runAt[r], Int::plus) }
                        ind.merge(Math.round(p.indent / p.mainSize * 4) / 4f, n, Int::plus)
                        var l = 0f; var rr = 0f; var b = p.box; var list = false
                        while (b != null) { val st = b.style; l += st.ml + st.pl + st.bl + st.mlPct * 22f; rr += st.mr + st.pr + st.br + st.mrPct * 22f; list = list || st.list || st.quote; b = b.parent }
                        if (!list) { li.merge(Math.round(l * 4) / 4f, n, Int::plus); ri.merge(Math.round(rr * 4) / 4f, n, Int::plus) }
                    }
                }
            }
            fun top(m: Map<Float, Int>, d: Float) = m.maxByOrNull { it.value }?.key ?: d
            val isCjk = if (cjk + latin == 0) lang.startsWith("zh") || lang.startsWith("ja") else cjk * 4 > latin
            return BookMetrics(top(size, 1f).coerceIn(0.3f, 3f), top(ind, 0f), top(li, 0f), top(ri, 0f), isCjk)
        }
    }
}

/** 排好的一行文字。chunk 是一次绘制的最小单位,同一 chunk 内样式和字体一致。 */
class TextLine(
    @JvmField val para: ParaBlock, @JvmField val start: Int, @JvmField val end: Int,
    @JvmField val x: Float, @JvmField val right: Float, @JvmField val top: Float, @JvmField val bottom: Float, @JvmField val baseline: Float,
    @JvmField val chunkAt: IntArray, @JvmField val chunkX: FloatArray,
    @JvmField val hyphen: Boolean, @JvmField val marker: String?, @JvmField val markerX: Float,
    @JvmField val scale: Float,
) {
    /** 章节内偏移。 */
    val from get() = para.start + start
    val to get() = para.start + end
    fun shifted(dx: Float, dy: Float) = TextLine(para, start, end, x + dx, right + dx, top + dy, bottom + dy, baseline + dy, chunkAt, FloatArray(chunkX.size) { chunkX[it] + dx }, hyphen, marker, markerX + dx, scale)
}

class PageImage(@JvmField val img: ImageRef, @JvmField val offset: Int, @JvmField val x: Float, @JvmField val y: Float, @JvmField val w: Float, @JvmField val h: Float, @JvmField val link: Link?) {
    fun shifted(dx: Float, dy: Float) = PageImage(img, offset, x + dx, y + dy, w, h, link)
}

class PageRect(@JvmField val x: Float, @JvmField val y: Float, @JvmField val w: Float, @JvmField val h: Float, @JvmField val kind: Int, @JvmField val color: Int, @JvmField val depth: Int) {
    fun shifted(dx: Float, dy: Float) = PageRect(x + dx, y + dy, w, h, kind, color, depth)
    companion object { const val FILL = 0; const val LINE = 1; const val RULE = 2 }
}

class Page(
    @JvmField val lines: List<TextLine>, @JvmField val images: List<PageImage>, @JvmField val rects: List<PageRect>,
    @JvmField val start: Int, @JvmField val end: Int, @JvmField val single: Boolean,
) { val empty get() = lines.isEmpty() && images.isEmpty() }
