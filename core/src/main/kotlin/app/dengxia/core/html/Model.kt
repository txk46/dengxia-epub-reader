package app.dengxia.core.html

/** 文字样式。不可变,并在构建时去重,大量文字段共享同一实例。 */
data class TextStyle(
    @JvmField val size: Float = 1f,              // 相对根字号的倍数
    @JvmField val weight: Int = 400,
    @JvmField val italic: Boolean = false,
    @JvmField val color: Int = 0,                // 0 = 默认墨色
    @JvmField val bg: Int = 0,
    @JvmField val family: String? = null,
    @JvmField val mono: Boolean = false,
    @JvmField val underline: Boolean = false,
    @JvmField val strike: Boolean = false,
    @JvmField val shift: Int = 0,                // 1 上标 2 下标
    @JvmField val letterSpacing: Float = 0f,     // em
    @JvmField val transform: Int = 0,            // 1 大写 2 小写 3 首字母大写
    @JvmField val smallCaps: Boolean = false,
    @JvmField val inLink: Boolean = false,
)

object Align { const val START = 0; const val LEFT = 1; const val RIGHT = 2; const val CENTER = 3; const val JUSTIFY = 4 }

/** 块容器的盒样式。em 值相对根字号;Pct 为父容器宽度的比例。 */
data class BoxStyle(
    @JvmField val mt: Float = 0f, @JvmField val mr: Float = 0f, @JvmField val mb: Float = 0f, @JvmField val ml: Float = 0f,
    @JvmField val mrPct: Float = 0f, @JvmField val mlPct: Float = 0f,
    @JvmField val pt: Float = 0f, @JvmField val pr: Float = 0f, @JvmField val pb: Float = 0f, @JvmField val pl: Float = 0f,
    @JvmField val bt: Float = 0f, @JvmField val br: Float = 0f, @JvmField val bb: Float = 0f, @JvmField val bl: Float = 0f,
    @JvmField val bColor: Int = 0,
    @JvmField val bg: Int = 0,
    @JvmField val widthPct: Float = 0f, @JvmField val widthEm: Float = 0f,
    @JvmField val quote: Boolean = false, @JvmField val list: Boolean = false,
    @JvmField val avoidBreak: Boolean = false,
) {
    val decorated get() = bg != 0 || bt > 0 || br > 0 || bb > 0 || bl > 0
}

class Box(@JvmField val parent: Box?, @JvmField val style: BoxStyle) { @JvmField val depth: Int = (parent?.depth ?: 0) + 1 }

class Link(@JvmField val start: Int, @JvmField val end: Int, @JvmField val href: String, @JvmField val note: Boolean, @JvmField val inlineNote: String? = null)
class InlineImage(@JvmField val at: Int, @JvmField val img: ImageRef)
class Ruby(@JvmField val start: Int, @JvmField val end: Int, @JvmField val text: String)

/** 图片引用与 CSS 尺寸。w/h 是原始像素;em、pct 为样式指定值(0 = 未指定)。 */
class ImageRef(
    @JvmField val src: String, @JvmField val w: Int, @JvmField val h: Int,
    @JvmField val wEm: Float, @JvmField val wPct: Float, @JvmField val hEm: Float, @JvmField val hPct: Float,
    @JvmField val maxWEm: Float, @JvmField val maxWPct: Float, @JvmField val alt: String?, @JvmField val fullPage: Boolean,
)

/** [start, end) 是章节内的字符偏移,与排版设置无关,所以进度、书签、划线换字号后仍然准确。 */
sealed class Block(@JvmField val box: Box?, @JvmField val start: Int, @JvmField val end: Int) {
    @JvmField var breakBefore = false
    @JvmField var marker: String? = null
}

class ParaBlock(
    box: Box?, start: Int,
    @JvmField val text: CharArray,
    @JvmField val runAt: IntArray, @JvmField val runStyle: Array<TextStyle>,
    @JvmField val align: Int, @JvmField val indent: Float, @JvmField val indentSet: Boolean,
    @JvmField val lineHeight: Float, @JvmField val pre: Boolean, @JvmField val heading: Int, @JvmField val blank: Boolean,
    @JvmField val links: List<Link>, @JvmField val images: List<InlineImage>, @JvmField val rubies: List<Ruby>,
    @JvmField val baseSize: Float,
) : Block(box, start, start + text.size) {
    /** 每个字的语境:0 中日韩,1 西文。标点按左右邻居判断。首次排版时计算。 */
    @JvmField var script: ByteArray? = null

    fun runIndex(i: Int): Int {
        var lo = 0; var hi = runAt.size - 1
        while (lo < hi) { val m = (lo + hi + 1) ushr 1; if (runAt[m] <= i) lo = m else hi = m - 1 }
        return lo
    }
    fun styleAt(i: Int) = runStyle[runIndex(i)]
    fun imageAt(i: Int): InlineImage? { for (m in images) if (m.at == i) return m; return null }
    /** 正文主字号:占字数最多的字号。 */
    val mainSize: Float by lazy(LazyThreadSafetyMode.NONE) {
        if (runStyle.size == 1) runStyle[0].size else {
            val acc = HashMap<Float, Int>()
            for (k in runStyle.indices) { val e = if (k + 1 < runAt.size) runAt[k + 1] else text.size; if (runStyle[k].shift == 0) acc.merge(runStyle[k].size, e - runAt[k], Int::plus) }
            acc.maxByOrNull { it.value }?.key ?: baseSize
        }
    }
    override fun toString() = String(text)
}

class ImageBlock(box: Box?, start: Int, @JvmField val img: ImageRef, @JvmField val align: Int, @JvmField val link: Link?) : Block(box, start, start + 1)
class RuleBlock(box: Box?, start: Int, @JvmField val visible: Boolean, @JvmField val widthPct: Float) : Block(box, start, start + 1)

class Cell(@JvmField val blocks: List<Block>, @JvmField val colspan: Int, @JvmField val rowspan: Int, @JvmField val header: Boolean, @JvmField val bg: Int, @JvmField val middle: Boolean)
class Row(@JvmField val cells: List<Cell>, @JvmField val header: Boolean)
class TableBlock(box: Box?, start: Int, end: Int, @JvmField val rows: List<Row>, @JvmField val bordered: Boolean, @JvmField val lined: Boolean) : Block(box, start, end)

/** 锚点。block 级元素记录起止范围,行内锚点 end = -1。 */
class Anchor(@JvmField val start: Int, @JvmField var end: Int)

class Section(
    @JvmField val blocks: List<Block>, @JvmField val anchors: Map<String, Anchor>, @JvmField val length: Int, @JvmField val title: String?,
) {
    companion object { val EMPTY = Section(emptyList(), emptyMap(), 0, null) }

    /** 遍历所有段落(含表格单元格内),按偏移递增。 */
    fun forEachPara(f: (ParaBlock) -> Unit) = visit(blocks, f)

    private fun visit(bs: List<Block>, f: (ParaBlock) -> Unit) {
        for (b in bs) when (b) {
            is ParaBlock -> f(b)
            is TableBlock -> for (r in b.rows) for (c in r.cells) visit(c.blocks, f)
            else -> {}
        }
    }

    /** 取 [from, to) 的纯文本,段落之间用换行分隔。 */
    fun plainText(from: Int = 0, to: Int = length): String {
        val sb = StringBuilder()
        forEachPara { p ->
            if (p.end > from && p.start < to && !p.blank) {
                val s = maxOf(0, from - p.start); val e = minOf(p.text.size, to - p.start)
                if (sb.isNotEmpty()) sb.append('\n')
                for (k in s until e) if (p.text[k] != OBJ) sb.append(p.text[k])
            }
        }
        return sb.toString()
    }
}

const val OBJ = '\uFFFC'

object Cjk {
    /** 汉字、假名、注音、谚文及全角形式。 */
    fun isCjk(c: Char): Boolean {
        val x = c.code
        if (x < 0x2E80) return false
        return x in 0x2E80..0x2FDF || x in 0x3003..0x3007 || x in 0x3021..0x30FF && x != 0x30FB || x in 0x3100..0x312F || x in 0x3130..0x318F || x in 0x31A0..0x31FF ||
            x in 0x3200..0x4DBF || x in 0x4E00..0x9FFF || x in 0xA000..0xA4CF || x in 0xAC00..0xD7AF || x in 0xD800..0xDFFF || x in 0xF900..0xFAFF || x in 0xFF10..0xFF19 || x in 0xFF21..0xFF3A || x in 0xFF41..0xFF5A || x in 0xFF66..0xFFDC || x in 0xE000..0xF8FF
    }
    /** 中文语境下的全角标点。 */
    fun isCjkPunct(c: Char): Boolean {
        val x = c.code
        return x in 0x3000..0x303F && !isCjk(c) || x in 0xFF01..0xFF0F || x in 0xFF1A..0xFF20 || x in 0xFF3B..0xFF40 || x in 0xFF5B..0xFF65 || x in 0xFE10..0xFE6F || c == '\u30FB'
    }
    /** 中西文共用、需要看上下文的标点。 */
    fun isAmbiguous(c: Char) = c == '\u2018' || c == '\u2019' || c == '\u201C' || c == '\u201D' || c == '\u2014' || c == '\u2026' || c == '\u00B7' || c == '\u2015' || c == '\u2022' || c == '\u2027'
}
