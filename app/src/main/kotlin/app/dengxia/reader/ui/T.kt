package app.dengxia.reader.ui

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.text.TextPaint
import android.text.TextUtils
import app.dengxia.reader.reader.Faces

/** 界面绘制的小工具。只在界面线程使用。 */
object T {
    private val paints = HashMap<Int, TextPaint>(); private val slim = HashMap<Int, TextPaint>()
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val r = RectF()

    fun paint(size: Float, weight: Int, narrow: Boolean = false): TextPaint = (if (narrow) slim else paints).getOrPut((size * 10).toInt() * 1000 + weight) {
        TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply { textSize = size; typeface = Faces.ui(weight); fontFeatureSettings = if (narrow) "'tnum','pwid'" else "'tnum'" }
    }
    fun width(s: CharSequence, size: Float, weight: Int = 400): Float { val k = quotes(s); val t = if (k == 2) straight(s) else s; return paint(size, weight, k == 1).measureText(t, 0, t.length) }

    /** 思源黑体的弯引号默认占一整格。返回 1：整句都是西文，引号换成窄的；2：中西混排，只把词中间的撇号换成直的；0：不用处理。 */
    private fun quotes(s: CharSequence): Int {
        var q = false; var cjk = false; var ap = false
        for (i in 0 until s.length) {
            val c = s[i]
            if (c in '\u2018'..'\u201D') { q = true; if (apostrophe(s, i)) ap = true } else if (c.code >= 0x2E80) cjk = true
        }
        return if (!q) 0 else if (!cjk) 1 else if (ap) 2 else 0
    }
    private fun apostrophe(s: CharSequence, i: Int) = s[i] == '\u2019' && i > 0 && i + 1 < s.length && s[i - 1].code < 0x2000 && s[i - 1].isLetterOrDigit() && s[i + 1].code < 0x2000 && s[i + 1].isLetter()
    private fun straight(s: CharSequence): String { val b = StringBuilder(s); for (i in b.indices) if (apostrophe(b, i)) b.setCharAt(i, '\''); return b.toString() }

    /** 画一行字。[align] 0 左 1 中 2 右；超过 [max] 用省略号收尾。返回实际宽度。 */
    fun text(c: Canvas, s: CharSequence, x: Float, base: Float, size: Float, color: Int, weight: Int = 400, align: Int = 0, max: Float = 0f): Float {
        val k = quotes(s); val p = paint(size, weight, k == 1); p.color = color
        var t = if (k == 2) straight(s) else s; var w = p.measureText(t, 0, t.length)
        if (max > 0 && w > max) { t = TextUtils.ellipsize(t, p, max, TextUtils.TruncateAt.END); w = p.measureText(t, 0, t.length) }
        c.drawText(t, 0, t.length, if (align == 1) x - w / 2 else if (align == 2) x - w else x, base, p)
        return w
    }

    /** 按宽度折行，中文逐字、西文按词。 */
    fun wrap(s: String, size: Float, weight: Int, max: Float, lines: Int = Int.MAX_VALUE): List<String> {
        val k = quotes(s); val p = paint(size, weight, k == 1); val out = ArrayList<String>()
        for (para in (if (k == 2) straight(s) else s).split('\n')) {
            var i = 0
            if (para.isEmpty()) { if (out.size < lines) out.add(""); continue }
            while (i < para.length) {
                if (out.size == lines) { val k = out.size - 1; out[k] = TextUtils.ellipsize(out[k] + para.substring(i), p, max, TextUtils.TruncateAt.END).toString(); return out }
                var n = p.breakText(para, i, para.length, true, max, null).coerceAtLeast(1)
                var e = i + n
                if (e < para.length) {
                    // 西文不从词中间断开；句读不放行首
                    if (word(para[e]) && word(para[e - 1])) { var k = e; while (k > i && word(para[k - 1])) k--; if (k > i) e = k }
                    else if (para[e] in NO_START && e - 1 > i) e--
                }
                out.add(para.substring(i, e).trimEnd()); i = e
                while (i < para.length && para[i] == ' ') i++
            }
        }
        return if (out.size > lines) out.subList(0, lines) else out
    }
    private fun word(c: Char) = c.code < 0x2E80 && (c.isLetterOrDigit() || c == '\'' || c == '\u2019')
    private const val NO_START = "\uFF0C\u3002\u3001\uFF1B\uFF1A\uFF01\uFF1F\uFF09\u300B\u300D\u300F\u201D\u2019\u2026,.;:!?)]\u3011"

    /** 画多行，返回最后一行之后的 y。 */
    fun lines(c: Canvas, ls: List<String>, x: Float, base: Float, size: Float, lh: Float, color: Int, weight: Int = 400, align: Int = 0): Float {
        var y = base; for (l in ls) { text(c, l, x, y, size, color, weight, align); y += lh }; return y
    }

    fun rect(c: Canvas, l: Float, t: Float, rr: Float, b: Float, color: Int) { fill.color = color; c.drawRect(l, t, rr, b, fill) }
    fun round(c: Canvas, l: Float, t: Float, rr: Float, b: Float, rad: Float, color: Int) { fill.color = color; r.set(l, t, rr, b); c.drawRoundRect(r, rad, rad, fill) }
    fun pill(c: Canvas, l: Float, t: Float, rr: Float, b: Float, color: Int) = round(c, l, t, rr, b, (b - t) / 2, color)
    fun ring(c: Canvas, l: Float, t: Float, rr: Float, b: Float, rad: Float, w: Float, color: Int) { stroke.color = color; stroke.strokeWidth = w; r.set(l, t, rr, b); c.drawRoundRect(r, rad, rad, stroke) }
    fun line(c: Canvas, x0: Float, y0: Float, x1: Float, y1: Float, w: Float, color: Int) { stroke.color = color; stroke.strokeWidth = w; stroke.strokeCap = Paint.Cap.ROUND; c.drawLine(x0, y0, x1, y1, stroke) }
    fun circle(c: Canvas, x: Float, y: Float, rad: Float, color: Int) { fill.color = color; c.drawCircle(x, y, rad, fill) }
    private val path = Path()
    /** 小三角箭头：dir 0 左 1 右 2 上 3 下。 */
    fun arrow(c: Canvas, x: Float, y: Float, sz: Float, dir: Int, color: Int) {
        stroke.color = color; stroke.strokeWidth = sz * .22f; stroke.strokeCap = Paint.Cap.ROUND; stroke.strokeJoin = Paint.Join.ROUND
        path.reset(); val a = sz * .5f; val b = sz * .28f
        when (dir) {
            0 -> { path.moveTo(x + b, y - a); path.lineTo(x - b, y); path.lineTo(x + b, y + a) }
            1 -> { path.moveTo(x - b, y - a); path.lineTo(x + b, y); path.lineTo(x - b, y + a) }
            2 -> { path.moveTo(x - a, y + b); path.lineTo(x, y - b); path.lineTo(x + a, y + b) }
            else -> { path.moveTo(x - a, y - b); path.lineTo(x, y + b); path.lineTo(x + a, y - b) }
        }
        c.drawPath(path, stroke)
    }
    fun check(c: Canvas, x: Float, y: Float, sz: Float, color: Int) {
        stroke.color = color; stroke.strokeWidth = sz * .16f; stroke.strokeCap = Paint.Cap.ROUND; stroke.strokeJoin = Paint.Join.ROUND
        path.reset(); path.moveTo(x - sz * .4f, y); path.lineTo(x - sz * .1f, y + sz * .3f); path.lineTo(x + sz * .42f, y - sz * .32f); c.drawPath(path, stroke)
    }
}
