package app.dengxia.reader.shelf

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.util.LruCache
import app.dengxia.reader.App
import app.dengxia.reader.data.BookRow
import app.dengxia.reader.data.Library
import app.dengxia.reader.data.Prefs
import app.dengxia.reader.reader.Panels
import app.dengxia.reader.reader.ReaderLayer
import app.dengxia.reader.ui.*

/** 封面的读取与绘制。没有封面的书画一张素净的文字封面。 */
object Covers {
    private val cache = object : LruCache<Long, Bitmap>(48 shl 20) { override fun sizeOf(k: Long, v: Bitmap) = v.byteCount }
    private val loading = HashSet<Long>()
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val dst = RectF(); private val clip = Path()

    private fun get(b: BookRow, stage: Stage): Bitmap? {
        cache.get(b.id)?.let { return it }
        if (b.hasCover && loading.add(b.id)) App.bg { val m = BitmapFactory.decodeFile(b.cover.path); App.ui { if (m != null) { m.prepareToDraw(); cache.put(b.id, m); loading.remove(b.id) }; stage.invalidate() } }
        return null
    }
    fun forget(id: Long) { cache.remove(id); loading.remove(id) }
    fun trim() = cache.evictAll()

    fun draw(c: Canvas, stage: Stage, b: BookRow, x: Float, y: Float, w: Float, h: Float) {
        val p = Theme.p; val m = get(b, stage)
        if (m == null) { text(c, b, x, y, w, h, p, !b.hasCover); return }
        // 封面比例各不相同：相差不大就裁满，相差很大就留边居中
        val ar = m.width.toFloat() / m.height; val br = w / h
        dst.set(x, y, x + w, y + h); val n = c.save(); clip.reset(); clip.addRoundRect(dst, 6f, 6f, Path.Direction.CW); c.clipPath(clip)
        if (ar / br in 0.72f..1.4f) { if (ar > br) { val ww = h * ar; dst.set(x + (w - ww) / 2, y, x + (w + ww) / 2, y + h) } else { val hh = w / ar; dst.set(x, y + (h - hh) / 2, x + w, y + (h + hh) / 2) } }
        else { T.rect(c, x, y, x + w, y + h, p.panel); if (ar > br) { val hh = w / ar; dst.set(x, y + (h - hh) / 2, x + w, y + (h + hh) / 2) } else { val ww = h * ar; dst.set(x + (w - ww) / 2, y, x + (w + ww) / 2, y + h) } }
        c.drawBitmap(m, null, dst, paint); c.restoreToCount(n)
        T.ring(c, x, y, x + w, y + h, 6f, 1f, Theme.alpha(p.ink, .12f))
    }

    private fun text(c: Canvas, b: BookRow, x: Float, y: Float, w: Float, h: Float, p: Palette, words: Boolean) {
        T.round(c, x, y, x + w, y + h, 6f, p.panel); T.ring(c, x, y, x + w, y + h, 6f, 1.5f, p.line)
        if (!words) return
        val k = w / 204f; val sz = 26f * k; val ls = T.wrap(b.short, sz, 700, w - 40 * k, 5); var yy = y + 58 * k
        for (l in ls) { T.text(c, l, x + 20 * k, yy, sz, p.ink, 700); yy += sz * 1.4f }
        if (b.author.isNotEmpty()) T.text(c, b.author, x + 20 * k, y + h - 24 * k, 17f * k, p.sub, 400, 0, w - 40 * k)
    }
}

/** 书架。 */
class ShelfLayer(stage: Stage) : Layer(stage) {
    override val longOk get() = zone == HERO || zone == GRID
    private companion object { const val TOP = 0; const val HERO = 1; const val TABS = 2; const val GRID = 3; const val EMPTY = 4; const val COLS = 7 }

    private var zone = TOP; private var ti = 1; private var fi = Prefs.filter; private var gi = 0; private var ei = 0
    private var hero: BookRow? = null; private var books: List<BookRow> = emptyList(); private var total = -1
    private var ver = -1
    private val scroll = Anim(stage); private val pop = Anim(stage, 1f)
    private val top = listOf("搜索", "传书", "设置")
    private var lastBack = 0L
    private var loadedOnce = false

    private val M = 96f
    private val gap get() = 46f
    private val cw get() = (W - 2 * M - gap * (COLS - 1)) / COLS
    private val ch get() = cw * 1.43f
    private val rowH get() = ch + 138f
    private val heroH get() = if (hero != null) 420f else 0f
    private val tabsY get() = (if (hero != null) 150f else 196f) + heroH
    private val gridY get() = tabsY + 92f

    /** 书还不满一排时，末尾多一个「添加书」的格子，新装好的人一眼就知道下一步做什么。 */
    private val addTile get() = Prefs.filter == 0 && books.size < COLS
    private val cells get() = books.size + if (addTile) 1 else 0

    override fun onShow() = reload()
    override fun onBack() = reload()
    override fun onResume() = reload()

    fun reload(force: Boolean = false) {
        if (!force && ver == Library.version && loadedOnce) return
        ver = Library.version
        App.bg {
            val l = Library.list(Prefs.filter, Prefs.sort); val h = Library.lastRead()?.takeIf { it.state != BookRow.DONE }; val n = Library.count()
            App.ui {
                val keep = books.getOrNull(gi)?.id; books = l; hero = h; total = n
                if (!loadedOnce || zone == EMPTY || zone == HERO && h == null) { zone = if (n == 0) EMPTY else if (h != null) HERO else GRID; if (!loadedOnce) gi = 0 }
                else if (n == 0) zone = EMPTY
                if (Prefs.sort != 0 && keep != null) l.indexOfFirst { it.id == keep }.let { if (it >= 0) gi = it }
                gi = gi.coerceIn(0, maxOf(0, cells - 1)); if (zone == GRID && cells == 0) zone = TABS
                loadedOnce = true; follow(false); redraw()
            }
        }
    }

    private fun follow(anim: Boolean = true) {
        val max = maxOf(0f, gridY + ((cells + COLS - 1) / COLS) * rowH + 40 - H)
        val t = when (zone) { GRID -> { val y = gridY + (gi / COLS) * rowH; (y + rowH / 2 - H / 2 + 10).coerceIn(0f, max) }; else -> 0f }
        if (anim) scroll.to(t, 190) else scroll.set(t)
    }
    private fun focusPop() { pop.set(0f); pop.to(1f, 130) }

    override fun draw(c: Canvas) {
        c.drawColor(p.bg); val s = scroll.v
        if (total < 0) return
        val n = c.save(); c.translate(0f, -s)
        // 顶栏
        T.text(c, "灯下", M, 96f, 40f, p.ink, 700)
        var x = W - M; val clock = Fmt.clock(); x -= T.text(c, clock, x, 94f, 28f, p.sub, 400, 2) + 44
        for (k in top.indices.reversed()) { val w = T.width(top[k], 28f, 500) + 56; val on = zone == TOP && k == ti; if (on) T.pill(c, x - w, 54f, x, 114f, p.acc); T.text(c, top[k], x - w / 2, 84f + 28 * .38f, 28f, if (on) p.onAcc else p.ink, if (on) 500 else 400, 1); bar(x - w, 54f, x, 114f, s) { zone = TOP; ti = k; key(Key(K.OK)) }; x -= w + 8 }
        if (total == 0) { c.restoreToCount(n); empty(c); return }
        hero?.let { hero(c, it, s) }
        // 筛选
        x = M - 24; val ty = tabsY
        for (k in Library.FILTERS.indices) {
            val t = Library.FILTERS[k]; val w = T.width(t, 28f, 500) + 48; val on = zone == TABS && fi == k; val sel = Prefs.filter == k
            if (on) T.pill(c, x, ty - 30, x + w, ty + 30, p.acc)
            T.text(c, t, x + w / 2, ty + 28 * .38f, 28f, if (on) p.onAcc else if (sel) p.ink else p.sub, if (sel) 700 else 400, 1); bar(x, ty - 30, x + w, ty + 30, s) { zone = TABS; fi = k; applyFilter() }; x += w + 4
        }
        run { val t = "按${Library.SORTS[Prefs.sort]}排序"; val w = T.width(t, 26f, 500) + 48; val on = zone == TABS && fi == Library.FILTERS.size; val rx = W - M + 24; if (on) T.pill(c, rx - w, ty - 30, rx, ty + 30, p.acc); T.text(c, t, rx - w / 2, ty + 26 * .38f, 26f, if (on) p.onAcc else p.sub, if (on) 500 else 400, 1); bar(rx - w, ty - 30, rx, ty + 30, s) { zone = TABS; fi = Library.FILTERS.size; key(Key(K.OK)) } }
        // 书
        if (books.isEmpty()) T.text(c, "这一栏还没有书", M, gridY + 80, 28f, p.sub)
        for (k in books.indices) {
            val y = gridY + (k / COLS) * rowH; if (y - s > H || y + rowH - s < 0 || zone == GRID && k == gi) continue
            cell(c, k, y, false, s)
        }
        if (zone == GRID && gi in books.indices) cell(c, gi, gridY + (gi / COLS) * rowH, true, s)
        if (addTile) add(c, books.size, s)
        c.restoreToCount(n)
    }
    private fun bar(l: Float, t: Float, r: Float, b: Float, s: Float, f: () -> Unit) = hit(l, t - s, r, b - s, f)

    private fun hero(c: Canvas, b: BookRow, s: Float) {
        val y = 162f; val w = 226f; val h = 323f; val on = zone == HERO
        Covers.draw(c, stage, b, M, y, w, h)
        if (on) { val g = 7f; T.ring(c, M - g, y - g, M + w + g, y + h + g, 12f, 4f, p.acc) }
        val x = M + w + 60; val mw = W - x - M
        T.text(c, b.short, x, y + 62, 52f, p.ink, 700, 0, mw)
        if (b.author.isNotEmpty()) T.text(c, b.author, x, y + 116, 28f, p.sub, 400, 0, mw)
        val py = y + 180; val pw = 560f; T.round(c, x, py - 2.5f, x + pw, py + 2.5f, 2.5f, p.line); T.round(c, x, py - 2.5f, x + pw * b.progress.coerceIn(.01f, 1f), py + 2.5f, 2.5f, p.acc)
        T.text(c, "${Fmt.percent(b.progress)}${if (b.seconds >= 60) " · 已读 ${Fmt.duration(b.seconds)}" else ""} · ${Fmt.ago(b.opened)}读过", x + pw + 28, py + 9, 24f, p.sub)
        val bw = 220f; val by = y + h - 66; if (on) T.pill(c, x, by, x + bw, by + 66, p.acc) else T.ring(c, x, by, x + bw, by + 66, 33f, 2f, p.ink)
        T.text(c, "继续阅读", x + bw / 2, by + 33 + 28 * .38f, 28f, if (on) p.onAcc else p.ink, 500, 1)
        bar(M, y, W - M, y + h, s) { zone = HERO; open(b) }
    }

    private fun cell(c: Canvas, k: Int, y: Float, on: Boolean, s: Float) {
        val b = books[k]; val x = M + (k % COLS) * (cw + gap); val z = if (on) 0.035f * pop.v else 0f; val dx = cw * z; val dy = ch * z
        Covers.draw(c, stage, b, x - dx, y - dy, cw + 2 * dx, ch + 2 * dy)
        if (on) { val g = 7f; T.ring(c, x - dx - g, y - dy - g, x + cw + dx + g, y + ch + dy + g, 12f, 4f, p.acc) }
        if (b.state == BookRow.READING && b.progress > 0.002f) { val py = y + ch + 24; T.round(c, x, py - 2, x + cw, py + 2, 2f, p.line); T.round(c, x, py - 2, x + cw * b.progress.coerceIn(.02f, 1f), py + 2, 2f, p.acc) }
        val ty = y + ch + 62
        T.text(c, b.short, x, ty, 25f, p.ink, if (on) 700 else 400, 0, cw)
        val sub = if (b.state == BookRow.DONE) "读完" else b.author
        val fav = if (b.fav) "收藏 · " else ""
        T.text(c, fav + sub.ifEmpty { " " }, x, ty + 30, 20f, p.sub, 400, 0, cw)
        bar(x, y, x + cw, y + rowH, s) { if (zone == GRID && gi == k) open(b) else { zone = GRID; gi = k; focusPop(); follow() } }
    }

    private fun add(c: Canvas, k: Int, s: Float) {
        val x = M + (k % COLS) * (cw + gap); val y = gridY + (k / COLS) * rowH; val on = zone == GRID && gi == k; val cx = x + cw / 2; val cy = y + ch / 2
        T.ring(c, x, y, x + cw, y + ch, 8f, 1.5f, p.line); if (on) { val g = 7f; T.ring(c, x - g, y - g, x + cw + g, y + ch + g, 12f, 4f, p.acc) }
        val q = if (on) p.ink else p.sub; T.round(c, cx - 26, cy - 2, cx + 26, cy + 2, 2f, q); T.round(c, cx - 2, cy - 26, cx + 2, cy + 26, 2f, q)
        T.text(c, "添加书", x, y + ch + 62, 25f, p.ink, if (on) 700 else 400, 0, cw); T.text(c, "手机、电脑或 U 盘", x, y + ch + 92, 20f, p.sub, 400, 0, cw)
        bar(x, y, x + cw, y + rowH, s) { zone = GRID; gi = k; key(Key(K.OK)) }
    }
    private fun addBooks() = stage.push(ConfirmLayer(stage, "添加书", "支持 EPUB 格式", listOf("手机或电脑传书" to { transfer() }, "从 U 盘导入" to { usb() })))

    private val acts = listOf("用手机或电脑传书", "从 U 盘导入", "打开使用指南")
    private fun empty(c: Canvas) {
        T.text(c, "书架还是空的", W / 2, 400f, 52f, p.ink, 700, 1); T.text(c, "支持 EPUB 格式的电子书", W / 2, 460f, 28f, p.sub, 400, 1)
        var y = 540f; for (k in acts.indices) { val on = zone == EMPTY && ei == k; if (on) T.pill(c, W / 2 - 230, y, W / 2 + 230, y + 76, p.acc) else T.ring(c, W / 2 - 230, y, W / 2 + 230, y + 76, 38f, 1.5f, p.line); T.text(c, acts[k], W / 2, y + 38 + 30 * .38f, 30f, if (on) p.onAcc else p.ink, 500, 1); hit(W / 2 - 230, y, W / 2 + 230, y + 76) { zone = EMPTY; ei = k; key(Key(K.OK)) }; y += 100 }
    }

    private fun applyFilter() { if (fi < Library.FILTERS.size && Prefs.filter != fi) { Prefs.filter = fi; gi = 0; reload(true) } }
    private fun open(b: BookRow) { if (!b.path.exists()) { stage.toast("书籍文件不见了，请重新传一次"); return }; App.bg { val r = Library.get(b.id) ?: b; App.ui { if (stage.top === this) stage.push(ReaderLayer(stage, r)) } } }
    private fun focused() = if (zone == HERO) hero else if (zone == GRID) books.getOrNull(gi) else null

    fun transfer() = stage.push(app.dengxia.reader.transfer.TransferLayer(stage))
    fun usb() = stage.push(UsbLayer(stage))
    fun guide() { App.bg { val r = Guide.ensure(); App.ui { if (r != null) stage.push(ReaderLayer(stage, r)) else stage.toast("使用指南打不开") } } }
    private fun settings() = stage.push(Panels.settings(stage, { transfer() }, { usb() }, { guide() }, { stage.push(OnboardingLayer(stage)) }))

    override fun key(e: Key): Boolean {
        val n = cells; val gridRows = (n + COLS - 1) / COLS
        when (e.k) {
            K.BACK -> { if (e.repeat > 0) return true
                if (zone == GRID && gi >= COLS) { gi = 0; follow(); return true }
                val now = SystemClock.uptimeMillis(); if (now - lastBack < 2500) return false.also { exit() }; lastBack = now; stage.toast("再按一次返回键退出"); return true }
            K.MENU -> { if (e.repeat == 0) focused()?.let { info(it) } ?: settings(); return true }
            K.OK_LONG -> { focused()?.let { info(it) }; return true }
            K.PLAY -> { hero?.let { open(it) }; return true }
            else -> {}
        }
        when (zone) {
            TOP -> when (e.k) {
                K.LEFT -> ti = maxOf(0, ti - 1); K.RIGHT -> ti = minOf(top.size - 1, ti + 1)
                K.DOWN -> if (e.repeat == 0) { zone = if (total == 0) EMPTY else if (hero != null) HERO else TABS; follow() }
                K.OK -> when (ti) { 0 -> if (total > 0) stage.push(ShelfSearchLayer(stage)) else stage.toast("书架还是空的"); 1 -> transfer(); else -> settings() }
                else -> return false
            }
            HERO -> when (e.k) {
                K.UP -> if (e.repeat == 0) zone = TOP; K.DOWN -> { zone = if (n > 0 && e.repeat > 0) GRID else TABS; fi = Prefs.filter; follow() }
                K.OK -> hero?.let { open(it) }
                K.LEFT, K.RIGHT -> {}
                else -> return false
            }
            TABS -> when (e.k) {
                K.LEFT -> if (fi > 0) { fi--; applyFilter() }; K.RIGHT -> if (fi < Library.FILTERS.size) { fi++; applyFilter() }
                K.UP -> if (e.repeat == 0) { zone = if (hero != null) HERO else TOP; follow() }
                K.DOWN -> if (n > 0) { zone = GRID; gi = minOf(gi, n - 1) % COLS; focusPop(); follow() }
                K.OK -> if (fi == Library.FILTERS.size) { Prefs.sort = (Prefs.sort + 1) % Library.SORTS.size; gi = 0; reload(true) } else if (n > 0) { zone = GRID; gi = 0; focusPop(); follow() }
                else -> return false
            }
            GRID -> {
                val was = gi
                when (e.k) {
                    K.LEFT -> if (gi % COLS > 0) gi-- else if (gi > 0 && e.repeat == 0) gi--
                    K.RIGHT -> if (gi + 1 < n) { if (gi % COLS < COLS - 1 || e.repeat == 0) gi++ }
                    K.UP -> if (gi >= COLS) gi -= COLS else if (e.repeat == 0) { zone = TABS; fi = Prefs.filter; follow() }
                    K.DOWN -> if (gi / COLS < gridRows - 1) gi = minOf(gi + COLS, n - 1)
                    K.NEXT, K.CH_NEXT -> gi = minOf(gi + COLS * 2, n - 1)
                    K.PREV, K.CH_PREV -> gi = maxOf(gi % COLS, gi - COLS * 2)
                    K.OK -> { val b = books.getOrNull(gi); if (b != null) open(b) else if (e.repeat == 0) addBooks() }
                    else -> return false
                }
                if (gi != was) { focusPop(); follow() }
            }
            EMPTY -> when (e.k) {
                K.UP -> if (ei > 0) ei-- else { zone = TOP; ti = 1 }; K.DOWN -> ei = minOf(acts.size - 1, ei + 1)
                K.OK -> when (ei) { 0 -> transfer(); 1 -> usb(); else -> guide() }
                else -> return false
            }
        }
        return true
    }
    private fun exit() { (stage.context as? android.app.Activity)?.finish() }
    private fun info(b: BookRow) = stage.push(BookInfoLayer(stage, b.id, false))
    override fun wheel(dir: Int) { key(Key(if (dir > 0) K.DOWN else K.UP)) }
    override fun swipe(dir: Int) {}
}

/** 搜书：拼音首字母、书名、作者都能搜。 */
class ShelfSearchLayer(stage: Stage) : Layer(stage) {
    private val kb = Keyboard(this); private var all: List<BookRow> = emptyList(); private var hits: List<BookRow> = emptyList(); private val list = Lister(this, 132f); private var inList = false
    override val typing get() = true
    override fun onShow() { App.bg { val l = Library.list(0, 0); App.ui { all = l; filter(); redraw() } } }
    override fun onBack() = onShow()
    private fun filter() {
        val q = kb.text.trim().lowercase().replace(" ", "")
        hits = if (q.isEmpty()) all else all.mapNotNull { b ->
            val t = b.title; val r = when { b.key.startsWith(q) || t.lowercase().startsWith(q) -> 0; app.dengxia.reader.data.Pinyin.contains(t, q) -> 1; b.authorKey.startsWith(q) -> 2; app.dengxia.reader.data.Pinyin.contains(b.author, q) -> 3; else -> -1 }
            if (r < 0) null else r to b
        }.sortedBy { it.first }.map { it.second }
        list.reset(hits.size)
    }
    override fun draw(c: Canvas) {
        c.drawColor(p.bg); T.text(c, "找书", 96f, 108f, 44f, p.ink, 700)
        val q = kb.text; if (q.isEmpty()) T.text(c, "书名或作者的拼音首字母", 96f, 196f, 30f, p.sub) else T.text(c, q, 96f, 198f, 40f, p.ink, 500, 0, 570f)
        T.rect(c, 96f, 224f, 672f, 226f, p.line); kb.draw(c, 96f, 262f, !inList)
        val x = 800f; val w = W - x - 96
        if (hits.isEmpty()) { T.text(c, "没有找到", x, 198f, 30f, p.sub); return }
        T.text(c, if (q.isEmpty()) "最近" else "${hits.size} 本", x, 106f, 26f, p.sub)
        list.draw(c, x - 24, 140f, w + 34, H - 170) { i, y, o ->
            val b = hits[i]; val on = o && inList; if (on) T.round(c, x - 24, y + 4, x + w + 10, y + 128, 24f, p.acc)
            Covers.draw(c, stage, b, x, y + 16, 70f, 100f)
            T.text(c, b.title, x + 100, y + 60, 30f, if (on) p.onAcc else p.ink, 500, 0, w - 120); T.text(c, listOf(b.author, if (b.state == BookRow.READING) "读到 ${Fmt.percent(b.progress)}" else if (b.state == BookRow.DONE) "读完" else "").filter { it.isNotEmpty() }.joinToString(" · "), x + 100, y + 98, 22f, if (on) Theme.mix(p.acc, p.onAcc, .72f) else p.sub, 400, 0, w - 120)
        }
    }
    override fun key(e: Key): Boolean {
        if (e.k == K.BACK) return false
        if (!inList || e.k == K.CHAR || e.k == K.DEL) { inList = false; when (kb.key(e)) { 1 -> if (hits.isNotEmpty()) inList = true; 4 -> filter(); 5 -> TextInput.ask(stage, "找书", kb.text) { kb.text = it.trim(); filter(); redraw() } }; return true }
        when (e.k) {
            K.LEFT -> inList = false; K.UP -> list.step(-1, e.repeat); K.DOWN -> list.step(1, e.repeat)
            K.OK -> hits.getOrNull(list.i)?.let { b -> App.bg { val r = Library.get(b.id) ?: b; App.ui { if (stage.top === this) stage.push(ReaderLayer(stage, r)) } } }
            K.MENU -> hits.getOrNull(list.i)?.let { stage.push(BookInfoLayer(stage, it.id, false)) }
            else -> {}
        }
        return true
    }
}

/** 书籍详情。inside 为真表示从阅读页打开，只看信息。 */
class BookInfoLayer(stage: Stage, private val id: Long, private val inside: Boolean) : Layer(stage) {
    private var b: BookRow? = null; private var marks = 0; private var i = 0
    private var desc = emptyList<String>(); private val scroll = Anim(stage); private val view = 400f; private var room = 300f; private val fade = Paint()
    override fun onShow() = load()
    override fun onBack() = load()
    private fun load() { App.bg { val r = Library.get(id); val m = if (r != null) Library.marks(id).size else 0; App.ui { if (r == null) { close(); return@ui }; b = r; marks = m; desc = if (r.desc.isBlank()) emptyList() else T.wrap(r.desc.trim().replace(Regex("\\n{2,}"), "\n"), 26f, 400, W - 720f - 96); redraw() } } }
    private fun acts(b: BookRow): List<Pair<String, () -> Unit>> = if (inside) listOf("返回" to { close() }) else listOf(
        (if (b.state == BookRow.READING) "继续阅读" else if (b.state == BookRow.DONE) "重新读" else "开始阅读") to { close(); stage.push(ReaderLayer(stage, b)) },
        (if (b.fav) "取消收藏" else "收藏") to { App.write { Library.setFav(id, !b.fav); App.ui { load() } } },
        (if (b.state == BookRow.DONE) "标为未读" else "标为读完") to { App.write { Library.setState(id, if (b.state == BookRow.DONE) BookRow.NEW else BookRow.DONE); App.ui { load() } } },
        "删除" to { stage.push(ConfirmLayer(stage, "删除《${b.short}》？", "书籍文件、阅读进度、书签和划线都会删除，不能恢复。" + (if (marks > 0) "\n这本书有 $marks 条划线，可以先在传书网页里导出。" else ""), listOf("删除" to { App.write { Library.delete(b); App.ui { Covers.forget(id); close(); stage.toast("已删除") } } }, "取消" to {}), 1)) },
    )
    override fun draw(c: Canvas) {
        c.drawColor(p.bg); val b = b ?: return; val x = 620f
        Covers.draw(c, stage, b, 140f, 150f, 380f, 543f)
        var y = 206f; for (l in T.wrap(b.title, 48f, 700, W - x - 120, 2)) { T.text(c, l, x, y, 48f, p.ink, 700); y += 66 }
        T.text(c, listOf(b.author, b.publisher).filter { it.isNotEmpty() }.joinToString("   "), x, y, 28f, p.sub, 400, 0, W - x - 120); y += 60
        T.text(c, listOfNotNull(Fmt.size(b.size), if (b.state == BookRow.DONE) "读完" else if (b.progress > 0) "读到 ${Fmt.percent(b.progress)}" else "还没开始读", if (b.seconds >= 60) "已读 ${Fmt.duration(b.seconds)}" else null, if (marks > 0) "$marks 条划线" else null).joinToString(" · "), x, y, 26f, p.ink); y += 44
        val end = y + minOf(view, 820f - y); room = end - y - 40; val n = c.save(); c.clipRect(x, y, W, end); T.lines(c, desc, x, y + 40 - scroll.v, 26f, 43f, p.sub); c.restoreToCount(n)
        // 下面还有内容时，末行渐隐，提示可以往下翻
        if (scroll.v < desc.size * 43f - room - 4) { fade.shader = LinearGradient(0f, end - 90, 0f, end, p.bg and 0xFFFFFF, p.bg, Shader.TileMode.CLAMP); c.drawRect(x, end - 90, W, end + 1, fade) }
        var bx = x; val by = 884f
        for ((k, a) in acts(b).withIndex()) { val w = T.width(a.first, 28f, 500) + 76; val on = k == i; if (on) T.pill(c, bx, by, bx + w, by + 66, p.acc) else T.ring(c, bx, by, bx + w, by + 66, 33f, 1.5f, p.line); T.text(c, a.first, bx + w / 2, by + 33 + 28 * .38f, 28f, if (on) p.onAcc else p.ink, 500, 1); hit(bx, by, bx + w, by + 66) { i = k; key(Key(K.OK)) }; bx += w + 18 }
    }
    override fun key(e: Key): Boolean {
        val b = b ?: return e.k != K.BACK
        when (e.k) {
            K.LEFT -> i = maxOf(0, i - 1); K.RIGHT -> i = minOf(acts(b).size - 1, i + 1)
            K.DOWN -> { val m = maxOf(0f, desc.size * 43f - room); if (scroll.target < m) scroll.to(minOf(m, scroll.target + 129), 140) }
            K.UP -> if (scroll.target > 0) scroll.to(maxOf(0f, scroll.target - 129), 140)
            K.OK -> if (e.repeat == 0) acts(b)[i].second()
            K.BACK -> return false
            else -> {}
        }
        return true
    }
}
