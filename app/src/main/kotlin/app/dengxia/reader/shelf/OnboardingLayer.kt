package app.dengxia.reader.shelf

import android.graphics.Canvas
import app.dengxia.reader.App
import app.dengxia.reader.data.Prefs
import app.dengxia.reader.reader.Engine
import app.dengxia.reader.reader.Pos
import app.dengxia.reader.reader.ReaderLayer
import app.dengxia.reader.transfer.TransferLayer
import app.dengxia.reader.ui.*

/** 首次打开时的设置：字号、配色、单双页，每一步都用真实的书页实时预览。 */
class OnboardingLayer(stage: Stage) : Layer(stage), Engine.Host {
    private var engine: Engine? = null; private var step = 0; private var di = 0; private var fail = false
    private val doors = listOf("用手机或电脑传书", "从 U 盘导入", "先看使用指南", "进书架")
    private val sizes = Prefs.SIZES.filter { it >= 28 }

    override fun onShow() { App.bg { val r = Guide.ensure(); App.ui { if (closing) return@ui; if (r == null) fail = true else engine = Engine(r, this).also { it.startAt(Pos(1, 0)); it.open(stage.width, stage.height) }; redraw() } } }
    override fun onHide() { engine?.close(); engine = null }
    override fun onTheme() { engine?.let { if (it.opened) it.repaint() } }
    override fun onShot(dir: Int) = redraw()
    override fun onExtras() {}
    override fun onEdge(dir: Int) {}
    override fun onCounts() {}
    override fun onFail(msg: String) { fail = true; redraw() }

    override fun draw(c: Canvas) {
        c.drawColor(p.bg)
        if (step == 3) { last(c); return }
        val s = engine?.cur
        if (s != null) { val n = c.save(); c.scale(1 / stage.s, 1 / stage.s); c.drawBitmap(s.bmp, 0f, 0f, null); c.restoreToCount(n) } else T.text(c, "灯下", W / 2, 420f, 72f, p.ink, 700, 1)
        val h = 356f; val y = H - h; T.rect(c, 0f, y, W, H, p.panel); T.rect(c, 0f, y - 1.5f, W, y, p.line); val x = 120f
        T.text(c, "${step + 1} / 3", x, y + 74, 26f, p.sub)
        T.text(c, listOf("选字号", "选配色", "选单页还是双页")[step], x + 96, y + 76, 36f, p.ink, 700)
        T.text(c, listOf("坐到平时看书的位置，按左右键，选一个看着不费力的大小。", "按左右键切换。晚上看投影，深色更不刺眼。", "双页像摊开的书；单页行更长、字更集中。")[step], x + 96, y + 124, 26f, p.sub)
        T.text(c, if (step == 0) "左右键 选择 · 确定 下一步" else "左右键 选择 · 确定 下一步 · 返回 上一步", W - x, y + 76, 24f, p.sub, 400, 2)
        val cy = y + 232
        when (step) {
            0 -> {
                val x0 = x + 170; val x1 = W - x - 170; val i = sizes.indexOfFirst { it >= Prefs.size }.coerceAtLeast(0)
                T.text(c, "文", x0 - 90, cy + 11, 30f, p.sub, 400, 1); T.text(c, "文", x1 + 90, cy + 24, 64f, p.sub, 400, 1); T.round(c, x0, cy - 3, x1, cy + 3, 3f, p.line)
                for (k in sizes.indices) { val q = x0 + (x1 - x0) * k / (sizes.size - 1); T.circle(c, q, cy, 5f, p.line); hit(q - 40, cy - 50, q + 40, cy + 50) { Prefs.size = sizes[k]; re() } }
                val q = x0 + (x1 - x0) * i / (sizes.size - 1); T.circle(c, q, cy, 34f, p.acc); T.text(c, "${Prefs.size}", q, cy + 10, 26f, p.onAcc, 700, 1)
            }
            1 -> chips(c, cy, Theme.all.map { it.name }, Theme.all.indexOf(Theme.p), Theme.all) { Theme.choose(Theme.all[it].id); stage.themeChanged() }
            else -> chips(c, cy, listOf("双页", "单页"), if (Prefs.double) 0 else 1, null) { Prefs.double = it == 0; re() }
        }
    }
    private fun chips(c: Canvas, cy: Float, ls: List<String>, at: Int, sw: List<Palette>?, f: (Int) -> Unit) {
        val w = 236f; val g = 20f; var x = (W - ls.size * w - (ls.size - 1) * g) / 2
        for (k in ls.indices) {
            val on = k == at; val q = sw?.get(k); T.round(c, x, cy - 44, x + w, cy + 44, 16f, q?.bg ?: p.panel); if (on) T.ring(c, x - 5, cy - 49, x + w + 5, cy + 49, 20f, 5f, p.acc) else T.ring(c, x, cy - 44, x + w, cy + 44, 16f, 1.5f, p.line)
            T.text(c, ls[k], x + w / 2, cy + 30 * .38f, 30f, q?.ink ?: p.ink, if (on) 700 else 400, 1); hit(x, cy - 44, x + w, cy + 44) { f(k) }; x += w + g
        }
    }
    private fun last(c: Canvas) {
        T.text(c, "设置好了", W / 2, 300f, 60f, p.ink, 700, 1); T.text(c, "接下来把书传进来。这些设置以后随时能改：看书时按确定键打开菜单。", W / 2, 366f, 28f, p.sub, 400, 1)
        var y = 460f; for (k in doors.indices) { val on = k == di; if (on) T.pill(c, W / 2 - 250, y, W / 2 + 250, y + 78, p.acc) else T.ring(c, W / 2 - 250, y, W / 2 + 250, y + 78, 39f, 1.5f, p.line); T.text(c, doors[k], W / 2, y + 39 + 30 * .38f, 30f, if (on) p.onAcc else p.ink, 500, 1); hit(W / 2 - 250, y, W / 2 + 250, y + 78) { di = k; key(Key(K.OK)) }; y += 102 }
    }
    private fun re() { engine?.relayout(stage.width, stage.height, 60); redraw() }

    override fun key(e: Key): Boolean {
        val d = if (e.k == K.LEFT) -1 else if (e.k == K.RIGHT) 1 else 0
        if (step == 3) { when (e.k) { K.UP -> di = maxOf(0, di - 1); K.DOWN -> di = minOf(doors.size - 1, di + 1); K.BACK -> if (e.repeat == 0) step = 2; K.OK -> if (e.repeat == 0) door(); else -> {} }; return true }
        when (e.k) {
            K.LEFT, K.RIGHT -> when (step) {
                0 -> { val i = sizes.indexOfFirst { it >= Prefs.size }.coerceAtLeast(0) + d; if (i in sizes.indices) { Prefs.size = sizes[i]; re() } }
                1 -> { val i = Theme.all.indexOf(Theme.p) + d; if (i in Theme.all.indices) { Theme.choose(Theme.all[i].id); stage.themeChanged() } }
                else -> { val v = d < 0; if (v != Prefs.double) { Prefs.double = v; re() } }
            }
            K.OK -> if (e.repeat == 0) { step++; if (step == 3) Prefs.onboarded = true }
            K.BACK -> { if (e.repeat == 0) { if (step > 0) step-- else if (Prefs.onboarded) return false else stage.toast("先选好这三项，以后随时能改") } }
            else -> {}
        }
        return true
    }
    private fun door() { val r = engine?.row; close(); when (di) { 0 -> stage.push(TransferLayer(stage)); 1 -> stage.push(UsbLayer(stage)); 2 -> if (r != null) stage.push(ReaderLayer(stage, r, Pos(0, 0))) } }
}
