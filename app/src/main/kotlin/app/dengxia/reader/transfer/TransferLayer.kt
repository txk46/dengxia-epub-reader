package app.dengxia.reader.transfer

import android.graphics.Canvas
import app.dengxia.reader.App
import app.dengxia.reader.Logs
import app.dengxia.reader.ui.*
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.common.BitMatrix
import com.google.zxing.qrcode.QRCodeWriter

/** 二维码。 */
class Qr(text: String) {
    private val m: BitMatrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 0, EncodeHintType.CHARACTER_SET to "UTF-8"))
    fun draw(c: Canvas, x: Float, y: Float, size: Float) {
        val pad = size * .07f; T.round(c, x, y, x + size, y + size, 18f, -1); val k = (size - 2 * pad) / m.width
        for (j in 0 until m.height) { var i = 0; while (i < m.width) { if (!m.get(i, j)) { i++; continue }; var e = i; while (e < m.width && m.get(e, j)) e++; T.rect(c, x + pad + i * k, y + pad + j * k, x + pad + e * k + .4f, y + pad + (j + 1) * k + .4f, 0xFF111111.toInt()); i = e } }
    }
}

/** 传书页。离开这一页，服务立刻停止。 */
class TransferLayer(stage: Stage) : Layer(stage), HttpServer.Events {
    private class Job(val id: Int, var name: String) { var done = 0L; var total = 0L; var msg: String? = null; var ok = true }
    private var server: HttpServer? = null; private var port = 0; private var ips = emptyList<String>(); private var qr: Qr? = null; private var visited = false
    private val jobs = ArrayList<Job>()
    private var okCount = 0

    override fun onShow() { start() }
    override fun onHide() { server?.let { s -> App.bg { s.stop() } }; server = null; App.main.removeCallbacks(check) }
    override fun onPause() { onHide() }
    override fun onResume() { if (server == null && !closing) start() }
    private fun start() {
        val s = HttpServer(this); server = s
        App.bg { val p = s.start(); App.ui { port = p; refresh(); if (p == 0) stage.toast("传书服务启动失败") } }
    }
    /** 网络可能中途才连上，隔一会儿看一次。 */
    private val check = Runnable { refresh() }
    private fun refresh() {
        App.bg { val l = HttpServer.addresses(); App.ui { if (l != ips) { ips = l; qr = l.firstOrNull()?.let { Qr("http://$it:$port") }; if (l.isNotEmpty()) Logs.i("传书地址 ${l.size} 个") }; redraw() } }
        App.main.removeCallbacks(check); App.main.postDelayed(check, 3000)
    }

    override fun onVisit() = App.ui { if (!visited) { visited = true; redraw() } }
    private fun job(id: Int, n: String) = jobs.lastOrNull { it.id == id } ?: Job(id, n).also { jobs.add(it); if (jobs.size > 60) jobs.removeAt(0) }
    override fun onUpload(id: Int, name: String, done: Long, total: Long) = App.ui { val j = job(id, name); j.done = done; j.total = total; redraw() }
    override fun onResult(id: Int, name: String, ok: Boolean, msg: String) = App.ui { val j = job(id, name); j.name = name; j.ok = ok; j.msg = msg; if (ok) okCount++; redraw() }

    override fun draw(c: Canvas) {
        c.drawColor(p.bg); T.text(c, "无线传书", 140f, 180f, 56f, p.ink, 700)
        val x = 140f; val q = qr
        if (q == null) {
            T.text(c, "还没有连上网络", x, 300f, 34f, p.ink); T.text(c, "请先在投影仪的系统设置里连接无线网，这一页会自动更新。", x, 356f, 26f, p.sub)
        } else {
            T.text(c, "手机或电脑连到和投影仪同一个无线网，", x, 262f, 30f, p.sub); T.text(c, "然后扫码，或者在浏览器里输入网址：", x, 308f, 30f, p.sub)
            q.draw(c, x, 360f, 400f)
            T.text(c, "${ips[0]}:$port", x, 846f, 50f, p.ink, 700)
            if (ips.size > 1) T.text(c, "打不开的话再试：" + ips.drop(1).take(2).joinToString("、") { "$it:$port" }, x, 896f, 24f, p.sub)
            T.text(c, if (visited) "已连接。传书时请停在这一页。" else "传书时请停在这一页，传完按返回键。", x, 960f, 26f, p.sub)
        }
        val rx = 900f; val rw = W - rx - 140
        T.rect(c, rx - 70, 150f, rx - 68.5f, 960f, p.line)
        if (jobs.isEmpty()) {
            val tips = listOf("可以一次选很多本，也可以把书直接拖进网页", "苹果图书里导出的文件夹式 EPUB 会自动打包", "网页上还能上传字体、导出划线、备份和恢复")
            var y = 264f; T.text(c, "传上来的书会列在这里", rx, y, 32f, p.ink, 500); y += 70; for (t in tips) { T.circle(c, rx + 5, y - 9, 4f, p.sub); T.text(c, t, rx + 26, y, 26f, p.sub); y += 54 }
            return
        }
        T.text(c, if (okCount > 0) "已收到 $okCount 个文件" else "正在接收", rx, 180f, 32f, p.ink, 700)
        var y = 260f
        for (j in jobs.takeLast(9).reversed()) {
            T.text(c, j.name.removeSuffix(".epub"), rx, y, 28f, p.ink, 400, 0, rw - 10); val m = j.msg
            if (m == null) { val f = if (j.total > 0) j.done.toFloat() / j.total else 0f; T.round(c, rx, y + 22, rx + rw, y + 26, 2f, p.line); T.round(c, rx, y + 22, rx + rw * f, y + 26, 2f, p.acc); T.text(c, if (f >= 1f) "正在整理…" else "${(f * 100).toInt()}%", rx + rw, y + 54, 20f, p.sub, 400, 2) }
            else T.text(c, m, rx, y + 34, 22f, if (j.ok) p.sub else p.ink, if (j.ok) 400 else 500, 0, rw)
            y += 82
        }
    }
    override fun key(e: Key): Boolean { if (e.repeat == 0 && (e.k == K.OK || e.k == K.BACK)) { if (jobs.any { it.msg == null }) stage.push(ConfirmLayer(stage, "还在传书", "现在离开，没传完的书会中断。", listOf("继续传" to {}, "离开" to { close() }))) else close() }; return true }
}
