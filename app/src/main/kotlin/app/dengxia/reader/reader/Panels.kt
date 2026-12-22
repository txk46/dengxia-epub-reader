package app.dengxia.reader.reader

import android.graphics.Canvas
import android.os.SystemClock
import app.dengxia.reader.App
import app.dengxia.reader.data.*
import app.dengxia.reader.shelf.AboutLayer
import app.dengxia.reader.shelf.BookInfoLayer
import app.dengxia.reader.shelf.StatsLayer
import app.dengxia.reader.ui.*

/** 右侧的各个设置面板。r 为空时从书架进入，只改默认值。 */
object Panels {
    private val MARGINS = listOf(0 to "窄", 1 to "适中", 2 to "宽", 3 to "很宽")
    private fun weightName(w: Int) = when (w) { 300 -> "细"; 350 -> "较细"; 400 -> "标准"; 450 -> "稍粗"; 500 -> "中粗"; else -> "粗" }

    fun cjkFonts(hasBook: Boolean): List<Pair<String, String>> = (listOf("sans", "serif", "kai") + (if (hasBook) listOf("book") else emptyList()) + Faces.userFonts().map { "user:$it" }).map { it to Faces.label(it) }
    private fun latinFonts(): List<Pair<String, String>> = (listOf("auto", "same", "literata") + Faces.userFonts().map { "user:$it" }).map { it to Faces.label(it) }

    private fun stepInt(a: IntArray, v: Int, d: Int): Int { var i = a.indexOfFirst { it >= v }; if (i < 0) i = a.size - 1; return a[(i + d).coerceIn(0, a.size - 1)] }
    private fun stepFloat(a: FloatArray, v: Float, d: Int): Float { var i = a.indexOfFirst { it >= v - 0.001f }; if (i < 0) i = a.size - 1; return a[(i + d).coerceIn(0, a.size - 1)] }

    /** 版式面板：改一下，左边的正文立刻重新排版。 */
    fun layout(r: ReaderLayer): Layer {
        val st = r.stage
        fun re(wait: Long = 150) = r.engine.relayout(st.width, st.height, wait)
        var bookFont = Prefs.cjkFont == "book"
        r.engine.hasFonts { bookFont = it || Prefs.cjkFont == "book" }
        val rows = listOf(
            Row("字号", { "${Prefs.size}" }, { d -> Prefs.size = stepInt(Prefs.SIZES, Prefs.size, d); re() }),
            Row("行距", { "%.2f".format(Prefs.line).trimEnd('0').trimEnd('.') }, { d -> Prefs.line = stepFloat(Prefs.LINES, Prefs.line, d); re() }),
            Row.pick("页边距", MARGINS, { Prefs.margin }, false) { Prefs.margin = it; re() },
            Row.pick("版面", listOf(true to "双页", false to "单页"), { Prefs.double }) { Prefs.double = it; re(0) },
            Row.head("字体"),
            Row("中文字体", { Faces.label(Prefs.cjkFont) }, { d -> val l = cjkFonts(bookFont); val i = l.indexOfFirst { it.first == Prefs.cjkFont }; Prefs.cjkFont = l[(i + d + l.size) % l.size].first; re() }),
            Row("西文字体", { Faces.label(Prefs.latinFont) }, { d -> val l = latinFonts(); val i = l.indexOfFirst { it.first == Prefs.latinFont }; Prefs.latinFont = l[(i + d + l.size) % l.size].first; re() }),
            Row("粗细", { weightName(Prefs.weight) }, { d -> Prefs.weight = stepInt(Prefs.WEIGHTS, Prefs.weight, d); re() }),
            Row.head("段落"),
            Row("段间距", { if (Prefs.gap == 0f) "无" else "%.2f 行".format(Prefs.gap).replace("0 行", " 行").replace(". 行", " 行") }, { d -> Prefs.gap = stepFloat(Prefs.GAPS, Prefs.gap, d); re() }),
            Row.pick("首行缩进", listOf(0 to "自动", 1 to "空两格", 2 to "不缩进"), { Prefs.indent }) { Prefs.indent = it; re() },
            Row.pick("对齐", listOf(true to "两端对齐", false to "靠左对齐"), { Prefs.justify }) { Prefs.justify = it; re() },
            Row.pick("书籍样式", listOf(false to "统一排版", true to "保留原书"), { Prefs.publisher }) { Prefs.publisher = it; re() },
            Row.head("其他"),
            Row.pick("翻页动画", listOf(0 to "无", 1 to "淡入", 2 to "平移", 3 to "覆盖"), { Prefs.anim }) { Prefs.anim = it },
            Row.pick("页脚", listOf(1 to "页码", 2 to "百分比", 3 to "本章剩余", 0 to "不显示"), { Prefs.footer }) { Prefs.footer = it; re() },
            Row.toggle("页脚时钟", { Prefs.clock }) { Prefs.clock = it; re() },
            Row.action("恢复默认版式") { with(Prefs) { size = 40; weight = 400; line = 1.75f; gap = 0.35f; margin = 1; indent = 0; justify = true; double = true; publisher = false; cjkFont = "sans"; latinFont = "auto"; anim = 1; footer = 1; clock = false }; re(0); st.toast("已恢复默认版式") },
        )
        return PanelLayer(st, "版式", rows, "左右键调整，左侧正文实时变化")
    }

    private fun hour(h: Int) = "$h:00"

    fun palette(st: Stage): Layer {
        fun apply() { Theme.refresh(); st.themeChanged() }
        val rows = ArrayList<Row>()
        for (q in Theme.all) rows.add(Row(q.name, swatch = q, on = { Theme.p === q }, ok = { Theme.choose(q.id); st.themeChanged() }))
        rows.add(Row.head("画面"))
        rows.add(Row("调暗", { if (Prefs.dim == 0) "不调" else "${Prefs.dim}%" }, { d -> Prefs.dim = (Prefs.dim + d * 5).coerceIn(0, 70); st.applyFilter() }))
        rows.add(Row("暖色", { if (Prefs.warm == 0) "不调" else "${Prefs.warm}%" }, { d -> Prefs.warm = (Prefs.warm + d * 10).coerceIn(0, 100); st.applyFilter() }))
        rows.add(Row.head("日夜"))
        rows.add(Row.toggle("按时间自动切换", { Prefs.autoNight }) { Prefs.autoNight = it; apply() })
        rows.add(Row.pick("白天配色", Theme.all.map { it.id to it.name }, { Prefs.palette }, show = { Prefs.autoNight }) { Prefs.palette = it; apply() })
        rows.add(Row.pick("夜间配色", Theme.all.map { it.id to it.name }, { Prefs.nightPalette }, show = { Prefs.autoNight }) { Prefs.nightPalette = it; apply() })
        rows.add(Row("白天从", { hour(Prefs.dayFrom) }, { d -> Prefs.dayFrom = (Prefs.dayFrom + d + 24) % 24; apply() }, show = { Prefs.autoNight }))
        rows.add(Row("夜间从", { hour(Prefs.nightFrom) }, { d -> Prefs.nightFrom = (Prefs.nightFrom + d + 24) % 24; apply() }, show = { Prefs.autoNight }))
        return PanelLayer(st, "配色", rows, "", Theme.all.indexOf(Theme.p))
    }

    private val UPDOWN = listOf(0 to "翻页", 1 to "跳章节", 2 to "调字号")

    fun more(r: ReaderLayer): Layer {
        val st = r.stage; val mins = listOf(0, 15, 30, 45, 60, 90)
        fun left(): Int = if (r.sleepAt == 0L) 0 else ((r.sleepAt - SystemClock.elapsedRealtime()) / 60_000 + 1).toInt()
        var set = 0
        val rows = listOf(
            Row("定时休息", { if (r.sleepAt == 0L) "关" else "${left()} 分钟后" }, { d -> val i = (if (r.sleepAt == 0L) 0 else mins.indexOf(set).coerceAtLeast(0)) + d; set = mins[(i + mins.size) % mins.size]; r.setSleep(set) }),
            Row.action("阅读统计") { st.push(StatsLayer(st)) },
            Row.action("本书信息") { st.push(BookInfoLayer(st, r.row.id, true)) },
            Row.head("遥控器"),
            Row.pick("上下键", UPDOWN, { Prefs.upDown }) { Prefs.upDown = it },
            Row.toggle("音量键翻页", { Prefs.volumeTurn }) { Prefs.volumeTurn = it },
            Row("自动翻页速度", { "${Prefs.autoSpeed} 字/分" }, { d -> Prefs.autoSpeed = (Prefs.autoSpeed + d * 25).coerceIn(100, 1200) }),
            Row.head("启动"),
            Row.toggle("打开应用直接续读", { Prefs.resume }) { Prefs.resume = it },
            Row.action("按键说明") { st.push(KeysLayer(st)) },
        )
        return PanelLayer(st, "更多", rows)
    }

    /** 书架上的设置。 */
    fun settings(st: Stage, transfer: () -> Unit, usb: () -> Unit, guide: () -> Unit, onboarding: () -> Unit): Layer {
        val rows = listOf(
            Row.action("无线传书") { transfer() },
            Row.action("从 U 盘导入") { usb() },
            Row.head("显示"),
            Row.action("配色", { Theme.p.name }) { st.push(palette(st)) },
            Row.head("阅读"),
            Row.toggle("打开应用直接续读", { Prefs.resume }) { Prefs.resume = it },
            Row.pick("上下键", UPDOWN, { Prefs.upDown }) { Prefs.upDown = it },
            Row.toggle("音量键翻页", { Prefs.volumeTurn }) { Prefs.volumeTurn = it },
            Row.action("阅读统计") { st.push(StatsLayer(st)) },
            Row.head("帮助"),
            Row.action("按键说明") { st.push(KeysLayer(st)) },
            Row.action("打开使用指南") { guide() },
            Row.action("重新设置界面") { onboarding() },
            Row.action("关于灯下") { st.push(AboutLayer(st)) },
        )
        return PanelLayer(st, "设置", rows)
    }
}

/** 按键说明，整屏一张表。 */
class KeysLayer(stage: Stage) : Layer(stage) {
    private val rows = listOf(
        "右键 / 下键" to "下一页", "左键 / 上键" to "上一页", "按住左右键" to "连续快翻，松手停下", "确定键" to "打开菜单；本页有注释时直接停在注释上",
        "长按确定键" to "选句划线、写批注", "菜单键" to "版式面板：字号、字体、行距、单双页", "返回键" to "关闭菜单，或回到书架", "音量键" to "调音量；可在「更多」里改成翻页",
    )
    override fun draw(c: Canvas) {
        c.drawColor(p.bg); T.text(c, "按键说明", 240f, 190f, 52f, p.ink, 700)
        var y = 300f
        for ((a, b) in rows) { T.text(c, a, 240f, y, 32f, p.ink, 500); T.text(c, b, 640f, y, 32f, p.sub); T.rect(c, 240f, y + 28, W - 240, y + 29.5f, p.line); y += 80 }
        T.text(c, "上下键的作用可以在菜单「更多」里改成跳章节或调字号。按返回键关闭。", 240f, 985f, 24f, p.sub)
    }
    override fun key(e: Key): Boolean { if (e.repeat == 0 && (e.k == K.OK || e.k == K.BACK)) close(); return true }
    override fun tap(x: Float, y: Float) = close()
}

/** 全书搜索。左边键盘，右边先列出命中的词，再列出每一处。 */
class SearchLayer(private val r: ReaderLayer) : Layer(r.stage) {
    class State(val q: String, val found: List<Engine.Found>, val word: String?, val at: Int)
    companion object { private var kept: Pair<Long, State>? = null }

    private val kb = Keyboard(this)
    private var found: List<Engine.Found> = emptyList(); private var done = true
    private var words: List<Pair<String, Int>> = emptyList()
    private var word: String? = null
    private var shown: List<Engine.Found> = emptyList()
    private var zone = 0; private var wi = 0
    private val list = Lister(this, 98f)
    override val typing get() = true

    override fun onShow() {
        val k = kept
        if (k != null && k.first == r.row.id) { kb.text = k.second.q; kb.stale = true; found = k.second.found; word = k.second.word; group(); list.reset(shown.size, k.second.at); if (shown.isNotEmpty()) zone = 2 }
    }
    override fun onHide() { r.engine.stopSearch(); if (kb.text.isNotEmpty()) kept = r.row.id to State(kb.text, found, word, list.i) }

    private val run = Runnable { done = false; found = emptyList(); word = null; group(); r.engine.search(kb.text) { l, end -> found = l; done = end; group(); redraw() }; redraw() }
    private fun changed() {
        App.main.removeCallbacks(run); r.engine.stopSearch(); wi = 0; word = null
        if (kb.text.isBlank()) { found = emptyList(); done = true; group() } else App.main.postDelayed(run, if (kb.text.length < 2) 700 else 350)
    }
    /** 一串拼音首字母会对上好几个词，按命中的原文归类，方便挑。 */
    private fun group() {
        val m = LinkedHashMap<String, Int>(); for (f in found) m.merge(f.text.substring(f.from, minOf(f.to, f.text.length)).lowercase(), 1, Int::plus)
        words = m.entries.sortedByDescending { it.value }.take(24).map { it.key to it.value }
        val w = word; shown = if (w == null) found else found.filter { it.text.substring(it.from, minOf(it.to, it.text.length)).equals(w, true) }
        list.reset(shown.size, list.i)
    }

    private val rx = 800f
    private class Chip(val x: Float, val y: Float, val w: Float)
    private var chips = listOf<Chip>()
    private fun layoutChips(): Float {
        val out = ArrayList<Chip>(); var x = rx; var y = 150f
        for (k in 0..words.size) { val w = T.width(chip(k), 26f, 500) + 48; if (x + w > W - 90) { if (out.size > 0 && y > 200) break; x = rx; y += 66 }; out.add(Chip(x, y, w)); x += w + 12 }
        chips = out; return y + 66
    }
    private fun chip(k: Int) = if (k == 0) "全部 ${found.size}${if (found.size >= 800) "+" else ""}" else "${words[k - 1].first} ${words[k - 1].second}"

    override fun draw(c: Canvas) {
        c.drawColor(p.bg)
        T.text(c, "搜索", 96f, 108f, 44f, p.ink, 700); T.text(c, "《${r.row.short}》", 210f, 106f, 26f, p.sub, 400, 0, 460f)
        val q = kb.text; if (q.isEmpty()) T.text(c, "输入拼音首字母，如 mkd", 96f, 196f, 30f, p.sub) else T.text(c, q, 96f, 198f, 40f, p.ink, 500, 0, 570f)
        T.rect(c, 96f, 224f, 672f, 226f, p.line)
        kb.draw(c, 96f, 262f, zone == 0)
        T.text(c, "搜汉字按拼音首字母，搜英文按单词开头", 96f, 1000f, 22f, p.sub)
        if (q.isBlank()) return
        if (found.isEmpty()) { T.text(c, if (done) "没有找到" else "正在搜索…", rx, 198f, 30f, p.sub); return }
        val top = if (words.size > 1) layoutChips() else { chips = emptyList(); 160f }
        for ((k, h) in chips.withIndex()) {
            val on = zone == 1 && k == wi; val sel = if (k == 0) word == null else words[k - 1].first == word
            if (on) T.pill(c, h.x, h.y, h.x + h.w, h.y + 54, p.acc) else if (sel) T.ring(c, h.x, h.y, h.x + h.w, h.y + 54, 27f, 2f, p.acc) else T.ring(c, h.x, h.y, h.x + h.w, h.y + 54, 27f, 1.5f, p.line)
            T.text(c, chip(k), h.x + h.w / 2, h.y + 27 + 26 * .38f, 26f, if (on) p.onAcc else p.ink, if (sel) 500 else 400, 1); hit(h.x, h.y, h.x + h.w, h.y + 54) { zone = 1; wi = k; key(Key(K.OK)) }
        }
        val w = W - rx - 96
        list.draw(c, rx - 28, top + 6, w + 40, H - top - 40) { i, y, o ->
            val f = shown[i]; val on = o && zone == 2
            if (on) T.round(c, rx - 28, y + 4, rx + w + 12, y + 94, 26f, p.acc)
            val ink = if (on) p.onAcc else p.ink; val sub = if (on) Theme.mix(p.acc, p.onAcc, .72f) else p.sub
            var x = rx; val a = f.text.substring(0, f.from); val m = f.text.substring(f.from, minOf(f.to, f.text.length)); val z = f.text.substring(minOf(f.to, f.text.length))
            x += T.text(c, a, x, y + 44, 27f, sub); x += T.text(c, m, x, y + 44, 27f, ink, 700); T.text(c, z, x, y + 44, 27f, sub, 400, 0, maxOf(10f, rx + w - 10 - x))
            T.text(c, r.chapter(f.toc), rx, y + 78, 20f, sub, 400, 0, w - 60)
        }
        if (!done) T.text(c, "正在搜索…", W - 96, 106f, 24f, p.sub, 400, 2)
    }

    override fun key(e: Key): Boolean {
        if (e.k == K.BACK) return false
        if (e.k == K.CHAR || e.k == K.DEL) { zone = 0; if (kb.key(e) == 4) changed(); return true }
        when (zone) {
            0 -> when (kb.key(e)) { 1 -> if (shown.isNotEmpty()) zone = if (chips.isNotEmpty()) 1 else 2; 4 -> changed(); 5 -> TextInput.ask(stage, "搜索这本书", kb.text) { kb.text = it.trim(); changed(); redraw() } }
            1 -> when (e.k) {
                K.LEFT -> if (wi > 0 && chips[wi - 1].y == chips[wi].y) wi-- else zone = 0
                K.RIGHT -> if (wi + 1 < chips.size) wi++
                K.UP -> { val h = chips[wi]; val k = chips.indices.filter { chips[it].y < h.y }.minByOrNull { Math.abs(chips[it].x - h.x) }; if (k != null) wi = k }
                K.DOWN -> { val h = chips[wi]; val k = chips.indices.filter { chips[it].y > h.y }.minByOrNull { Math.abs(chips[it].x - h.x) }; if (k != null) wi = k else if (shown.isNotEmpty()) zone = 2 }
                K.OK -> { word = if (wi == 0) null else words[wi - 1].first; list.i = 0; group(); if (shown.isNotEmpty()) zone = 2 }
                else -> {}
            }
            else -> when (e.k) {
                K.LEFT -> zone = 0
                K.UP -> if (!list.step(-1, e.repeat) && chips.isNotEmpty() && e.repeat == 0) zone = 1
                K.DOWN -> list.step(1, e.repeat)
                K.PREV -> list.move(-7); K.NEXT -> list.move(7)
                K.OK -> shown.getOrNull(list.i)?.let { f -> close(); r.mark { r.engine.go(f.pos) }; r.flash(f.pos.spine, f.pos.offset, f.end) }
                else -> {}
            }
        }
        return true
    }
}
