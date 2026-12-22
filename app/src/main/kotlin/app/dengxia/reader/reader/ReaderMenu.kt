package app.dengxia.reader.reader

import android.graphics.Canvas
import app.dengxia.reader.App
import app.dengxia.reader.data.*
import app.dengxia.reader.ui.*

/** 确定键呼出的底部菜单。上方仍能看到正文。 */
class ReaderMenu(private val r: ReaderLayer, private val backFirst: Boolean) : Layer(r.stage) {
    override val opaque get() = false
    private class Item(val label: String, val f: () -> Unit)
    private var items = listOf<Item>()
    private var i = 0
    private var moved = false

    override fun onShow() = build()

    private fun build() {
        val l = ArrayList<Item>(); val x = r.cur?.extras; var first = -1
        if (x != null && x.notes.isNotEmpty()) { l.add(Item("注释 ${x.notes.size}") { swap(NoteLayer(r, x.notes)) }); first = 0 }
        if (r.back != null) { l.add(Item("回到原处") { close(); r.goBack() }); if (first < 0 && backFirst) first = l.size - 1 }
        if (x != null && x.images.isNotEmpty()) l.add(Item("看图") { swap(ImageLayer(r, x.images)) })
        if (x != null && x.links.isNotEmpty()) l.add(Item("链接") { swap(LinkLayer(r, x.links)) })
        if (first < 0) first = l.size
        l.add(Item("目录") { swap(TocLayer(r)) })
        l.add(Item("进度") { swap(ProgressLayer(r)) })
        l.add(Item("版式") { swap(Panels.layout(r)) })
        l.add(Item("配色") { swap(Panels.palette(stage)) })
        l.add(Item("书签") { swap(BookmarkLayer(r)) })
        l.add(Item("搜索") { swap(SearchLayer(r)) })
        l.add(Item("笔记") { swap(MarksLayer(r)) })
        l.add(Item("自动翻页") { close(); r.startAuto() })
        l.add(Item("更多") { swap(Panels.more(r)) })
        val keep = items.getOrNull(i)?.label; items = l
        i = if (moved) l.indexOfFirst { it.label == keep }.takeIf { it >= 0 } ?: first else first
    }
    /** 本页的注释、图片是翻页之后才查出来的，菜单已经开着就补上。 */
    fun refresh() = build()

    /** 打开下一级时自己退场，返回键直接回到正文。 */
    private fun swap(l: Layer) { stage.pop(this, false); stage.push(l) }

    override fun draw(c: Canvas) {
        val h = 212f; val y = H - h * vis.v; val x0 = 72f
        T.rect(c, 0f, y, W, H + 2, p.panel); T.rect(c, 0f, y - 1.5f, W, y, p.line)
        val s = r.cur
        if (s != null) {
            val right = listOfNotNull(r.place(s, 1).let { if (r.engine.counts != null) "$it 页" else null }, Fmt.percent(s.percent), Fmt.clock()).joinToString("   ")
            val w = T.text(c, right, W - x0, y + 66, 26f, p.sub, 400, 2)
            val ch = r.chapter(); val t = r.row.short; val tw = T.text(c, t, x0, y + 66, 28f, p.ink, 700, 0, 700f)
            if (ch.isNotEmpty() && ch != t) T.text(c, ch, x0 + tw + 32, y + 66, 26f, p.sub, 400, 0, W - x0 * 2 - tw - w - 80)
        }
        val ws = items.map { T.width(it.label, 30f, 500) }; val gap = 10f
        val pad = ((W - 2 * x0 + 60 - gap * (items.size - 1) - ws.sum()) / items.size / 2).coerceIn(14f, 32f)
        var x = x0 - pad.coerceAtMost(30f); val cy = y + 144
        for ((k, it) in items.withIndex()) {
            val w = ws[k] + pad * 2; val on = k == i
            if (on) T.pill(c, x, cy - 33, x + w, cy + 33, p.acc)
            T.text(c, it.label, x + w / 2, cy + 30 * .38f, 30f, if (on) p.onAcc else p.ink, if (on) 500 else 400, 1)
            hit(x, cy - 44, x + w, cy + 44) { i = k; key(Key(K.OK)) }
            x += w + gap
        }
    }

    override fun key(e: Key): Boolean {
        when (e.k) {
            K.LEFT -> { moved = true; i = if (i > 0) i - 1 else if (e.repeat == 0) items.size - 1 else 0 }
            K.RIGHT -> { moved = true; i = if (i < items.size - 1) i + 1 else if (e.repeat == 0) 0 else i }
            K.OK -> if (e.repeat == 0) items[i].f()
            K.MENU -> if (e.repeat == 0) swap(Panels.layout(r))
            K.UP, K.DOWN -> if (e.repeat == 0) close()
            K.BACK -> return false
            K.NEXT, K.PREV -> { close(); r.key(e) }
            else -> {}
        }
        return true
    }
    override fun miss() = close()
}

/** 左侧抽屉：目录、书签、笔记共用的骨架。 */
abstract class Drawer(protected val r: ReaderLayer, private val title: String, rowH: Float) : Layer(r.stage) {
    override val opaque get() = false
    protected open val width get() = W / 2
    protected val list = Lister(this, rowH)
    protected open val hint get() = ""
    protected open val empty get() = ""
    protected open val count get() = ""
    protected abstract fun row(c: Canvas, i: Int, x: Float, y: Float, w: Float, on: Boolean)
    override fun draw(c: Canvas) {
        val x = -width * (1 - vis.v)
        T.rect(c, x - 2, 0f, x + width, H, p.panel); T.rect(c, x + width, 0f, x + width + 1.5f, H, p.line)
        val tw = T.text(c, title, x + 64, 100f, 40f, p.ink, 700); if (count.isNotEmpty()) T.text(c, count, x + 64 + tw + 20, 100f, 24f, p.sub)
        if (list.count == 0) { T.lines(c, T.wrap(empty, 28f, 400, width - 150), x + 64, 200f, 28f, 46f, p.sub); return }
        list.draw(c, x + 28, 140f, width - 80, H - 140 - (if (hint.isEmpty()) 30 else 88)) { i, y, on -> row(c, i, x + 28, y, width - 80, on) }
        if (hint.isNotEmpty()) T.text(c, hint, x + 64, H - 40, 22f, p.sub)
    }
    override fun miss() = close()
    override fun key(e: Key): Boolean {
        when (e.k) {
            K.UP -> list.step(-1, e.repeat); K.DOWN -> list.step(1, e.repeat)
            K.PREV, K.CH_PREV -> list.move(-8); K.NEXT, K.CH_NEXT -> list.move(8)
            K.OK -> if (e.repeat == 0 && list.count > 0) ok(list.i)
            K.BACK -> return false
            K.MENU -> close()
            else -> {}
        }
        return true
    }
    protected abstract fun ok(i: Int)
}

class TocLayer(r: ReaderLayer) : Drawer(r, "目录", 70f) {
    private val toc = r.engine.toc; private val here = r.cur?.toc ?: -1
    private val base = toc.minOfOrNull { it.level } ?: 0
    init { list.reset(toc.size, maxOf(0, here)) }
    override val empty get() = "这本书没有目录。可以用「进度」跳转。"
    override val count get() = if (toc.isEmpty()) "" else "${toc.size} 条"
    private val deep = toc.any { it.level > base }
    override val hint get() = if (deep) "左右键 跳到上一篇、下一篇" else ""
    override fun row(c: Canvas, i: Int, x: Float, y: Float, w: Float, on: Boolean) {
        val e = toc[i]; val cy = y + 35; val lv = minOf(e.level - base, 4); val ink = if (on) p.onAcc else if (lv == 0 || i == here) p.ink else p.sub
        if (on) T.pill(c, x, y + 4, x + w, y + 66, p.acc)
        val n = r.engine.counts?.tocPage?.getOrNull(i)?.takeIf { it > 0 }; val pw = if (n != null) T.text(c, "$n", x + w - 30, cy + 9, 24f, if (on) p.onAcc else p.sub, 400, 2) else 0f
        val lx = x + 36 + lv * 34f
        if (i == here) T.circle(c, lx - 18, cy, 5f, if (on) p.onAcc else p.acc)
        T.text(c, e.title, lx, cy + 29 * .38f, 29f, ink, if (i == here || lv == 0 && deep) 700 else 400, 0, w - (lx - x) - pw - 60)
    }
    override fun key(e: Key): Boolean {
        if (e.k == K.LEFT || e.k == K.RIGHT) {
            if (toc.isEmpty()) return true
            if (!deep) { list.move(if (e.k == K.LEFT) -8 else 8); return true }
            val d = if (e.k == K.LEFT) -1 else 1; var k = list.i + d
            while (k in toc.indices && toc[k].level != base) k += d
            if (k in toc.indices) list.move(k - list.i) else if (d < 0) list.move(-list.i)
            return true
        }
        return super.key(e)
    }
    override fun ok(i: Int) { close(); r.mark { r.engine.goToc(toc[i]) } }
}

class BookmarkLayer(r: ReaderLayer) : Drawer(r, "书签", 104f) {
    private var l = r.bookmarks; private var here = r.bookmarkHere()
    init { list.reset(l.size + 1) }
    override val count get() = if (l.isEmpty()) "" else "${l.size} 条"
    override val hint get() = if (l.isEmpty()) "" else "确定 跳转 · 右键 删除"
    private fun reload() { App.bg { val n = Library.bookmarks(r.row.id); App.ui { l = n; here = n.firstOrNull { b -> val s = r.cur; s != null && b.spine == s.sp.unit.spine && b.offset >= s.sp.start && b.offset < s.sp.end }; val i = list.i; list.reset(l.size + 1, i); r.loadMarks(); redraw() } } }
    override fun row(c: Canvas, i: Int, x: Float, y: Float, w: Float, on: Boolean) {
        if (on) T.round(c, x, y + 5, x + w, y + 99, 28f, p.acc)
        val ink = if (on) p.onAcc else p.ink; val sub = if (on) Theme.mix(p.acc, p.onAcc, .72f) else p.sub
        if (i == 0) { T.text(c, if (here != null) "取消本页书签" else "在本页加书签", x + 36, y + 62, 30f, ink, 500); return }
        val b = l[i - 1]
        T.text(c, b.text.ifEmpty { "（图片页）" }, x + 36, y + 47, 28f, ink, 400, 0, w - 72)
        T.text(c, listOf(chap(b.spine, b.offset), Fmt.ago(b.time)).filter { it.isNotEmpty() }.joinToString(" · "), x + 36, y + 82, 21f, sub, 400, 0, w - 72)
    }
    private fun chap(sp: Int, off: Int): String { val t = r.engine.toc; var b = -1; for ((i, e) in t.withIndex()) { if (e.spine < sp || e.spine == sp && (if (e.offset >= 0) e.offset <= off else e.fragment == null || off > 0 && b < 0)) b = i else if (e.spine > sp) break }; return t.getOrNull(b)?.title ?: "" }
    override fun ok(i: Int) {
        if (i == 0) { r.toggleBookmark(); App.main.postDelayed({ reload() }, 120); return }
        val b = l[i - 1]; close(); r.mark { r.engine.go(Pos(b.spine, b.offset)) }
    }
    override fun key(e: Key): Boolean {
        if (e.k == K.RIGHT && list.i > 0 && e.repeat == 0) { val b = l[list.i - 1]; stage.push(ConfirmLayer(stage, "删除这条书签？", b.text.take(60), listOf("删除" to { App.write { Library.deleteBookmark(b.id); App.ui { reload() } } }, "取消" to {}), 1)); return true }
        return super.key(e)
    }
}

class MarksLayer(r: ReaderLayer) : Drawer(r, "笔记", 138f) {
    private var l = r.marks
    init { list.reset(l.size + 1, 0) }
    override val count get() = if (l.isEmpty()) "" else "${l.size} 条"
    override val hint get() = if (l.isEmpty()) "在正文里长按确定键，也能选句划线" else "确定 跳转 · 右键 批注或删除"
    private fun reload() { r.marksChanged(); App.bg { val n = Library.marks(r.row.id); App.ui { l = n; val i = list.i; list.reset(l.size + 1, i); redraw() } } }
    override fun row(c: Canvas, i: Int, x: Float, y: Float, w: Float, on: Boolean) {
        if (on) T.round(c, x, y + 5, x + w, y + 133, 28f, p.acc)
        val ink = if (on) p.onAcc else p.ink; val sub = if (on) Theme.mix(p.acc, p.onAcc, .72f) else p.sub
        if (i == 0) { T.text(c, "在本页选句划线", x + 36, y + 66, 30f, ink, 500); T.text(c, "左右键选句，上下键增减，确定键划线", x + 36, y + 104, 22f, sub); return }
        val m = l[i - 1]; val ls = T.wrap(m.text.replace('\n', ' '), 27f, 400, w - 72, if (m.note.isEmpty()) 2 else 1)
        var yy = y + 48; for (s in ls) { T.text(c, s, x + 36, yy, 27f, ink); yy += 37 }
        T.text(c, if (m.note.isNotEmpty()) "批注：${m.note.replace('\n', ' ')}" else Fmt.ago(m.time), x + 36, y + 118, if (m.note.isNotEmpty()) 24f else 21f, if (m.note.isNotEmpty()) ink else sub, 400, 0, w - 72)
    }
    override fun ok(i: Int) {
        if (i == 0) { close(); App.main.postDelayed({ r.selectSentence() }, 60); return }
        val m = l[i - 1]; close(); r.mark { r.engine.go(Pos(m.spine, m.start)) }
    }
    override fun key(e: Key): Boolean {
        if (e.k == K.RIGHT && list.i > 0 && e.repeat == 0) {
            val m = l[list.i - 1]
            stage.push(ConfirmLayer(stage, "这条划线", m.text.take(90) + (if (m.note.isNotEmpty()) "\n批注：" + m.note.take(60) else ""), listOf((if (m.note.isEmpty()) "写批注" else "改批注") to { TextInput.ask(stage, "批注", m.note) { t -> App.write { Library.setNote(m.id, t); App.ui { reload() } } } }, "删除" to { App.write { Library.deleteMark(m.id); App.ui { reload() } } }, "取消" to {})))
            return true
        }
        return super.key(e)
    }
}

/** 进度跳转条。 */
class ProgressLayer(private val r: ReaderLayer) : Layer(r.stage) {
    override val opaque get() = false
    private val start = r.cur?.percent ?: 0f
    private val n = r.engine.counts
    private var page = r.cur?.let { n?.pageOf(it.sp) } ?: 0
    private var v = start
    private var moved = false
    private val t get() = r.engine.toc

    private fun pct() = if (n != null && n.total > 1) (page - 1f) / (n.total - 1) else v
    private fun chapterAt(): Int {
        if (n != null) { var b = -1; for (i in t.indices) if (n.tocPage[i] <= page) b = i else break; return b }
        val (s, _) = r.engine.weights.locate(v); var b = -1; for (i in t.indices) if (t[i].spine <= s) b = i else break; return b
    }

    override fun draw(c: Canvas) {
        val h = 270f; val y = H - h * vis.v; val x0 = 96f; val x1 = W - 96
        T.rect(c, 0f, y, W, H + 2, p.panel); T.rect(c, 0f, y - 1.5f, W, y, p.line)
        val a = t.getOrNull(chapterAt())?.title ?: r.row.short
        T.text(c, a, x0, y + 72, 32f, p.ink, 700, 0, W - 560)
        T.text(c, if (n != null) "第 $page 页 / 共 ${n.total} 页" else Fmt.percent(v), x1, y + 72, 28f, p.sub, 400, 2)
        val by = y + 136; val w = x1 - x0
        T.round(c, x0, by - 3, x1, by + 3, 3f, p.line); val px = x0 + w * pct().coerceIn(0f, 1f); T.round(c, x0, by - 3, px, by + 3, 3f, p.acc)
        // 一级目录的刻度
        val base = t.minOfOrNull { it.level } ?: 0; val marks = t.indices.filter { t[it].level == base }
        if (marks.size in 2..80) for (i in marks) { val q = if (n != null) (n.tocPage[i] - 1f) / maxOf(1, n.total - 1) else r.engine.weights.percent(t[i].spine, 0, 1); T.circle(c, x0 + w * q, by, 4f, if (q <= pct()) p.acc else p.line) }
        if (moved) { val sx = x0 + w * (if (n != null && n.total > 1) ((r.cur?.let { n.pageOf(it.sp) } ?: 1) - 1f) / (n.total - 1) else start); T.circle(c, sx, by, 9f, p.panel); T.ring(c, sx - 9, by - 9, sx + 9, by + 9, 9f, 2.5f, p.sub) }
        T.circle(c, px, by, 15f, p.acc)
        T.text(c, "左右键 前后移动 · 上下键 换章 · 确定 跳转 · 返回 取消", W / 2, y + 216, 23f, p.sub, 400, 1)
        hit(x0 - 40, by - 40, x1 + 40, by + 40) {}
    }
    override fun tap(x: Float, y: Float) { val by = H - 270 + 136; if (y in by - 50..by + 50) { set((x - 96) / (W - 192)); go() } else if (y < H - 270) close() }
    private fun set(q: Float) { moved = true; val z = q.coerceIn(0f, 1f); v = z; if (n != null) page = 1 + Math.round(z * (n.total - 1)) }
    private fun go() { close(); if (moved) r.mark { if (n != null) r.engine.goPage(page) else r.engine.goPercent(v) } }

    override fun key(e: Key): Boolean {
        when (e.k) {
            K.LEFT, K.RIGHT, K.PREV, K.NEXT -> {
                val d = if (e.k == K.LEFT || e.k == K.PREV) -1 else 1; moved = true
                val acc = if (e.repeat > 24) 3f else if (e.repeat > 8) 2f else 1f
                if (n != null) page = (page + d * maxOf(1, Math.round(n.total * 0.01f * acc))).coerceIn(1, n.total) else v = (v + d * 0.01f * acc).coerceIn(0f, 1f)
            }
            K.UP, K.DOWN, K.CH_PREV, K.CH_NEXT -> if (t.isNotEmpty() && e.repeat % 2 == 0) {
                val d = if (e.k == K.UP || e.k == K.CH_PREV) -1 else 1; var i = chapterAt(); moved = true
                if (n != null) {
                    if (d < 0 && i >= 0 && page > n.tocPage[i]) page = n.tocPage[i] else { var k = i + d; while (k in t.indices && n.tocPage[k] == page) k += d; if (k in t.indices) page = n.tocPage[k] else if (d < 0) page = 1 }
                } else { i = (i + d).coerceIn(0, t.size - 1); v = r.engine.weights.percent(t[i].spine, 0, 1) + 0.00001f }
            }
            K.OK -> if (e.repeat == 0) go()
            K.BACK -> return false
            else -> {}
        }
        return true
    }
}

/** 本屏全部注释，一次看完。 */
class NoteLayer(r: ReaderLayer, private val notes: List<app.dengxia.core.epub.EpubBook.NoteRef>) : Layer(r.stage) {
    override val opaque get() = false
    private val size = (Prefs.size * 0.84f).coerceIn(28f, 56f); private val lh = size * 1.6f
    private val textW = minOf(W - 400f, 1400f); private val labelW = 96f
    private val labels = notes.map { it.label.trim('[', ']', '\u3014', '\u3015', '(', ')', '\uFF08', '\uFF09', '\u3010', '\u3011', ' ') }
    private val bodies = notes.mapIndexed { i, n -> T.wrap(body(n.text, labels[i]), size, 400, textW - labelW) }
    /** 正文开头常常又写了一遍编号，左边已经有了，去掉。 */
    private fun body(t: String, label: String): String {
        if (label.isEmpty()) return t
        val q = Regex.escape(label)
        val m = Regex("^\\s*(?:[\\[\u3014(\uFF08\u3010]\\s*$q\\s*[\\]\u3015)\uFF09\u3011]|$q(?![0-9A-Za-z]|[.,]\\d))\\s*[.\u3001\uFF0E:\uFF1A]?\\s*").find(t) ?: return t
        return t.substring(m.range.last + 1).ifEmpty { t }
    }
    private val tops = FloatArray(notes.size); private val total: Float
    private val scroll = Anim(stage)
    init { var y = 0f; for (i in notes.indices) { tops[i] = y; y += bodies[i].size * lh + size * 0.9f }; total = y - size * 0.9f }
    private val view = minOf(total, 620f)

    override fun draw(c: Canvas) {
        val h = view + 130f; val y = H - h * vis.v; val x = (W - textW) / 2
        T.rect(c, 0f, y, W, H + 2, p.panel); T.rect(c, 0f, y - 1.5f, W, y, p.line)
        val top = y + 58; val n = c.save(); c.clipRect(0f, top - 8, W, top + view + 12)
        for (i in notes.indices) {
            var b = top + tops[i] - scroll.v + size * 1.1f
            if (b - lh > top + view || b + bodies[i].size * lh < top) continue
            T.text(c, labels[i].ifEmpty { "注" }, x, b, size * 0.8f, p.sub, 500, 0, labelW - 16)
            for (s in bodies[i]) { if (b > top - 10 && b - lh < top + view) T.text(c, s, x + labelW, b, size, p.ink); b += lh }
        }
        c.restoreToCount(n)
        if (total > view + 1) { val len = maxOf(40f, view * view / total); val yy = top + (view - len) * scroll.v / (total - view); T.round(c, x + textW + 40, yy, x + textW + 46, yy + len, 3f, p.line) }
    }
    override fun key(e: Key): Boolean {
        val max = maxOf(0f, total - view)
        when (e.k) {
            K.UP -> if (scroll.target > 0) scroll.to((scroll.target - lh * 2).coerceAtLeast(0f), 120)
            K.DOWN -> if (scroll.target < max) scroll.to((scroll.target + lh * 2).coerceAtMost(max), 120)
            K.LEFT -> { val t = tops.lastOrNull { it < scroll.target - 4 }; if (t != null) scroll.to(t, 160) else scroll.to(0f, 160) }
            K.RIGHT -> { val t = tops.firstOrNull { it > scroll.target + 4 }; if (t != null) scroll.to(minOf(t, max), 160) }
            K.OK, K.BACK, K.MENU -> if (e.repeat == 0) close()
            else -> {}
        }
        return true
    }
    override fun miss() = close()
}

/** 看大图：确定键放大，方向键移动。 */
class ImageLayer(private val r: ReaderLayer, private val paths: List<String>) : Layer(r.stage) {
    private var i = 0; private var pic: ImageStore.Pic? = null; private var loading = true
    private val zoom = Anim(stage, 1f); private val ox = Anim(stage); private val oy = Anim(stage); private var z = 1f
    override fun onShow() = load()
    private fun load() { loading = true; pic = null; z = 1f; zoom.set(1f); ox.set(0f); oy.set(0f); r.engine.picture(paths[i], 2400, 2400) { pic = it; loading = false; redraw() } }
    private val dst = android.graphics.RectF(); private val paint = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)
    private fun fit(b: android.graphics.Bitmap) = minOf(W / b.width, H / b.height, 5f)
    override fun draw(c: Canvas) {
        c.drawColor(0xFF101010.toInt()); val b = pic?.bmp
        if (b == null) { if (!loading) T.text(c, "这张图片无法显示", W / 2, H / 2, 30f, 0xFF909090.toInt(), 400, 1); return }
        val k = fit(b) * zoom.v; val w = b.width * k; val h = b.height * k; val x = (W - w) / 2 + ox.v; val y = (H - h) / 2 + oy.v
        dst.set(x, y, x + w, y + h); if (b.hasAlpha()) T.rect(c, x, y, x + w, y + h, -1); c.drawBitmap(b, null, dst, paint)
        val s = (if (paths.size > 1) "${i + 1} / ${paths.size}    " else "") + (if (z > 1f) "方向键移动 · 确定 再放大" else if (paths.size > 1) "左右键换图 · 确定 放大" else "确定 放大")
        val tw = T.width(s, 22f) + 48; T.pill(c, (W - tw) / 2, H - 70, (W + tw) / 2, H - 24, 0x99000000.toInt()); T.text(c, s, W / 2, H - 39, 22f, 0xFFDDDDDD.toInt(), 400, 1)
    }
    override fun key(e: Key): Boolean {
        val b = pic?.bmp
        when (e.k) {
            K.OK -> if (b != null && e.repeat == 0) { z = if (z >= 3.9f) 1f else z * 2; zoom.to(z, 180); if (z == 1f) { ox.to(0f, 180); oy.to(0f, 180) } else { ox.to(clampX(b, ox.target * 2), 180); oy.to(clampY(b, oy.target * 2), 180) } }
            K.LEFT, K.RIGHT, K.PREV, K.NEXT -> { val d = if (e.k == K.LEFT || e.k == K.PREV) -1 else 1; if (z > 1f && b != null) ox.to(clampX(b, ox.target - d * 260), 120) else if (i + d in paths.indices && e.repeat == 0) { i += d; load() } }
            K.UP, K.DOWN -> if (z > 1f && b != null) oy.to(clampY(b, oy.target - (if (e.k == K.UP) -1 else 1) * 220), 120)
            K.BACK -> if (z > 1f) { z = 1f; zoom.to(1f, 180); ox.to(0f, 180); oy.to(0f, 180) } else return false
            else -> {}
        }
        return true
    }
    private fun clampX(b: android.graphics.Bitmap, v: Float): Float { val m = maxOf(0f, (b.width * fit(b) * z - W) / 2 + 40); return v.coerceIn(-m, m) }
    private fun clampY(b: android.graphics.Bitmap, v: Float): Float { val m = maxOf(0f, (b.height * fit(b) * z - H) / 2 + 40); return v.coerceIn(-m, m) }
    override fun miss() { key(Key(K.OK)) }
}

/** 在本页的链接之间移动并打开。 */
class LinkLayer(private val r: ReaderLayer, private val links: List<LinkHit>) : Layer(r.stage) {
    override val opaque get() = false
    private var i = 0
    override fun draw(c: Canvas) {
        val s = 1 / stage.s
        for ((k, l) in links.withIndex()) for (q in l.rects) {
            val x0 = q.left * s - 6; val y0 = q.top * s - 2; val x1 = q.right * s + 6; val y1 = q.bottom * s + 4
            if (k == i) { T.round(c, x0, y0, x1, y1, 8f, Theme.alpha(p.acc, .14f * vis.v)); T.ring(c, x0, y0, x1, y1, 8f, 3f, Theme.alpha(p.acc, vis.v)) } else T.ring(c, x0, y0, x1, y1, 8f, 1.5f, Theme.alpha(p.sub, .5f * vis.v))
            hit(x0, y0, x1, y1) { i = k; key(Key(K.OK)) }
        }
        val t = "方向键选链接 · 确定 打开 · 返回 取消"; val w = T.width(t, 24f) + 64; T.pill(c, (W - w) / 2, H - 84, (W + w) / 2, H - 28, p.acc); T.text(c, t, W / 2, H - 47, 24f, p.onAcc, 400, 1)
    }
    override fun key(e: Key): Boolean {
        when (e.k) {
            K.LEFT, K.UP -> i = maxOf(0, i - 1); K.RIGHT, K.DOWN -> i = minOf(links.size - 1, i + 1)
            K.OK -> { close(); r.mark { r.engine.follow(links[i]) } }
            K.BACK -> return false
            else -> {}
        }
        return true
    }
    override fun miss() = close()
}

/** 选句划线：左右移动，上下增减，确定后选择操作。 */
class SelectLayer(private val r: ReaderLayer, private var ss: List<Sentence>, private var a: Int = 0) : Layer(r.stage) {
    override val opaque get() = false
    private var b = a; private var bar = false; private var i = 0
    private var wait = false
    private fun hits(): List<Mark> { val sp = r.cur?.sp?.unit?.spine ?: return emptyList(); val x = ss[a].start; val y = ss[b].end; return r.marks.filter { it.spine == sp && it.start < y && it.end > x } }
    private fun acts(): List<Pair<String, () -> Unit>> {
        val h = hits(); val l = ArrayList<Pair<String, () -> Unit>>()
        if (h.isEmpty()) { l.add("划线" to { save("") }); l.add("写批注" to { TextInput.ask(stage, "批注", "") { save(it) } }) }
        else { l.add((if (h[0].note.isEmpty()) "写批注" else "改批注") to { TextInput.ask(stage, "批注", h[0].note) { t -> App.write { Library.setNote(h[0].id, t); App.ui { r.marksChanged() } }; close() } }); l.add("删除划线" to { App.write { for (m in h) Library.deleteMark(m.id); App.ui { r.marksChanged() } }; close(); stage.toast("已删除划线") }) }
        l.add("取消" to { bar = false }); return l
    }
    private fun save(note: String) {
        val sp = r.cur?.sp?.unit?.spine ?: return; val x = ss[a].start; val y = ss[b].end; val t = ss.subList(a, b + 1).joinToString("") { it.text }
        App.write { Library.addMark(r.row.id, sp, x, y, t, note.trim()); App.ui { r.marksChanged() } }; close(); stage.toast(if (note.isBlank()) "已划线" else "已保存批注")
    }
    override fun draw(c: Canvas) {
        val s = 1 / stage.s; val v = vis.v
        for (k in a..b) for (q in ss[k].rects) T.rect(c, q.left * s, q.top * s, q.right * s, q.bottom * s + 2, Theme.alpha(p.acc, .16f * v))
        val first = ss[a].rects.first(); val last = ss[b].rects.last()
        T.rect(c, first.left * s - 5, first.top * s, first.left * s - 1, first.bottom * s + 2, Theme.alpha(p.acc, v)); T.rect(c, last.right * s + 1, last.top * s, last.right * s + 5, last.bottom * s + 2, Theme.alpha(p.acc, v))
        if (!bar) { val t = "左右 选句 · 下 加一句 · 上 减一句 · 确定 划线"; val w = T.width(t, 24f) + 64; T.pill(c, (W - w) / 2, H - 84, (W + w) / 2, H - 28, Theme.alpha(p.acc, v)); T.text(c, t, W / 2, H - 47, 24f, Theme.alpha(p.onAcc, v), 400, 1); return }
        val l = acts(); val ws = l.map { T.width(it.first, 28f, 500) + 68 }; var x = (W - ws.sum() - 12 * (l.size - 1)) / 2; val y = H - 124
        T.round(c, x - 22, y - 18, x + ws.sum() + 12 * (l.size - 1) + 22, y + 82, 50f, p.panel); T.ring(c, x - 22, y - 18, x + ws.sum() + 12 * (l.size - 1) + 22, y + 82, 50f, 1.5f, p.line)
        for ((k, q) in l.withIndex()) { val on = k == i; if (on) T.pill(c, x, y, x + ws[k], y + 64, p.acc); T.text(c, q.first, x + ws[k] / 2, y + 32 + 28 * .38f, 28f, if (on) p.onAcc else p.ink, 500, 1); hit(x, y, x + ws[k], y + 64) { i = k; key(Key(K.OK)) }; x += ws[k] + 12 }
    }
    override fun tap(x: Float, y: Float) { if (bar) { super.tap(x, y); return }; val k = ss.indexOfFirst { s -> s.rects.any { it.contains(x * stage.s, y * stage.s) } }; if (k >= 0) { if (k == a && k == b) key(Key(K.OK)) else { a = k; b = k } } else close() }
    /** 翻到下一屏接着选。 */
    private fun flip(d: Int) {
        if (wait) return; wait = true; val was = r.cur; r.engine.turn(d)
        fun poll(n: Int) { if (closing) return; if (r.cur !== was) r.engine.sentences { l -> wait = false; if (l.isEmpty()) close() else { ss = l; a = if (d > 0) 0 else l.size - 1; b = a; redraw() } } else if (n < 40) App.main.postDelayed({ poll(n + 1) }, 30) else wait = false }
        poll(0)
    }
    override fun key(e: Key): Boolean {
        if (wait) return e.k != K.BACK
        if (bar) {
            val n = acts().size
            when (e.k) { K.LEFT -> i = maxOf(0, i - 1); K.RIGHT -> i = minOf(n - 1, i + 1); K.OK -> if (e.repeat == 0) acts()[i].second(); K.BACK, K.UP, K.DOWN -> bar = false; else -> {} }
            return true
        }
        when (e.k) {
            K.RIGHT -> if (b + 1 < ss.size) { a = b + 1; b = a } else if (e.repeat == 0) flip(1)
            K.LEFT -> if (a > 0) { a -= 1; b = a } else if (e.repeat == 0) flip(-1)
            K.DOWN -> if (b + 1 < ss.size) b++
            K.UP -> if (b > a) b--
            K.OK -> if (e.repeat == 0) { bar = true; i = 0 }
            K.BACK -> return false
            else -> {}
        }
        return true
    }
}
