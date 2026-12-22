package app.dengxia.reader.reader

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import app.dengxia.reader.App
import app.dengxia.reader.Logs
import app.dengxia.reader.data.*
import app.dengxia.reader.ui.*

/** 阅读页。 */
class ReaderLayer(stage: Stage, val row: BookRow, start: Pos? = null) : Layer(stage), Engine.Host {
    override val longOk get() = cur != null
    override val volumeKeys get() = true

    val engine = Engine(row, this)
    val cur get() = engine.cur
    private var old: Shot? = null
    private var dir = 0
    private val turn = Anim(stage, 1f)
    private var error: String? = null
    private val openedAt = SystemClock.uptimeMillis()
    private var fast = false
    private val fade = Paint(); private val shade = Paint(); private val meter = TurnMeter()

    /** 跳转前的位置，可以一键回去。 */
    var back: Pos? = null; private set
    private var backFresh = false
    var marks: List<Mark> = emptyList(); private set
    var bookmarks: List<Bookmark> = emptyList(); private set
    private var flash: List<RectF> = emptyList()
    private val flashA = Anim(stage)

    init { if (start != null) engine.startAt(start) }

    override fun onShow() { engine.open(stage.width, stage.height); Prefs.lastBook = row.id; loadMarks(); tick(); Logs.i("阅读 ${row.id} 画面 ${stage.width}x${stage.height}") }

    override fun onHide() {
        meter.report(row.id); saveNow(); flushStats(); stopAuto(); sleepAt = 0; App.main.removeCallbacks(ticker); App.main.removeCallbacks(saver); App.main.removeCallbacks(hidePill)
        engine.close()
    }
    override fun onPause() { if (cur != null) { saveNow(); flushStats() }; pauseAuto() }
    override fun onResume() { shownAt = SystemClock.elapsedRealtime() }
    override fun onTheme() { if (stage.width != engine.geo?.w || stage.height != engine.geo?.h) engine.relayout(stage.width, stage.height) else engine.repaint() }
    override fun onBack() { redraw() }

    fun loadMarks() { App.bg { val m = Library.marks(row.id); val b = Library.bookmarks(row.id); App.ui { marks = m; bookmarks = b; redraw() } } }
    fun marksChanged() { loadMarks(); engine.reloadMarks() }

    // ---------- 引擎回调 ----------

    override fun onShot(dir: Int) {
        val c = cur ?: return
        val animate = dir != 0 && !fast && Prefs.anim != 0 && shown != null
        old = if (animate) shown else null; this.dir = dir
        shown = c
        if (animate) { turn.set(0f); turn.to(1f, if (Prefs.anim == 1) 130 else 220) { old = null } } else turn.set(1f)
        flash = emptyList()
        if (dir != 0) { backFresh = false; meter.ready() }
        countPage(); scheduleSave(); restartAuto(); redraw()
    }
    private var shown: Shot? = null
    override fun onExtras() = redraw()
    override fun onCounts() = redraw()
    override fun onEdge(dir: Int) {
        fast = false
        if (dir > 0) { stopAuto(); if (stage.top === this) finished() } else stage.toast("已经是第一页")
    }
    override fun onFail(msg: String) { error = msg; redraw() }

    private fun finished() {
        if (row.id < 0) { stage.toast("已经是最后一页"); return }
        stage.push(ConfirmLayer(stage, "读完了", "《${row.short}》已经到最后一页。", listOf("标为读完" to { App.write { Library.setState(row.id, BookRow.DONE) }; close() }, "再看看" to {}, "回书架" to { close() })))
    }

    // ---------- 进度保存与阅读统计 ----------

    private val saver = Runnable { saveNow() }
    private fun scheduleSave() { App.main.removeCallbacks(saver); App.main.postDelayed(saver, 350) }
    private fun saveNow() { App.main.removeCallbacks(saver); val c = cur ?: return; val a = engine.anchor; Library.saveProgress(row.id, a.spine, a.offset, c.percent) }

    private var shownAt = 0L; private var sec = 0; private var pages = 0
    private fun countPage() {
        val now = SystemClock.elapsedRealtime()
        // 一页停留超过三分钟，多半是人走开了，只算三分钟；一秒内翻走的不算读
        if (shownAt > 0) { val d = now - shownAt; if (d > 1000) { sec += (minOf(d, 180_000) / 1000).toInt(); pages++ } }
        shownAt = now; if (sec >= 60) flushStats(false)
    }
    private fun flushStats(close: Boolean = true) { if (close) { countPage(); pages = maxOf(0, pages - 1) }; if (sec > 0) { Library.addReading(row.id, sec, pages); sec = 0; pages = 0 } }

    // ---------- 跳转 ----------

    /** 记下现在的位置再跳走。 */
    fun mark(f: () -> Unit) { if (cur != null) { back = engine.anchor; backFresh = true }; f() }
    fun goBack() { val b = back ?: return; val here = engine.anchor; engine.go(b); back = here; backFresh = true; stage.toast("已回到原处") }
    fun flash(spine: Int, a: Int, b: Int) {
        App.main.postDelayed({ engine.rectsFor(spine, a, b) { r -> flash = r; flashA.set(1f); App.main.postDelayed({ flashA.to(0f, 600) { flash = emptyList() } }, 1800) } }, 60)
    }

    // ---------- 定时器：时钟、日夜切换、休息 ----------

    /** 到点休息的时刻（开机毫秒），0 表示没设。 */
    var sleepAt = 0L; private set
    fun setSleep(min: Int) { sleepAt = if (min == 0) 0 else SystemClock.elapsedRealtime() + min * 60_000L }
    private val ticker = Runnable { tick() }
    private fun tick() {
        if (Prefs.autoNight && Theme.refresh()) stage.themeChanged()
        if (sleepAt > 0 && SystemClock.elapsedRealtime() >= sleepAt) { sleepAt = 0; stopAuto(); saveNow(); flushStats(); stage.push(SleepLayer(stage)) }
        redraw(); App.main.removeCallbacks(ticker); App.main.postDelayed(ticker, 15_000)
    }

    // ---------- 自动翻页 ----------

    private var auto = false; private var autoPaused = false; private var autoFrom = 0L; private var autoMs = 0L; private var autoUsed = 0L
    val autoOn get() = auto
    fun startAuto() { auto = true; autoPaused = false; restartAuto(); stage.toast("自动翻页已开始 · 确定键暂停，返回键结束", 3200) }
    fun stopAuto() { if (auto) { auto = false; App.main.removeCallbacks(autoTurn); redraw() } }
    private val autoTurn = Runnable { if (auto && !autoPaused) { if (stage.top === this) { fast = false; engine.turn(1) } else restartAuto() } }
    private fun restartAuto() {
        App.main.removeCallbacks(autoTurn); if (!auto) return
        autoMs = (engine.charsOnScreen() * 60_000L / Prefs.autoSpeed).coerceIn(4000, 600_000); autoUsed = 0; autoFrom = SystemClock.uptimeMillis()
        if (!autoPaused) App.main.postDelayed(autoTurn, autoMs)
    }
    private fun pauseAuto() { if (auto && !autoPaused) { autoPaused = true; autoUsed += SystemClock.uptimeMillis() - autoFrom; App.main.removeCallbacks(autoTurn); redraw() } }
    private fun resumeAuto() { if (auto && autoPaused) { autoPaused = false; autoFrom = SystemClock.uptimeMillis(); App.main.postDelayed(autoTurn, maxOf(1500, autoMs - autoUsed)); redraw() } }
    private fun autoSpeed(d: Int) { Prefs.autoSpeed = (Prefs.autoSpeed + d * 25).coerceIn(100, 1200); restartAuto(); stage.toast("每分钟 ${Prefs.autoSpeed} 字") }

    // ---------- 绘制 ----------

    override fun draw(c: Canvas) {
        val s = shown
        if (s == null) { waiting(c); return }
        val k = c.save(); c.scale(1 / stage.s, 1 / stage.s)
        val o = old; val t = turn.v; val w = stage.width.toFloat()
        if (o == null || t >= 1f) c.drawBitmap(s.bmp, 0f, 0f, null)
        else when (Prefs.anim) {
            2 -> { val x = w * (1 - t) * dir; c.drawBitmap(o.bmp, x - w * dir, 0f, null); c.drawBitmap(s.bmp, x, 0f, null) }
            3 -> if (dir > 0) { c.drawBitmap(s.bmp, 0f, 0f, null); val x = -w * t; edge(c, x + w); c.drawBitmap(o.bmp, x, 0f, null) } else { c.drawBitmap(o.bmp, 0f, 0f, null); val x = -w * (1 - t); edge(c, x + w); c.drawBitmap(s.bmp, x, 0f, null) }
            else -> { c.drawBitmap(o.bmp, 0f, 0f, null); fade.alpha = (t * 255).toInt(); c.drawBitmap(s.bmp, 0f, 0f, fade) }
        }
        meter.drawn(o != null && t < 1f); if (meter.full) meter.report(row.id)
        if (flash.isNotEmpty()) { shade.color = Theme.alpha(p.acc, 0.22f * flashA.v); for (r in flash) c.drawRect(r, shade) }
        c.restoreToCount(k)
        footer(c, s)
        if (pill.v > 0f) {
            val a = place(s, 1); val b = chapter(s.toc); val wa = T.width(a, 30f, 700); val wb = if (b.isEmpty()) 0f else minOf(T.width(b, 26f, 400), 760f) + 32; val w0 = wa + wb + 88; val x = (W - w0) / 2; val y = H - 190
            T.pill(c, x, y, x + w0, y + 76, Theme.alpha(p.acc, pill.v)); T.text(c, a, x + 44, y + 49, 30f, Theme.alpha(p.onAcc, pill.v), 700); if (wb > 0) T.text(c, b, x + 44 + wa + 32, y + 47, 26f, Theme.alpha(p.onAcc, pill.v * .75f), 400, 0, wb - 30)
        }
        if (auto) {
            val used = autoUsed + if (autoPaused) 0 else SystemClock.uptimeMillis() - autoFrom
            T.rect(c, 0f, H - 4, W * (used.toFloat() / maxOf(1, autoMs)).coerceIn(0f, 1f), H, Theme.alpha(p.sub, if (autoPaused) 0.35f else 0.7f))
            if (autoPaused) T.text(c, "已暂停 · 确定键继续", W / 2, H - 44, 22f, p.sub, 400, 1)
            if (!autoPaused && stage.top === this) stage.postInvalidateDelayed(100)
        }
    }

    /** 翻页时页边的一道浅影。 */
    private fun edge(c: Canvas, x: Float) { for (i in 0 until 12) { shade.color = Theme.alpha(0xFF000000.toInt(), 0.05f * (1 - i / 12f)); c.drawRect(x + i * 2, 0f, x + i * 2 + 2, stage.height.toFloat(), shade) } }

    private fun waiting(c: Canvas) {
        c.drawColor(p.bg)
        val e = error
        if (e != null) { T.text(c, "《${row.short}》打不开", W / 2, 500f, 40f, p.ink, 700, 1, W - 300); T.text(c, e, W / 2, 566f, 28f, p.sub, 400, 1, W - 300); T.text(c, "按返回键回书架", W / 2, 640f, 24f, p.sub, 400, 1); return }
        if (SystemClock.uptimeMillis() - openedAt > 500) T.text(c, "正在打开《${row.short}》…", W / 2, 550f, 30f, p.sub, 400, 1, W - 300) else stage.postInvalidateDelayed(120)
    }

    fun chapter(i: Int = cur?.toc ?: -1): String = engine.toc.getOrNull(i)?.title ?: ""

    private fun footer(c: Canvas, s: Shot) {
        val g = engine.geo ?: return; if (Prefs.footer == 0 && !Prefs.clock) return
        val y = H - 42; val x0 = g.colX[0] / g.u; val x1 = (g.colX.last() + g.cfg.width) / g.u
        if (s.sp.pages[0].single && s.sp.unit.section.length <= 1) return       // 封面不加页脚
        var right = x1
        if (Prefs.clock) { val w = T.text(c, Fmt.clock(), right, y, 22f, p.sub, 400, 2); right -= w + 36 }
        if (Prefs.footer != 0) {
            right -= T.text(c, place(s), right, y, 22f, p.sub, 400, 2) + 36
            val room = if (g.double) g.cfg.width / g.u else right - x0
            T.text(c, chapter(s.toc).ifEmpty { row.short }, x0, y, 22f, p.sub, 400, 0, room)
        }
    }

    /** 页脚右侧的进度文字。 */
    fun place(s: Shot, mode: Int = Prefs.footer): String {
        val n = engine.counts; val page = n?.pageOf(s.sp)
        if (mode == 3 && n != null && page != null) {
            val next = (s.toc + 1 until engine.toc.size).firstOrNull { n.tocPage[it] > page }?.let { n.tocPage[it] } ?: (n.total + 1)
            val left = next - page - s.sp.pages.size
            return if (left <= 0) "本章最后一页" else "本章还有 $left 页"
        }
        return if (mode == 2 || page == null) Fmt.percent(s.percent) else "$page / ${n!!.total}"
    }

    // ---------- 按键 ----------

    private fun turns(k: K) = k == K.RIGHT || k == K.LEFT || k == K.NEXT || k == K.PREV || (k == K.UP || k == K.DOWN) && Prefs.upDown == 0
    private var heldFrom = 0L; private var lastStep = 0L
    private val pill = Anim(stage); private val hidePill = Runnable { pill.to(0f, 260) }

    /** 按住翻页由慢到快，并在屏幕下方提示翻到了哪里。返回 true 表示这一下先不翻。 */
    private fun tooSoon(e: Key): Boolean {
        val now = SystemClock.uptimeMillis()
        if (e.repeat == 0) { heldFrom = now; lastStep = now; return false }
        val t = now - heldFrom
        if (now - lastStep < (if (t < 2200) 140 else if (t < 5000) 80 else 40)) return true
        lastStep = now; pill.set(1f); App.main.removeCallbacks(hidePill); App.main.postDelayed(hidePill, 700)
        return false
    }

    override fun key(e: Key): Boolean {
        if (cur == null) return false
        fast = e.repeat > 0
        if (!auto && turns(e.k) && tooSoon(e)) return true
        if (e.repeat == 0 && turns(e.k)) meter.start(stage.keyAt)
        if (auto) when (e.k) {
            K.OK, K.PLAY -> { if (autoPaused) resumeAuto() else pauseAuto(); return true }
            K.BACK -> { stopAuto(); stage.toast("自动翻页已结束"); return true }
            K.UP -> { if (e.repeat % 2 == 0) autoSpeed(1); return true }
            K.DOWN -> { if (e.repeat % 2 == 0) autoSpeed(-1); return true }
            else -> {}
        }
        when (e.k) {
            K.RIGHT, K.NEXT -> engine.turn(1)
            K.LEFT, K.PREV -> engine.turn(-1)
            K.UP, K.DOWN -> { val d = if (e.k == K.DOWN) 1 else -1; when (Prefs.upDown) { 0 -> engine.turn(d); 1 -> if (e.repeat == 0) chapterStep(d); else -> if (e.repeat % 3 == 0) sizeStep(-d) } }
            K.CH_NEXT -> if (e.repeat == 0) chapterStep(1)
            K.CH_PREV -> if (e.repeat == 0) chapterStep(-1)
            K.OK -> stage.push(ReaderMenu(this, backFresh))
            K.OK_LONG -> selectSentence()
            K.MENU -> if (e.repeat == 0) stage.push(Panels.layout(this))
            K.PLAY -> startAuto()
            K.BACK -> { if (e.repeat == 0) close() }
            else -> return false
        }
        return true
    }
    override fun tap(x: Float, y: Float) { when { x < W * 0.3f -> engine.turn(-1); x > W * 0.7f -> engine.turn(1); else -> stage.push(ReaderMenu(this, backFresh)) } }
    override fun wheel(dir: Int) { engine.turn(dir) }
    override fun swipe(dir: Int) { engine.turn(dir) }

    fun selectSentence() { engine.sentences { l -> if (stage.top === this) { if (l.isEmpty()) stage.toast("这一页没有可选的文字") else stage.push(SelectLayer(this, l)) } } }

    /** 跳到上一章或下一章。不在章首时，往回跳先回到本章开头。 */
    fun chapterStep(d: Int) {
        val t = engine.toc; val s = cur ?: return; if (t.isEmpty()) { stage.toast("这本书没有目录"); return }
        var i = s.toc
        if (d > 0) { i++; while (i < t.size && t[i].spine == s.sp.unit.spine && i == s.toc) i++ }
        else if (i >= 0) { val e = t[i]; val a = if (e.spine != s.sp.unit.spine) -1 else e.at(s.sp.unit.section); if (a >= s.sp.start) i-- }
        if (i < 0) { stage.toast("已经是第一章"); return }
        if (i >= t.size) { stage.toast("已经是最后一章"); return }
        engine.goToc(t[i]); stage.toast(t[i].title, 1500)
    }
    private fun sizeStep(d: Int) { val i = Prefs.SIZES.indexOfFirst { it >= Prefs.size }.coerceAtLeast(0) + d; if (i !in Prefs.SIZES.indices) return; Prefs.size = Prefs.SIZES[i]; engine.relayout(stage.width, stage.height, 120); stage.toast("字号 ${Prefs.size}", 900) }

    // ---------- 书签 ----------

    fun bookmarkHere(): Bookmark? { val s = cur ?: return null; return bookmarks.firstOrNull { it.spine == s.sp.unit.spine && it.offset >= s.sp.start && it.offset < s.sp.end } }
    fun toggleBookmark() {
        val b = bookmarkHere(); val s = cur ?: return
        if (b != null) { App.write { Library.deleteBookmark(b.id); App.ui { loadMarks() } }; stage.toast("已取消书签") }
        else engine.snippet { t -> App.write { Library.addBookmark(row.id, s.sp.unit.spine, s.sp.start, t); App.ui { loadMarks() } }; stage.toast("已加书签") }
    }
}

/** 到点休息：画面渐黑，并允许投影仪按自己的设置熄屏。 */
class SleepLayer(stage: Stage) : Layer(stage) {
    override val enterMs get() = 1500L
    private val text = Anim(stage, 1f)
    private val rest = Runnable { text.to(0f, 3000); stage.keepScreenOn = false; Logs.i("定时休息：允许系统熄屏") }
    private fun arm() { App.main.removeCallbacks(rest); text.set(1f); App.main.postDelayed(rest, 20_000) }
    override fun onShow() { Logs.i("定时休息：到点"); arm() }
    /** 熄屏后被唤醒：重新显示提示，免得对着黑屏不知道该按什么。 */
    override fun onResume() = arm()
    override fun onHide() { App.main.removeCallbacks(rest); stage.keepScreenOn = true }
    override fun draw(c: Canvas) {
        c.drawColor(0xFF000000.toInt()); val a = text.v; if (a <= 0f) return
        T.text(c, "该休息了", W / 2, 520f, 48f, Theme.alpha(0xFFB0A898.toInt(), a), 400, 1); T.text(c, "进度已保存，按任意键继续读", W / 2, 590f, 26f, Theme.alpha(0xFF6A645A.toInt(), a), 400, 1)
    }
    override fun key(e: Key): Boolean { if (e.repeat == 0) close(); return true }
    override fun tap(x: Float, y: Float) = close()
}
