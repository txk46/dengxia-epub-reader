package app.dengxia.reader.reader

import android.graphics.Bitmap
import android.graphics.RectF
import android.os.Process
import app.dengxia.core.epub.BookException
import app.dengxia.core.epub.EpubBook
import app.dengxia.core.html.*
import app.dengxia.core.layout.*
import app.dengxia.reader.App
import app.dengxia.reader.Logs
import app.dengxia.reader.data.*
import app.dengxia.reader.ui.Theme
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** 一屏画好的内容。 */
class Shot(@JvmField val sp: Spread, @JvmField val bmp: Bitmap, @JvmField val gen: Int, @JvmField val toc: Int, @JvmField val percent: Float) {
    /** 本屏的注释、链接、图片，画好之后再补上。 */
    @JvmField var extras: Extras? = null
}
class LinkHit(@JvmField var rects: List<RectF>, @JvmField val text: String, @JvmField val target: Pos)
class Extras(@JvmField val notes: List<EpubBook.NoteRef>, @JvmField val links: List<LinkHit>, @JvmField val images: List<String>)
class Sentence(@JvmField val start: Int, @JvmField val end: Int, @JvmField val text: String, @JvmField val rects: List<RectF>)

/**
 * 一本书的阅读引擎：后台排版、提前画好前后页、统计页数。
 * 所有公开方法都在界面线程调用，结果也回到界面线程。
 */
class Engine(val row: BookRow, private val host: Host) {
    interface Host {
        /** 画面更新。dir:1 向后翻，-1 向前翻，0 跳转或重排。 */
        fun onShot(dir: Int)
        fun onExtras()
        /** 翻到头了。 */
        fun onEdge(dir: Int)
        fun onCounts()
        fun onFail(msg: String)
    }

    private val exec = Executors.newSingleThreadExecutor { r -> Thread({ Process.setThreadPriority(Process.THREAD_PRIORITY_DISPLAY); r.run() }, "reader") }
    private val counter = Executors.newSingleThreadExecutor { r -> Thread({ Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND + 2); r.run() }, "counter") }

    lateinit var book: EpubBook private set
    lateinit var weights: Weights private set
    @Volatile var opened = false; private set
    @Volatile private var closed = false
    private var metrics = BookMetrics()
    private var bookFonts: BookFonts? = null
    private lateinit var images: ImageStore

    // 阅读线程
    private var geoW: Geo? = null
    private var layouter: Layouter? = null
    private var renderer: PageRenderer? = null
    private val units = object : LinkedHashMap<Long, PageUnit>(8, 0.75f, true) { override fun removeEldestEntry(e: MutableMap.MutableEntry<Long, PageUnit>) = size > 6 }
    @Volatile private var marks: List<Mark> = emptyList()
    private val pool = ArrayDeque<Bitmap>()

    // 界面线程
    @Volatile private var gen = 0
    var cur: Shot? = null; private set
    private var next: Shot? = null; private var prev: Shot? = null
    private var owed = 0; private var busy = false
    /** 重排时要守住的位置。只有主动翻页、跳转才会改，反复调字号不会漂移。 */
    var anchor = Pos(row.spine, row.offset); private set
    /** 打开前指定起始位置（从划线、书签列表直接进书时用）。 */
    fun startAt(p: Pos) { anchor = p }
    var geo: Geo? = null; private set
    var counts: Counts? = null; private set
    val toc: List<app.dengxia.core.epub.TocEntry> get() = tocList
    private var tocList: List<app.dengxia.core.epub.TocEntry> = emptyList()

    private fun job(f: () -> Unit) {
        if (closed) return
        try { exec.execute { if (!closed) try { f() } catch (e: Throwable) { Logs.e("阅读线程出错 书=${row.id}", e); if (e is OutOfMemoryError) { units.clear(); images.clear(); book.trim() }; App.ui { busy = false; if (cur == null) host.onFail(if (e is OutOfMemoryError) "内存不够，打不开这本书" else "打开失败：${e.message ?: e.javaClass.simpleName}") } } } } catch (_: java.util.concurrent.RejectedExecutionException) {}
    }

    // ---------- 打开与重排 ----------

    fun open(w: Int, h: Int) {
        val g = Geo.of(w, h); geo = g; val my = ++gen; val t0 = System.nanoTime()
        job {
            try {
                book = EpubBook.open(row.path)
            } catch (e: BookException) { App.ui { host.onFail(e.message ?: "打不开这本书") }; return@job }
            weights = Weights(book); images = ImageStore(book)
            metrics = Library.metricsOf(row.metrics) ?: BookMetrics.of(book.spine.indices.sortedByDescending { book.spine[it].size }.take(3).map { book.section(it) }, book.meta.language)
            val small = book.spine.sumOf { it.size } < 3_000_000
            if (small && book.repairToc()) Logs.i("原书目录有误，已按正文修正 ${row.id}：${book.toc.size} 条")
            tocList = book.toc.ifEmpty { if (small) book.buildTocFromHeadings() else emptyList() }
            marks = Library.marks(row.id)
            setup(g); opened = true
            val sp = locate(anchor.spine.coerceIn(0, book.spine.size - 1), anchor.offset) ?: throw IllegalStateException("这本书没有可显示的内容")
            val shot = render(sp, my)
            Logs.i("打开 ${row.id} 用时 ${(System.nanoTime() - t0) / 1_000_000}ms 章节 ${book.spine.size} 本章 ${sp.unit.section.length} 字")
            App.ui { if (my == gen && !closed) { show(shot, 0); anchor = Pos(sp.unit.spine, maxOf(anchor.offset, sp.start).coerceAtMost(maxOf(sp.start, sp.end - 1))); App.main.postDelayed({ count() }, 900) } }
        }
    }

    private fun setup(g: Geo) {
        if (g.fonts.third && bookFonts == null) bookFonts = extractFonts()
        val m = AndroidMeasurer(FontChoice(g.fonts.first, g.fonts.second, if (g.fonts.third) bookFonts else null))
        geoW = g; layouter = Layouter(g.cfg, metrics, m); renderer = PageRenderer(book, g, metrics, m, images); units.clear()
    }

    private var relayoutAt: Runnable? = null
    /** 版式设置变了：重新排版，保持当前位置。连续调节时稍等一下再排。 */
    fun relayout(w: Int, h: Int, wait: Long = 0) {
        relayoutAt?.let { App.main.removeCallbacks(it) }
        val r = Runnable {
            relayoutAt = null
            if (!opened) return@Runnable
            val g = Geo.of(w, h); geo = g; val my = ++gen; val a = anchor; counts = null; owed = 0
            job { if (my != gen) return@job; setup(g); val sp = locate(a.spine, a.offset) ?: return@job; if (my != gen) return@job; val shot = render(sp, my); App.ui { if (my == gen) { show(shot, 0); count() } else recycle(shot) } }
        }
        relayoutAt = r; if (wait > 0) App.main.postDelayed(r, wait) else r.run()
    }

    /** 配色或划线变了：版面不动，只重画。 */
    fun repaint() {
        val c = cur ?: return; val my = ++gen; owed = 0
        job { val shot = render(c.sp, my); shot.extras = c.extras; App.ui { if (my == gen) show(shot, 0) else recycle(shot) } }
    }

    fun reloadMarks() { job { marks = Library.marks(row.id); App.ui { repaint() } } }

    // ---------- 翻页 ----------

    fun turn(dir: Int) {
        if (cur == null) return
        val ready = if (dir > 0) next else prev
        if (owed == 0 && !busy && ready != null && ready.gen == gen) {
            val old = cur!!
            val drop: Shot?
            if (dir > 0) { drop = prev; prev = old; next = null } else { drop = next; next = old; prev = null }
            cur = ready; drop?.let { recycle(it) }; anchor = ready.sp.pos; host.onShot(dir); prefetch(); extras(ready)
            return
        }
        owed += dir; pump()
    }

    private fun pump() {
        if (busy || owed == 0) return
        val from = cur ?: return; val n = owed; owed = 0; busy = true; val my = gen
        job {
            var s = from.sp; val d = if (n > 0) 1 else -1; var k = 0
            while (k != n) { s = neighbor(s, d) ?: break; k += d }
            val shot = if (k != 0) render(s, my) else null
            App.ui {
                busy = false
                if (my == gen) { if (shot != null) { anchor = shot.sp.pos; show(shot, d) } else host.onEdge(d) } else shot?.let { recycle(it) }
                pump()
            }
        }
    }

    fun go(p: Pos) {
        if (!opened) return
        val my = ++gen; owed = 0; busy = false; anchor = p
        job { val sp = locate(p.spine.coerceIn(0, book.spine.size - 1), p.offset) ?: return@job; val shot = render(sp, my); App.ui { if (my == gen) show(shot, 0) else recycle(shot) } }
    }

    fun goToc(e: app.dengxia.core.epub.TocEntry) = goAt(e.spine) { e.at(it) }
    fun goAnchor(spine: Int, fragment: String?) = goAt(spine) { if (fragment == null) 0 else it.anchors[fragment]?.start ?: 0 }
    private fun goAt(spine: Int, at: (Section) -> Int) {
        if (!opened) return
        val my = ++gen; owed = 0; busy = false
        job { val o = at(book.section(spine)); val sp = locate(spine, o) ?: return@job; val shot = render(sp, my); App.ui { if (my == gen) { anchor = Pos(spine, o); show(shot, 0) } else recycle(shot) } }
    }
    fun goPercent(p: Float) {
        if (!opened) return
        val my = ++gen; owed = 0; busy = false
        job { val (i, f) = weights.locate(p); val s = book.section(i); val sp = locate(i, (s.length * f).toInt()) ?: return@job; val shot = render(sp, my); App.ui { if (my == gen) { anchor = sp.pos; show(shot, 0) } else recycle(shot) } }
    }

    /** 跳到第 n 页（从 1 数起），需要页数统计完成。 */
    fun goPage(n: Int) {
        val c = counts ?: return; val (sp, ch, pg) = c.locate(n); val my = ++gen; owed = 0; busy = false
        job { val u = unit(sp, ch); if (u.pages.isEmpty()) return@job; val s = Spread(u, u.spreadAt(u.pages[pg.coerceIn(0, u.pages.size - 1)].start)); val shot = render(s, my); App.ui { if (my == gen) { anchor = s.pos; show(shot, 0) } else recycle(shot) } }
    }

    private fun show(s: Shot, dir: Int) {
        val drop = listOfNotNull(next, prev, last); next = null; prev = null; last = cur; cur = s
        for (d in drop) recycle(d)
        host.onShot(dir); prefetch(); extras(s)
    }
    /** 上一屏留着做翻页动画，下次换页时再回收。 */
    private var last: Shot? = null

    private fun prefetch() {
        val base = cur ?: return; val my = gen
        for (d in intArrayOf(1, -1)) {
            if ((if (d > 0) next else prev) != null) continue
            job {
                if (my != gen || cur !== base) return@job
                val s = neighbor(base.sp, d) ?: return@job; val shot = render(s, my)
                App.ui { if (my == gen && cur === base && (if (d > 0) next else prev) == null) { if (d > 0) next = shot else prev = shot } else recycle(shot) }
            }
        }
    }

    // ---------- 阅读线程内的排版与绘制 ----------

    private fun unit(spine: Int, chunk: Int): PageUnit {
        val k = spine.toLong() shl 20 or chunk.toLong()
        units[k]?.let { return it }
        val s = book.section(spine); val cs = Layouter.chunks(s); val c = chunk.coerceIn(0, cs.size - 1)
        val pages = if (s.blocks.isEmpty()) emptyList() else layouter!!.layout(s, cs[c], if (c + 1 < cs.size) cs[c + 1] else s.blocks.size)
        return PageUnit(spine, c, cs.size, s, pages, geoW!!.double).also { units[k] = it }
    }

    private fun locate(spine: Int, offset: Int): Spread? {
        val s = book.section(spine); val cs = Layouter.chunks(s); var c = 0
        if (s.blocks.isNotEmpty()) while (c + 1 < cs.size && s.blocks[cs[c + 1]].start <= offset) c++
        val u = unit(spine, c)
        if (u.pages.isNotEmpty()) return Spread(u, u.spreadAt(offset))
        // 空白文件：往后找，再往前找
        for (i in spine + 1 until book.spine.size) { val v = unit(i, 0); if (v.pages.isNotEmpty()) return Spread(v, 0) }
        for (i in spine - 1 downTo 0) { val v = unit(i, 0); if (v.pages.isNotEmpty()) return Spread(v, 0) }
        return null
    }

    private fun neighbor(s: Spread, d: Int): Spread? {
        val u = s.unit
        if (d > 0) {
            if (s.i + 1 < u.first.size) return Spread(u, s.i + 1)
            if (u.chunk + 1 < u.chunks) { val v = unit(u.spine, u.chunk + 1); if (v.pages.isNotEmpty()) return Spread(v, 0) }
            for (i in u.spine + 1 until book.spine.size) if (book.spine[i].linear) { val v = unit(i, 0); if (v.pages.isNotEmpty()) return Spread(v, 0) }
        } else {
            if (s.i > 0) return Spread(u, s.i - 1)
            if (u.chunk > 0) { val v = unit(u.spine, u.chunk - 1); if (v.pages.isNotEmpty()) return Spread(v, v.first.size - 1) }
            for (i in u.spine - 1 downTo 0) if (book.spine[i].linear) { val n = Layouter.chunks(book.section(i)).size; val v = unit(i, n - 1); if (v.pages.isNotEmpty()) return Spread(v, v.first.size - 1) }
        }
        return null
    }

    private fun render(sp: Spread, my: Int): Shot {
        val g = geoW!!
        val bmp = synchronized(pool) { pool.removeLastOrNull() }?.takeIf { !it.isRecycled && it.width == g.w && it.height == g.h } ?: Bitmap.createBitmap(g.w, g.h, Bitmap.Config.ARGB_8888)
        bmp.setHasAlpha(false)
        renderer!!.draw(bmp, sp, Theme.p, marks.filter { it.spine == sp.unit.spine })
        bmp.prepareToDraw()
        return Shot(sp, bmp, my, chapterAt(sp), weights.percent(sp.unit.spine, if (atEnd(sp)) sp.unit.section.length else sp.start, sp.unit.section.length))
    }
    private fun atEnd(sp: Spread) = sp.unit.spine == book.spine.size - 1 && sp.unit.chunk == sp.unit.chunks - 1 && sp.i == sp.unit.first.size - 1

    private fun recycle(s: Shot) { if (s === cur || s === next || s === prev || s === last) return; synchronized(pool) { if (pool.size < 2 && s.bmp !in pool) pool.add(s.bmp) } }

    /** 当前屏属于哪个目录条目。 */
    private fun chapterAt(sp: Spread): Int {
        var best = -1
        for ((i, e) in tocList.withIndex()) {
            if (e.spine > sp.unit.spine) { if (best >= 0) break else continue }
            if (e.spine < sp.unit.spine) { best = i; continue }
            if (e.at(sp.unit.section) < sp.end) best = i
        }
        return best
    }

    // ---------- 注释、链接、图片、句子 ----------

    private fun extras(s: Shot) {
        if (s.extras != null) { host.onExtras(); return }
        job {
            if (cur !== s) return@job
            val notes = ArrayList<EpubBook.NoteRef>(); val links = ArrayList<LinkHit>(); val pics = ArrayList<String>(); val g = geoW!!; val r = renderer!!; val seen = HashSet<Link>(); val hits = HashMap<Link, LinkHit>()
            val u = g.u
            for ((k, p) in s.sp.pages.withIndex()) {
                val here = HashSet<Link>()
                fun boxes(a: Int, b: Int) = r.rectsOf(p, a, b).onEach { it.offset(g.colX[minOf(k, g.colX.size - 1)], g.top) }
                for (i in p.images) if (i.w > 150 * u && i.h > 100 * u || p.single) pics.add(i.img.src)
                for (l in p.lines) for (x in l.para.links) {
                    if (x.start >= l.end || x.end <= l.start || !here.add(x)) continue
                    // 跨到右边一栏的链接，把后半截也圈上
                    if (!seen.add(x)) { hits[x]?.let { h -> h.rects = h.rects + boxes(l.para.start + x.start, l.para.start + x.end) }; continue }
                    val n = try { if (x.start >= l.start) book.note(s.sp.unit.spine, l.para, x) else null } catch (e: Exception) { null }
                    if (n != null) { notes.add(n); continue }
                    val t = book.target(s.sp.unit.spine, x.href) ?: continue
                    val o = if (t.fragment == null) 0 else -1
                    links.add(LinkHit(boxes(l.para.start + x.start, l.para.start + x.end), String(l.para.text, x.start, x.end - x.start), Pos(t.spine, o)).also { hits[x] = it; if (o < 0) frag[it] = t.fragment!! })
                }
                for (l in p.lines) { val para = l.para; for (k in para.runAt.indices) {
                    val st = para.runStyle[k]; val a = para.runAt[k]; if (st.shift != 1 || st.inLink || a < l.start || a >= l.end) continue
                    val b = if (k + 1 < para.runAt.size) para.runAt[k + 1] else para.text.size
                    if (b - a <= 6) book.looseNote(s.sp.unit.section, para, a, b)?.let { notes.add(it) }
                } }
                for (i in p.images) i.link?.let { x -> if (seen.add(x)) book.target(s.sp.unit.spine, x.href)?.let { t -> val ox = g.colX[minOf(k, g.colX.size - 1)]; links.add(LinkHit(listOf(RectF(ox + i.x, g.top + i.y, ox + i.x + i.w, g.top + i.y + i.h)), "图片", Pos(t.spine, if (t.fragment == null) 0 else -1)).also { h -> if (t.fragment != null) frag[h] = t.fragment!! }) } }
            }
            val e = Extras(notes, links, pics.distinct())
            App.ui { s.extras = e; if (cur === s) host.onExtras() }
        }
    }
    private val frag = java.util.WeakHashMap<LinkHit, String>()
    fun follow(l: LinkHit) = goAnchor(l.target.spine, frag[l])

    /** 把当前屏拆成句子，供遥控器选句划线。 */
    fun sentences(cb: (List<Sentence>) -> Unit) {
        val s = cur ?: return
        job {
            val g = geoW!!; val r = renderer!!; val out = ArrayList<Sentence>(); val done = HashSet<ParaBlock>()
            for (p in s.sp.pages) for (l in p.lines) {
                val para = l.para; if (!done.add(para)) continue
                for ((a, b) in split(para.text)) {
                    val x = para.start + a; val y = para.start + b
                    if (y <= s.sp.start || x >= s.sp.end) continue
                    val rs = ArrayList<RectF>()
                    for ((k, q) in s.sp.pages.withIndex()) for (z in r.rectsOf(q, x, y)) { z.offset(g.colX[minOf(k, g.colX.size - 1)], g.top); rs.add(z) }
                    if (rs.isNotEmpty()) out.add(Sentence(x, y, String(para.text, a, b - a).replace(OBJ.toString(), "").trim(), rs))
                }
            }
            App.ui { cb(out) }
        }
    }

    private fun split(t: CharArray): List<Pair<Int, Int>> {
        val out = ArrayList<Pair<Int, Int>>(); var s = 0; var i = 0
        while (s < t.size && t[s].isWhitespace()) s++
        while (i < t.size) {
            val c = t[i]
            val end = c == '\u3002' || c == '\uFF01' || c == '\uFF1F' || c == '\n' || c == '!' || c == '?' || c == '\u2026' && (i + 1 >= t.size || t[i + 1] != '\u2026') && i > 0 && t[i - 1] == '\u2026' ||
                c == '.' && i + 1 < t.size && t[i + 1] == ' ' && (i < 3 || !(t[i - 1].isUpperCase() && !t[i - 2].isLetter()) && !abbr(t, i))
            if (end) {
                i++
                while (i < t.size && t[i] in "\u201D\u2019\u300D\u300F\uFF09)\"'\uFF01\uFF1F!?") i++
                if (i - s > 1) out.add(s to i)
                while (i < t.size && t[i].isWhitespace()) i++
                s = i
            } else i++
        }
        if (t.size - s > 0 && (s until t.size).any { !t[it].isWhitespace() }) out.add(s to t.size)
        return out
    }
    private fun abbr(t: CharArray, i: Int): Boolean { var a = i; while (a > 0 && t[a - 1].isLetter()) a--; val w = String(t, a, i - a); return w in setOf("Mr", "Mrs", "Ms", "Dr", "St", "vs", "etc", "No", "Prof", "Jr", "Sr") }

    /** 取一段原文，书签和划线列表里显示用。 */
    fun snippet(cb: (String) -> Unit) { val s = cur ?: return; job { val t = s.sp.unit.section.plainText(s.sp.start, minOf(s.sp.end, s.sp.start + 160)).replace('\n', ' ').trim().take(80); App.ui { cb(t) } } }

    /** 当前屏的正文字数，自动翻页按它算时间。 */
    fun charsOnScreen(): Int { val s = cur ?: return 0; var n = 0; for (p in s.sp.pages) for (l in p.lines) n += if (metrics.cjk) l.end - l.start else (l.end - l.start) * 2 / 5; return n + (if (s.sp.pages.any { it.images.isNotEmpty() }) 60 else 0) }

    // ---------- 统计全书页数 ----------

    private fun count() {
        if (closed || !opened) return
        val g = geo ?: return; val my = gen; val key = g.key; val met = metrics; val bf = bookFonts; val toc = tocList
        try { counter.execute {
            try {
                Library.counts(row.id, key)?.let { Counts.from(it) }?.let { c -> if (c.units.size == book.spine.size && c.tocPage.size == toc.size) { App.ui { if (geo === g) { counts = c; host.onCounts() } }; return@execute } }
                val t0 = System.nanoTime(); val lay = Layouter(g.cfg, met, AndroidMeasurer(FontChoice(g.fonts.first, g.fonts.second, if (g.fonts.third) bf else null)))
                val res = Array(book.spine.size) { IntArray(0) }; val tp = IntArray(toc.size); var base = 0
                for (i in book.spine.indices) {
                    if (closed || geo !== g) return@execute
                    val s = book.parse(i); val cs = Layouter.chunks(s); val n = IntArray(cs.size); val here = toc.indices.filter { toc[it].spine == i }; val at = IntArray(here.size) { k -> toc[here[k]].at(s) }
                    var acc = 0
                    if (s.blocks.isNotEmpty()) for (c in cs.indices) {
                        if (closed || geo !== g) return@execute
                        val pages = lay.layout(s, cs[c], if (c + 1 < cs.size) cs[c + 1] else s.blocks.size, false); n[c] = pages.size
                        val from = if (c == 0) 0 else s.blocks[cs[c]].start
                        for (k in here.indices) if (at[k] >= from) tp[here[k]] = base + acc + Layouter.pageOf(pages, at[k]) + 1
                        acc += pages.size
                    }
                    res[i] = n; base += acc
                }
                val c = Counts(res, tp); Library.saveCounts(row.id, key, c.toBytes())
                Logs.i("统计页数 ${row.id}:${c.total} 页，用时 ${(System.nanoTime() - t0) / 1_000_000}ms")
                App.ui { if (geo === g && !closed) { counts = c; host.onCounts() } }
            } catch (e: Throwable) { if (!closed) Logs.e("统计页数失败 ${row.id}", e) }
        } } catch (_: java.util.concurrent.RejectedExecutionException) {}
    }

    // ---------- 全文搜索 ----------

    class Found(val pos: Pos, val end: Int, val text: String, val from: Int, val to: Int, val toc: Int)
    private var searchStop: AtomicBoolean? = null
    /** 逐章搜索，找到就回报。拼音首字母和原文都能匹配。 */
    fun search(q0: String, cb: (List<Found>, Boolean) -> Unit) {
        searchStop?.set(true); val stop = AtomicBoolean(false); searchStop = stop
        val q = q0.trim().lowercase(); if (q.isEmpty()) return
        Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_DEFAULT)
            val all = ArrayList<Found>(); val first = q[0]; val latin = q.all { it in 'a'..'z' || it == ' ' }
            try {
                for (i in book.spine.indices) {
                    if (stop.get() || closed) return@Thread
                    val s = book.parse(i); val batch = ArrayList<Found>()
                    s.forEachPara { p ->
                        if (p.blank || all.size + batch.size >= 800) return@forEachPara
                        val t = p.text; val cs = java.nio.CharBuffer.wrap(t); var k = 0
                        while (k < t.size) {
                            if (Pinyin.match(t[k], first)) {
                                // 西文按词首匹配，避免搜 the 命中 other 这类
                                val ok = !latin || t[k].code >= 0x3400 || k == 0 || !t[k - 1].isLetter() || t[k - 1].code >= 0x3400
                                val e = if (ok) Pinyin.matchAt(cs, k, q) else -1
                                if (e > 0) {
                                    val a = maxOf(0, k - 16); val b = minOf(t.size, e + 34); val pre = if (a > 0) "\u2026" else ""
                                    val str = pre + String(t, a, b - a).replace('\n', ' ').replace(OBJ, ' ') + (if (b < t.size) "\u2026" else "")
                                    batch.add(Found(Pos(i, p.start + k), p.start + e, str, pre.length + k - a, pre.length + e - a, tocOf(i, p.start + k, s)))
                                    k = e; if (all.size + batch.size >= 800) break; continue
                                }
                            }
                            k++
                        }
                    }
                    if (batch.isNotEmpty()) { all.addAll(batch); val snap = ArrayList(all); App.ui { if (!stop.get()) cb(snap, false) } }
                    if (all.size >= 800) break
                }
                App.ui { if (!stop.get()) cb(all, true) }
            } catch (e: Throwable) { Logs.e("搜索失败", e); App.ui { if (!stop.get()) cb(all, true) } }
        }, "search").start()
    }
    fun stopSearch() { searchStop?.set(true) }
    private fun tocOf(spine: Int, off: Int, s: Section): Int { var b = -1; for ((i, e) in tocList.withIndex()) { if (e.spine < spine) b = i else if (e.spine == spine) { if (e.at(s) <= off) b = i } else if (b >= 0) break }; return b }

    /** 搜索命中的短语在当前屏上的位置。 */
    fun rectsFor(spine: Int, a: Int, b: Int, cb: (List<RectF>) -> Unit) {
        val s = cur ?: return
        job { if (s.sp.unit.spine != spine) return@job; val g = geoW!!; val out = ArrayList<RectF>(); for ((k, p) in s.sp.pages.withIndex()) for (z in renderer!!.rectsOf(p, a, b)) { z.offset(g.colX[minOf(k, g.colX.size - 1)], g.top); out.add(z) }; App.ui { cb(out) } }
    }

    // ---------- 其他 ----------

    fun picture(path: String, w: Int, h: Int, cb: (ImageStore.Pic?) -> Unit) { job { val p = images.get(path, w, h); App.ui { cb(p) } } }

    /** 书里有没有自带字体。 */
    fun hasFonts(cb: (Boolean) -> Unit) { job { val r = try { book.fontFaces().isNotEmpty() } catch (e: Exception) { false }; App.ui { cb(r) } } }

    private fun extractFonts(): BookFonts {
        val dir = File(App.ctx.cacheDir, "bookfonts/${row.id}").apply { mkdirs() }; val m = HashMap<String, File>()
        try {
            for ((i, f) in book.fontFaces().withIndex()) {
                val out = File(dir, "$i.ttf")
                if (!out.exists()) { val b = book.bytes(f.src) ?: continue; out.writeBytes(b) }
                if (!Faces.valid(out)) { Logs.i("书内字体无法使用：${f.src}"); continue }
                m["${f.family.trim().trim('"', '\'').lowercase()}/${f.weight >= 600}/${f.italic}"] = out
            }
        } catch (e: Throwable) { Logs.e("读取书内字体失败", e) }
        return BookFonts(m)
    }

    fun lowMemory() { if (opened) job { images.clear() }; next = null; prev = null; synchronized(pool) { pool.clear() } }

    /** 退得快的时候，退场动画还没完、整个界面又要关，会叫两次。 */
    fun close() {
        if (closed) return
        closed = true; gen++; stopSearch()
        exec.execute { try { if (opened) book.close() } catch (_: Throwable) {} }
        exec.shutdown(); counter.shutdownNow()
    }
}
