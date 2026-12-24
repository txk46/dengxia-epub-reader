package app.dengxia.reader.shelf

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import app.dengxia.core.epub.BookException
import app.dengxia.reader.App
import app.dengxia.reader.Logs
import app.dengxia.reader.MainActivity
import app.dengxia.reader.data.Importer
import app.dengxia.reader.ui.*
import java.io.File

/** 从 U 盘（也包括机身存储）找 EPUB 并导入。 */
class UsbLayer(stage: Stage) : Layer(stage) {
    private class Item(val f: File, val where: String, val size: Long, var on: Boolean = true)
    private var items = ArrayList<Item>(); private var state = 0 /* 0 扫描中 1 选择 2 导入中 3 完成 */; private var msg = ""; private var now = ""
    private var ok = 0; private var dup = 0; private val bad = ArrayList<Pair<String, String>>(); private var n = 0
    private val list = Lister(this, 84f); private var zone = 0; private var bi = 0
    @Volatile private var cancel = false

    override fun onShow() = begin()
    /** 没有权限就先问，问过被拒绝的，按「重新扫描」会再问一次。 */
    private fun begin() {
        val a = stage.context as MainActivity
        if (Build.VERSION.SDK_INT >= 23 && a.checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            a.onPermission = { g -> if (g) scan() else { state = 1; msg = "没有读取存储的权限。可以在投影仪的系统设置里打开，或者改用无线传书。"; redraw() } }
            a.requestPermissions(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE), 7)
        } else scan()
    }
    override fun onHide() { cancel = true }

    private fun roots(): List<Pair<File, String>> {
        val l = ArrayList<Pair<File, String>>(); val inner = Environment.getExternalStorageDirectory()
        fun add(f: File, n: String) { if (f.isDirectory && f.canRead() && l.none { it.first.path == f.path } && (f.list()?.isNotEmpty() == true)) l.add(f to n) }
        // 直接问系统有哪些盘。别用 getExternalFilesDirs：这么一问，系统会在每个盘上建一个空的 Android/data/…
        try { (App.ctx.getSystemService(Context.STORAGE_SERVICE) as StorageManager).storageVolumes.forEach { v -> v.uuid?.let { add(File("/storage/$it"), "U 盘") } } } catch (_: Exception) {}
        for (base in listOf("/storage", "/mnt/media_rw", "/mnt/usb_storage", "/mnt/usb", "/mnt/usbhost")) File(base).listFiles()?.forEach { if (it.name !in setOf("emulated", "self", "sdcard0", "enterprise")) add(it, "U 盘") }
        try { File("/proc/mounts").forEachLine { x -> val p = x.split(' ').getOrNull(1) ?: return@forEachLine; if ((p.startsWith("/storage/") || p.startsWith("/mnt/usb")) && "emulated" !in p && "self" !in p) add(File(p), "U 盘") } } catch (_: Exception) {}
        add(inner, "机身"); return l
    }
    private fun scan() {
        state = 0; redraw()
        Thread({
            val out = ArrayList<Item>(); val rs = roots(); Logs.i("扫描存储：" + rs.joinToString { it.first.path })
            for ((r, w) in rs) walk(r, r, w, 0, out)
            out.sortWith(compareBy({ it.where != "U 盘" }, { it.f.name.lowercase() }))
            App.ui { items = out; state = 1; list.reset(out.size); zone = 0; bi = 0
                msg = if (out.isEmpty()) (if (rs.none { it.second == "U 盘" }) "没有发现 U 盘。插好后等几秒，再按「重新扫描」。" else "没有找到 EPUB 文件。") else ""; redraw() }
        }, "usb").start()
    }
    private fun walk(root: File, d: File, where: String, depth: Int, out: ArrayList<Item>) {
        if (depth > 8 || cancel || out.size >= 3000) return
        for (f in d.listFiles() ?: return) {
            val n = f.name; if (n.startsWith(".")) continue
            if (f.isDirectory) {
                if (n.endsWith(".epub", true) && File(f, "META-INF").isDirectory) out.add(Item(f, where, f.walkTopDown().filter { it.isFile }.sumOf { it.length() }))
                else if (n != "Android" && n != "\$RECYCLE.BIN" && n != "System Volume Information") walk(root, f, where, depth + 1, out)
            } else if (n.endsWith(".epub", true) && f.length() > 100) out.add(Item(f, where, f.length()))
        }
    }

    private fun start() {
        val todo = items.filter { it.on }; if (todo.isEmpty()) { stage.toast("先选几本书"); return }
        state = 2; ok = 0; dup = 0; bad.clear(); n = todo.size; cancel = false
        Thread({
            for (i in todo) {
                if (cancel) break
                App.ui { now = i.f.name; redraw() }
                try { val r = Importer.import(i.f); App.ui { if (r.dup) dup++ else ok++; redraw() } } catch (e: Exception) { if (e !is BookException) Logs.e("导入 ${i.f.name} 出错", e); App.ui { bad.add(i.f.name to (if (!i.f.exists()) "找不到文件，U 盘可能被拔掉了" else (if (e is BookException) e.message else null) ?: "文件读取出错")); redraw() } }
            }
            App.ui { state = 3; redraw() }
        }, "import").start()
    }

    private fun buttons() = when (state) { 1 -> if (items.isEmpty()) listOf("重新扫描", "返回") else listOf("导入 ${items.count { it.on }} 本", if (items.all { it.on }) "全不选" else "全选", "重新扫描"); 3 -> listOf("回到书架"); else -> emptyList() }
    private fun press(s: String) { when { s.startsWith("导入") -> start(); s == "全选" -> items.forEach { it.on = true }; s == "全不选" -> items.forEach { it.on = false }; s == "重新扫描" -> begin(); s == "回到书架" -> stage.home(); else -> close() } }

    override fun draw(c: Canvas) {
        c.drawColor(p.bg); val x = 140f; T.text(c, "从 U 盘导入", x, 150f, 52f, p.ink, 700)
        when (state) {
            0 -> T.text(c, "正在查找 EPUB…", x, 260f, 30f, p.sub)
            2, 3 -> {
                val d = ok + dup + bad.size; T.text(c, if (state == 2) "正在导入 ${minOf(d + 1, n)} / $n" else "导入完成", x, 250f, 34f, p.ink, 500); T.round(c, x, 286f, W - x, 292f, 3f, p.line); T.round(c, x, 286f, x + (W - 2 * x) * d / maxOf(1, n), 292f, 3f, p.acc)
                T.text(c, if (state == 2) now.removeSuffix(".epub") else "新增 $ok 本" + (if (dup > 0) "，$dup 本书架上已有" else "") + (if (bad.isNotEmpty()) "，${bad.size} 本没能导入" else ""), x, 346f, 28f, p.sub, 400, 0, W - 2 * x)
                var y = 430f; for ((a, b) in bad.takeLast(8)) { T.text(c, a, x, y, 26f, p.ink, 400, 0, 900f); T.text(c, b, W - x, y, 26f, p.sub, 400, 2, 620f); y += 52 }
            }
        }
        val bs = buttons(); var bx = x - 4; val by = 200f
        if (state == 1) {
            for ((k, b) in bs.withIndex()) { val w = T.width(b, 28f, 500) + 68; button(c, b, bx, by, w, zone == 0 && bi == k) { zone = 0; bi = k; press(b) }; bx += w + 16 }
            if (msg.isNotEmpty()) T.lines(c, T.wrap(msg, 28f, 400, W - 2 * x), x, 340f, 28f, 46f, p.sub)
            list.draw(c, x - 24, 300f, W - 2 * x + 48, H - 330) { i, y, o ->
                val it = items[i]; val on = o && zone == 1; if (on) T.pill(c, x - 24, y + 4, W - x + 24, y + 80, p.acc); val ink = if (on) p.onAcc else p.ink; val cy = y + 42
                T.ring(c, x + 4, cy - 15, x + 34, cy + 15, 7f, 2.5f, if (on) p.onAcc else p.sub); if (it.on) T.check(c, x + 19, cy, 22f, ink)
                T.text(c, it.f.name.removeSuffix(".epub"), x + 62, cy + 28 * .38f, 28f, ink, 400, 0, W - 2 * x - 420); T.text(c, "${it.where} · ${Fmt.size(it.size)}", W - x - 8, cy + 24 * .38f, 24f, if (on) Theme.mix(p.acc, p.onAcc, .72f) else p.sub, 400, 2)
            }
        } else if (state == 3) button(c, bs[0], x, 900f, T.width(bs[0], 28f, 500) + 68, true) { close() }
    }
    private fun button(c: Canvas, s: String, x: Float, y: Float, w: Float, on: Boolean, f: () -> Unit) { if (on) T.pill(c, x, y, x + w, y + 64, p.acc) else T.ring(c, x, y, x + w, y + 64, 32f, 1.5f, p.line); T.text(c, s, x + w / 2, y + 32 + 28 * .38f, 28f, if (on) p.onAcc else p.ink, 500, 1); hit(x, y, x + w, y + 64, f) }

    override fun key(e: Key): Boolean {
        when (state) {
            0 -> return e.k != K.BACK
            2 -> { if (e.k == K.BACK && e.repeat == 0) stage.push(ConfirmLayer(stage, "停止导入？", "已经导入的书会保留。", listOf("继续导入" to {}, "停止" to { cancel = true }))); return true }
            3 -> { if (e.repeat == 0 && (e.k == K.OK || e.k == K.BACK)) close(); return true }
        }
        val bs = buttons()
        if (zone == 0) when (e.k) { K.LEFT -> bi = maxOf(0, bi - 1); K.RIGHT -> bi = minOf(bs.size - 1, bi + 1); K.DOWN -> if (items.isNotEmpty()) zone = 1; K.OK -> if (e.repeat == 0) press(bs[minOf(bi, bs.size - 1)]); K.BACK -> return false; else -> {} }
        else when (e.k) { K.UP -> if (!list.step(-1, e.repeat) && e.repeat == 0) zone = 0; K.DOWN -> list.step(1, e.repeat); K.PREV -> list.move(-8); K.NEXT -> list.move(8); K.OK -> items.getOrNull(list.i)?.let { it.on = !it.on }; K.BACK -> { zone = 0 }; else -> {} }
        return true
    }
}
