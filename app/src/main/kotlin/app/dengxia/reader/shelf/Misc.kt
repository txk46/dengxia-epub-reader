package app.dengxia.reader.shelf

import android.graphics.Canvas
import app.dengxia.reader.App
import app.dengxia.reader.BuildConfig
import app.dengxia.reader.Logs
import app.dengxia.reader.data.BookRow
import app.dengxia.reader.data.Importer
import app.dengxia.reader.data.Library
import app.dengxia.reader.ui.*
import java.io.File
import java.time.DayOfWeek
import java.time.LocalDate

/** 一句话提示，等后台干完活。 */
class NoticeLayer(stage: Stage, private val s: String) : Layer(stage) {
    override fun draw(c: Canvas) { c.drawColor(p.bg); T.text(c, s, W / 2, H / 2 + 12, 32f, p.sub, 400, 1) }
    override fun key(e: Key) = true
}

/** 内置的使用指南。 */
object Guide {
    fun ensure(): BookRow? = try {
        val t = File(Importer.tmpDir, "guide.epub"); App.ctx.assets.open("guide.epub").use { a -> t.outputStream().use { a.copyTo(it) } }
        Library.get(Importer.import(t, "灯下使用指南", true).id)
    } catch (e: Exception) { Logs.e("载入使用指南失败", e); null }
}

/** 阅读统计。 */
class StatsLayer(stage: Stage) : Layer(stage) {
    private var days: Map<String, Int>? = null; private var tops: List<Pair<BookRow, Int>> = emptyList()
    override fun onShow() { App.bg { val d = Library.days(); val t = Library.topBooks(5); App.ui { days = d; tops = t; redraw() } } }
    override fun draw(c: Canvas) {
        c.drawColor(p.bg); T.text(c, "阅读统计", 140f, 170f, 52f, p.ink, 700); val d = days ?: return; val now = LocalDate.now()
        fun sec(x: LocalDate) = d[x.toString()] ?: 0
        val monday = now.with(java.time.temporal.TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)); val week = (0..6).sumOf { sec(monday.plusDays(it.toLong())) }
        var streak = 0; var x0 = if (sec(now) >= 60) now else now.minusDays(1); while (sec(x0) >= 60) { streak++; x0 = x0.minusDays(1) }
        val cards = listOf("今天" to Fmt.duration(sec(now).toLong()), "本周" to Fmt.duration(week.toLong()), "累计" to Fmt.duration(d.values.sumOf { it.toLong() }), "连续阅读" to "$streak 天")
        var x = 140f; val cw = (W - 280) / 4; for ((a, b) in cards) { T.text(c, a, x, 262f, 25f, p.sub); T.text(c, b, x, 318f, 42f, p.ink, 700, 0, cw - 20); x += cw }
        // 最近两周
        T.text(c, "最近两周", 140f, 430f, 28f, p.ink, 700); val n = 14; val gx = 140f; val gw = 840f; val top = 490f; val bottom = 820f; val bw = gw / n
        val mx = maxOf(1800, (0 until n).maxOf { sec(now.minusDays(it.toLong())) })
        for (i in 0 until n) {
            val day = now.minusDays((n - 1 - i).toLong()); val v = sec(day); val bx = gx + bw * i; val h = (bottom - top) * v / mx
            T.rect(c, bx + 8, bottom, bx + bw - 8, bottom + 2, p.line); if (v > 0) T.round(c, bx + 12, bottom - maxOf(6f, h), bx + bw - 12, bottom, 4f, if (day == now) p.acc else Theme.mix(p.bg, p.ink, .42f))
            if (v >= 60) T.text(c, "${v / 60}", bx + bw / 2, bottom - maxOf(6f, h) - 12, 20f, p.sub, 400, 1)
            T.text(c, if (day == now) "今天" else "${day.dayOfMonth}", bx + bw / 2, bottom + 38, 20f, if (day == now) p.ink else p.sub, if (day == now) 700 else 400, 1)
        }
        T.text(c, "单位：分钟", gx, bottom + 84, 20f, p.sub)
        T.text(c, "读得最久的书", 1100f, 430f, 28f, p.ink, 700); var y = 500f; if (tops.isEmpty()) T.text(c, "读满一分钟就会记下来", 1100f, y, 26f, p.sub)
        for ((b, s) in tops) { T.text(c, b.short, 1100f, y, 28f, p.ink, 400, 0, 430f); T.text(c, Fmt.duration(s.toLong()), W - 140, y, 26f, p.sub, 400, 2); y += 72 }
        T.text(c, "一页停留超过三分钟只按三分钟算。数据只存在这台投影仪里。", 140f, 985f, 22f, p.sub)
    }
    override fun key(e: Key): Boolean { if (e.repeat == 0 && (e.k == K.OK || e.k == K.BACK)) close(); return true }
    override fun tap(x: Float, y: Float) = close()
}

/** 关于与开源许可。 */
class AboutLayer(stage: Stage) : Layer(stage) {
    private var sc = Anim(stage); private var lic: List<String> = emptyList()
    private val intro = listOf("灯下 ${BuildConfig.VERSION_NAME}", "给投影仪和电视写的 EPUB 阅读器。不联网，没有广告，不收集任何数据。", "只有打开传书页时，才会在你家的局域网里提供传书网页；离开那一页就关掉。")
    override fun onShow() { App.bg { val t = StringBuilder(); for (f in App.ctx.assets.list("licenses") ?: emptyArray()) t.append("—— ").append(f.removeSuffix(".txt")).append(" ——\n").append(App.ctx.assets.open("licenses/$f").bufferedReader().use { it.readText() }).append("\n\n"); val l = T.wrap(t.toString().replace("\r", ""), 20f, 400, W - 280); App.ui { lic = l; redraw() } } }
    override fun draw(c: Canvas) {
        c.drawColor(p.bg); T.text(c, intro[0], 140f, 160f, 52f, p.ink, 700); T.text(c, "上下键 滚动 · 返回键 关闭", W - 140, 152f, 24f, p.sub, 400, 2); T.text(c, intro[1], 140f, 222f, 28f, p.sub); T.text(c, intro[2], 140f, 264f, 28f, p.sub)
        T.text(c, "内置字体：思源黑体、思源宋体、霞鹜文楷、Literata，均按 SIL OFL 1.1 许可使用。二维码由 ZXing 生成（Apache 2.0）。", 140f, 326f, 24f, p.ink); val top = 370f; val n = c.save(); c.clipRect(0f, top, W, H - 40)
        var i = maxOf(0, (sc.v / 30).toInt()); while (i < lic.size) { val y = top + 30 + i * 30 - sc.v; if (y > H) break; T.text(c, lic[i], 140f, y, 20f, p.sub); i++ }; c.restoreToCount(n)
    }
    override fun key(e: Key): Boolean { val m = maxOf(0f, lic.size * 30f - 600); when (e.k) { K.DOWN, K.NEXT, K.RIGHT -> sc.to(minOf(m, sc.target + 300), 140); K.UP, K.PREV, K.LEFT -> sc.to(maxOf(0f, sc.target - 300), 140); K.OK, K.BACK -> if (e.repeat == 0) close(); else -> {} }; return true }
}
