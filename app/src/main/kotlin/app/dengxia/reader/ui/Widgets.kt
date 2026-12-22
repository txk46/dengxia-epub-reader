package app.dengxia.reader.ui

import android.graphics.Canvas
import app.dengxia.reader.App

/** 可滚动列表的光标与滚动位置。行内容由调用方自己画。 */
class Lister(private val layer: Layer, @JvmField val rowH: Float) {
    var count = 0
    var i = 0
    /** 可视高度，绘制时更新。 */
    private var view = 0f
    private val scroll = Anim(layer.stage)
    private var placed = false

    fun reset(n: Int, at: Int = 0) { count = n; i = at.coerceIn(0, maxOf(0, n - 1)); placed = false }
    fun move(d: Int): Boolean {
        val n = (i + d).coerceIn(0, maxOf(0, count - 1)); if (n == i) return false
        i = n; follow(true); return true
    }
    /** 按住不放时越走越快。 */
    fun step(dir: Int, repeat: Int) = move(dir * (if (repeat > 40) 8 else if (repeat > 16) 3 else 1))

    private fun follow(anim: Boolean) {
        if (view <= 0) return
        val max = maxOf(0f, count * rowH - view)
        // 光标保持在可视区中部，上下都能看到接下来的内容
        val t = (i * rowH + rowH / 2 - view / 2).coerceIn(0f, max)
        if (anim) scroll.to(t, 140) else scroll.set(t)
    }

    fun draw(c: Canvas, x: Float, top: Float, w: Float, h: Float, row: (idx: Int, y: Float, on: Boolean) -> Unit) {
        if (view != h || !placed) { view = h; placed = true; follow(false) }
        val n = c.save(); c.clipRect(x - 40, top, x + w + 40, top + h)
        val s = scroll.v; var k = (s / rowH).toInt().coerceAtLeast(0)
        while (k < count && k * rowH - s < h) {
            val y = top + k * rowH - s; val idx = k
            row(idx, y, idx == i); layer.hit(x, maxOf(y, top), x + w, minOf(y + rowH, top + h)) { i = idx; layer.key(Key(K.OK)) }
            k++
        }
        c.restoreToCount(n)
        // 滚动条
        if (count * rowH > h + 1) {
            val len = maxOf(40f, h * h / (count * rowH)); val y = top + (h - len) * (s / (count * rowH - h)); val p = layer.p
            T.round(c, x + w + 18, y, x + w + 23, y + len, 2.5f, p.line)
        }
    }
}

/** 面板里的一行。 */
class Row(val label: String, val value: (() -> String)? = null, val change: ((Int) -> Unit)? = null, val ok: (() -> Unit)? = null, val head: Boolean = false, val swatch: Palette? = null, val on: (() -> Boolean)? = null, val show: () -> Boolean = { true }) {
    companion object {
        fun head(s: String) = Row(s, head = true)
        fun toggle(label: String, get: () -> Boolean, show: () -> Boolean = { true }, set: (Boolean) -> Unit) = Row(label, { if (get()) "开" else "关" }, { set(!get()) }, show = show)
        fun <V> pick(label: String, opts: List<Pair<V, String>>, get: () -> V, loop: Boolean = true, show: () -> Boolean = { true }, set: (V) -> Unit) = Row(label, { opts.firstOrNull { it.first == get() }?.second ?: opts[0].second }, { d ->
            val i = opts.indexOfFirst { it.first == get() }; val n = if (loop) (i + d + opts.size) % opts.size else (i + d).coerceIn(0, opts.size - 1); if (n != i) set(opts[n].first)
        }, show = show)
        fun action(label: String, value: (() -> String)? = null, show: () -> Boolean = { true }, f: () -> Unit) = Row(label, value, null, f, show = show)
    }
}

/** 右侧设置面板：上下选行，左右改值，即时生效。 */
open class PanelLayer(stage: Stage, private val title: String, private val rows: List<Row>, private val hint: String = "", start: Int = 0) : Layer(stage) {
    override val opaque get() = false
    protected open val width get() = 640f
    private val rowH = 76f
    private var vis0 = rows.filter { it.show() }
    private var i = 0
    private val scroll = Anim(stage)
    init { i = start; if (vis0.getOrNull(i)?.head != false) i = vis0.indexOfFirst { !it.head } }

    private fun refresh() { val cur = vis0.getOrNull(i); vis0 = rows.filter { it.show() }; val n = vis0.indexOf(cur); if (n >= 0) i = n; i = i.coerceIn(0, vis0.size - 1) }
    private fun h(r: Row) = if (r.head) 66f else rowH

    override fun draw(c: Canvas) {
        val v = vis.v; val x0 = W - width * v; val pad = 44f
        T.rect(c, x0, 0f, W + 2, H, p.panel); T.rect(c, x0 - 1.5f, 0f, x0, H, p.line)
        T.text(c, title, x0 + pad, 96f, 40f, p.ink, 700)
        val top = 140f; val bottom = if (hint.isEmpty()) H - 30 else H - 86
        var total = 0f; var fy = 0f; for ((k, r) in vis0.withIndex()) { if (k == i) fy = total; total += h(r) }
        val room = bottom - top; val want = (fy + rowH / 2 - room / 2).coerceIn(0f, maxOf(0f, total - room))
        if (scroll.target != want) { if (v < 1f) scroll.set(want) else scroll.to(want, 130) }
        val n = c.save(); c.clipRect(x0, top, W, bottom)
        var y = top - scroll.v
        for ((k, r) in vis0.withIndex()) {
            val hh = h(r)
            if (y + hh > top && y < bottom) {
                val cy = y + hh / 2; val on = k == i
                if (r.head) T.text(c, r.label, x0 + pad, cy + 18, 23f, p.sub, 500)
                else {
                    if (on) T.pill(c, x0 + 24, y + 5, W - 24, y + hh - 5, p.acc)
                    val ink = if (on) p.onAcc else p.ink; val soft = if (on) Theme.mix(p.acc, p.onAcc, 0.85f) else p.sub
                    var lx = x0 + pad + 8
                    r.swatch?.let { s -> T.round(c, lx, cy - 20, lx + 64, cy + 20, 8f, s.bg); T.ring(c, lx, cy - 20, lx + 64, cy + 20, 8f, 1.5f, if (on) p.onAcc else p.line); T.text(c, "文", lx + 32, cy + 10, 26f, s.ink, 500, 1); lx += 86 }
                    T.text(c, r.label, lx, cy + 30 * .38f, 30f, ink, if (on) 500 else 400)
                    val rx = W - pad - 8
                    if (r.on?.invoke() == true) T.check(c, rx - 14, cy, 28f, ink)
                    r.value?.let { f ->
                        val t = f()
                        if (r.change != null) {
                            if (on) { T.arrow(c, rx - 8, cy, 22f, 1, ink); val w = T.text(c, t, rx - 34, cy + 28 * .38f, 28f, ink, 500, 2, 300f); T.arrow(c, rx - 34 - w - 26, cy, 22f, 0, ink) }
                            else T.text(c, t, rx, cy + 28 * .38f, 28f, soft, 400, 2, 300f)
                        } else T.text(c, t, rx, cy + 26 * .38f, 26f, soft, 400, 2, 340f)
                    }
                    hit(x0, maxOf(y, top), W, minOf(y + hh, bottom)) { if (i == k) key(Key(K.OK)) else i = k; redraw() }
                }
            }
            y += hh
        }
        c.restoreToCount(n)
        if (hint.isNotEmpty()) T.text(c, hint, x0 + pad, H - 40, 22f, p.sub)
    }

    override fun key(e: Key): Boolean {
        when (e.k) {
            K.UP, K.DOWN -> { var n = i; val d = if (e.k == K.UP) -1 else 1; do n += d while (n in vis0.indices && vis0[n].head); if (n in vis0.indices) i = n }
            K.LEFT, K.RIGHT -> vis0.getOrNull(i)?.let { r -> if (r.change != null) { r.change.invoke(if (e.k == K.LEFT) -1 else 1); refresh() } else if (e.k == K.LEFT && e.repeat == 0) onLeft() }
            K.OK -> vis0.getOrNull(i)?.let { r -> if (r.ok != null) r.ok.invoke() else r.change?.invoke(1); refresh() }
            K.MENU -> close()
            K.BACK -> return false
            else -> return true
        }
        return true
    }
    protected open fun onLeft() {}
    override fun onBack() = refresh()
    override fun miss() = close()
    override fun wheel(dir: Int) { key(Key(if (dir > 0) K.DOWN else K.UP)) }
}

/** 居中的确认框。 */
class ConfirmLayer(stage: Stage, private val title: String, private val text: String, private val buttons: List<Pair<String, () -> Unit>>, private var i: Int = 0) : Layer(stage) {
    override val opaque get() = false
    private val body = if (text.isEmpty()) emptyList() else T.wrap(text, 28f, 400, 720f, 12)
    override fun draw(c: Canvas) {
        val v = vis.v; T.rect(c, 0f, 0f, W, H, Theme.alpha(0xFF000000.toInt(), 0.38f * v))
        val ws = buttons.map { T.width(it.first, 28f, 500) + 72f }
        val w = maxOf(840f, ws.sum() + 24f * (ws.size - 1) + 120f); val h = 150f + body.size * 44f + 120f; val x = (W - w) / 2; val y = (H - h) / 2 + (1 - v) * 24
        T.round(c, x, y, x + w, y + h, 24f, p.panel)
        T.text(c, title, W / 2, y + 84, 38f, p.ink, 700, 1, w - 100)
        T.lines(c, body, W / 2, y + 144, 28f, 44f, p.sub, 400, 1)
        var bx = (W - ws.sum() - 24f * (ws.size - 1)) / 2; val by = y + h - 104
        for ((k, b) in buttons.withIndex()) {
            val on = k == i; val bw = ws[k]
            if (on) T.pill(c, bx, by, bx + bw, by + 64, p.acc) else T.ring(c, bx, by, bx + bw, by + 64, 32f, 1.5f, p.line)
            T.text(c, b.first, bx + bw / 2, by + 32 + 28 * .38f, 28f, if (on) p.onAcc else p.ink, 500, 1)
            hit(bx, by, bx + bw, by + 64) { i = k; key(Key(K.OK)) }; bx += bw + 24
        }
    }
    override fun key(e: Key): Boolean {
        when (e.k) {
            K.LEFT, K.UP -> i = maxOf(0, i - 1)
            K.RIGHT, K.DOWN -> i = minOf(buttons.size - 1, i + 1)
            K.OK -> { close(); buttons[i].second() }
            K.BACK -> return false
            else -> {}
        }
        return true
    }
    override fun miss() = close()
}

/** 屏幕键盘的布局与光标，搜索书架和全文搜索共用。 */
class Keyboard(private val layer: Layer) {
    private val keys: List<List<String>> = listOf("ABCDEF", "GHIJKL", "MNOPQR", "STUVWX", "YZ0123", "456789").map { r -> r.map { it.toString() } } + listOf(listOf("空格", "删除", "清空", "输入法"))
    var r = 0; var q = 0
    var text = ""
    /** 上次留下的内容:再按字母就从头输入,不用先清空。 */
    var stale = false
    private fun type(s: String) { if (stale) { text = ""; stale = false }; if (text.length < 30) text += s }
    val keyW = 96f; val keyH = 84f
    val width get() = keyW * 6

    fun draw(c: Canvas, x: Float, y: Float, active: Boolean) {
        val p = layer.p
        for ((a, row) in keys.withIndex()) {
            val w = width / row.size
            for ((b, s) in row.withIndex()) {
                val cx = x + w * b + w / 2; val cy = y + keyH * a + keyH / 2; val on = active && a == r && b == minOf(q, row.size - 1)
                if (on) { val hw = if (s.length > 1) w / 2 - 6 else 34f; T.pill(c, cx - hw, cy - 34, cx + hw, cy + 34, p.acc) }
                T.text(c, s, cx, cy + (if (s.length > 1) 26f else 32f) * .37f, if (s.length > 1) 26f else 32f, if (on) p.onAcc else p.ink, if (on) 700 else 400, 1)
                layer.hit(cx - w / 2, cy - keyH / 2, cx + w / 2, cy + keyH / 2) { r = a; q = b; layer.key(Key(K.OK)) }
            }
        }
    }

    /** 返回：0 已处理，1 想往右移出键盘，2 想往左移出，3 想往上移出，4 文字变了，5 请求系统输入法。 */
    fun key(e: Key): Int {
        val n = keys[r].size
        when (e.k) {
            K.LEFT -> { val k = minOf(q, n - 1); if (k == 0) return 2; q = k - 1 }
            K.RIGHT -> { val k = minOf(q, n - 1); if (k == n - 1) return 1; q = k + 1 }
            K.UP -> { if (r == 0) return 3; val old = keys[r].size; r--; q = minOf(q, old - 1) * keys[r].size / old }
            K.DOWN -> if (r < keys.size - 1) { val old = keys[r].size; r++; q = minOf(q, old - 1) * keys[r].size / old }
            K.OK -> {
                when (val s = keys[r][minOf(q, n - 1)]) {
                    "空格" -> { stale = false; if (text.isNotEmpty() && !text.endsWith(' ')) text += " " else return 0 }
                    "删除" -> { stale = false; if (text.isNotEmpty()) text = text.dropLast(1) else return 0 }
                    "清空" -> if (text.isNotEmpty()) text = "" else return 0
                    "输入法" -> return 5
                    else -> type(s.lowercase())
                }
                return 4
            }
            K.CHAR -> { type(e.ch.lowercaseChar().toString()); return 4 }
            K.DEL -> { stale = false; if (text.isNotEmpty()) { text = text.dropLast(1); return 4 } }
            else -> {}
        }
        return 0
    }
}

/** 常用的小函数。 */
object Fmt {
    fun percent(p: Float): String { val v = p * 100; return if (v >= 99.95f) "100%" else if (v < 10) "%.1f%%".format(v) else "${v.toInt()}%" }
    fun duration(sec: Long): String { val m = sec / 60; return if (m < 1) "不到 1 分钟" else if (m < 60) "$m 分钟" else if (m % 60 == 0L) "${m / 60} 小时" else "${m / 60} 小时 ${m % 60} 分" }
    fun size(b: Long): String = if (b >= 1 shl 20) "%.1f MB".format(b / 1048576f) else "${maxOf(1, b shr 10)} KB"
    fun clock(): String { val t = java.time.LocalTime.now(); return "%02d:%02d".format(t.hour, t.minute) }
    fun ago(t: Long): String {
        val d = java.time.Instant.ofEpochMilli(t).atZone(java.time.ZoneId.systemDefault()).toLocalDate(); val n = java.time.temporal.ChronoUnit.DAYS.between(d, java.time.LocalDate.now())
        return when { n <= 0 -> "今天"; n == 1L -> "昨天"; n < 30 -> "$n 天前"; d.year == java.time.LocalDate.now().year -> "${d.monthValue} 月 ${d.dayOfMonth} 日"; else -> "${d.year} 年 ${d.monthValue} 月" }
    }
}
