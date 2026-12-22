package app.dengxia.reader.transfer

import app.dengxia.core.epub.BookException
import app.dengxia.reader.App
import app.dengxia.reader.BuildConfig
import app.dengxia.reader.Logs
import app.dengxia.reader.data.BookRow
import app.dengxia.reader.data.Importer
import app.dengxia.reader.data.Library
import app.dengxia.reader.reader.Faces
import app.dengxia.reader.shelf.Covers
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * 局域网传书服务，只在传书页打开时运行。
 * 只接受局域网来的连接，并核对 Host 与 Origin,避免别的网页借浏览器偷偷操作。
 */
class HttpServer(private val events: Events) {
    interface Events { fun onUpload(id: Int, name: String, done: Long, total: Long); fun onResult(id: Int, name: String, ok: Boolean, msg: String); fun onVisit() }

    private var ss: ServerSocket? = null
    /** 浏览器会同时占着好几条空闲连接，线程不能定死，否则第二台设备要排队。 */
    private val pool = ThreadPoolExecutor(0, 32, 10, TimeUnit.SECONDS, SynchronousQueue())
    private val conns = ConcurrentHashMap.newKeySet<Socket>()
    private val seq = AtomicInteger()
    @Volatile private var stopped = false
    var port = 0; private set

    /** 启动，成功返回端口号。 */
    fun start(): Int {
        for (p in intArrayOf(8686, 8687, 8688, 18686, 0)) try { ss = ServerSocket().apply { reuseAddress = true; bind(InetSocketAddress(p), 32) }; break } catch (e: Exception) { Logs.i("端口 $p 被占用") }
        val s = ss ?: return 0; port = s.localPort
        Thread({ while (!stopped) try { val c = s.accept(); try { pool.execute { serve(c) } } catch (e: java.util.concurrent.RejectedExecutionException) { c.close() } } catch (e: Exception) { if (!stopped) Logs.e("传书服务出错", e) else break } }, "http").start()
        Logs.i("传书服务已启动，端口 $port"); return port
    }
    fun stop() { stopped = true; try { ss?.close() } catch (_: Exception) {}; for (c in conns) try { c.close() } catch (_: Exception) {}; pool.shutdownNow(); Logs.i("传书服务已停止") }

    private class Req(val method: String, val path: String, val query: Map<String, String>, val head: Map<String, String>, val len: Long, val body: InputStream)
    private class Reply(val code: Int, val type: String, val body: ByteArray, val file: File? = null, val extra: Map<String, String> = emptyMap())

    private fun local(a: InetAddress) = a.isLoopbackAddress || a.isSiteLocalAddress || a.isLinkLocalAddress || (a.address.size == 16 && (a.address[0].toInt() and 0xFE) == 0xFC) || (a is Inet4Address && (a.address[0].toInt() and 255) == 100 && (a.address[1].toInt() and 0xC0) == 64)

    private fun serve(c: Socket) {
        conns.add(c)
        c.use { sock ->
            try {
                if (stopped || !local(sock.inetAddress)) return
                sock.soTimeout = 30_000; sock.tcpNoDelay = true
                val ins = BufferedInputStream(sock.getInputStream(), 1 shl 16); val out = sock.getOutputStream()
                while (!stopped) {
                    val r = try { read(ins, out) } catch (e: java.net.SocketTimeoutException) { null } ?: return
                    if (stopped) return
                    val rep = try { handle(r) } catch (e: BookException) { json(JSONObject().put("ok", false).put("msg", e.message), 422) } catch (e: Exception) { Logs.e("处理 ${r.method} ${r.path} 出错", e); json(JSONObject().put("ok", false).put("msg", e.message ?: "出错了"), 500) }
                    // 没读完的请求体先读掉，连接才能继续用；太长就直接断开
                    val left = (r.body as Body).left; val keep = left < 1 shl 20 && r.head["connection"]?.lowercase() != "close"
                    if (keep && left > 0) r.body.drain()
                    write(out, rep, keep, r.method == "HEAD"); if (!keep) return
                }
            } catch (_: java.io.IOException) {} catch (e: Throwable) { Logs.e("传书连接出错", e) } finally { conns.remove(c) }
        }
    }

    private class Body(private val s: InputStream, var left: Long) : InputStream() {
        override fun read(): Int { if (left <= 0) return -1; val b = s.read(); if (b >= 0) left--; return b }
        override fun read(b: ByteArray, o: Int, n: Int): Int { if (left <= 0) return -1; val k = s.read(b, o, minOf(n.toLong(), left).toInt()); if (k > 0) left -= k; return k }
        fun drain() { val b = ByteArray(8192); while (left > 0 && read(b, 0, b.size) > 0) {} }
    }

    private fun readLine(s: InputStream): String? { val b = java.io.ByteArrayOutputStream(128); while (true) { val c = s.read(); if (c < 0) return if (b.size() == 0) null else b.toString("UTF-8"); if (c == 10) break; if (c != 13) b.write(c); if (b.size() > 16384) return null }; return b.toString("UTF-8") }
    private fun read(s: InputStream, out: OutputStream): Req? {
        val l = readLine(s) ?: return null; val a = l.split(' '); if (a.size < 3) return null
        val h = HashMap<String, String>(); while (true) { val x = readLine(s) ?: return null; if (x.isEmpty()) break; val i = x.indexOf(':'); if (i > 0) h[x.substring(0, i).trim().lowercase()] = x.substring(i + 1).trim(); if (h.size > 100) return null }
        val q = HashMap<String, String>(); a[1].substringAfter('?', "").split('&').forEach { val i = it.indexOf('='); if (i > 0) q[it.substring(0, i)] = URLDecoder.decode(it.substring(i + 1), "UTF-8") }
        if (h["expect"]?.contains("100-continue", true) == true) { out.write("HTTP/1.1 100 Continue\r\n\r\n".toByteArray()); out.flush() }
        val n = h["content-length"]?.toLongOrNull() ?: 0L
        return Req(a[0], a[1].substringBefore('?'), q, h, n, Body(s, n))
    }

    private fun write(o: OutputStream, r: Reply, keep: Boolean, headOnly: Boolean) {
        val n = r.file?.length() ?: r.body.size.toLong(); val sb = StringBuilder("HTTP/1.1 ${r.code} ${when (r.code) { 200 -> "OK"; 403 -> "Forbidden"; 404 -> "Not Found"; else -> "Error" }}\r\n")
        sb.append("Content-Type: ${r.type}\r\nContent-Length: $n\r\nConnection: ${if (keep) "keep-alive" else "close"}\r\nX-Content-Type-Options: nosniff\r\nX-Frame-Options: DENY\r\nReferrer-Policy: no-referrer\r\n")
        if ("Cache-Control" !in r.extra) sb.append("Cache-Control: no-store\r\n"); for ((k, v) in r.extra) sb.append("$k: $v\r\n"); sb.append("\r\n")
        o.write(sb.toString().toByteArray()); if (!headOnly) { if (r.file != null) r.file.inputStream().use { it.copyTo(o, 1 shl 16) } else o.write(r.body) }; o.flush()
    }

    private fun json(o: Any, code: Int = 200) = Reply(code, "application/json; charset=utf-8", o.toString().toByteArray())
    private fun text(s: String, type: String, name: String) = Reply(200, type, s.toByteArray(), null, mapOf("Content-Disposition" to "attachment; filename*=UTF-8''" + URLEncoder.encode(name, "UTF-8").replace("+", "%20")))

    /** Host 必须是本机的 IP 或 localhost,挡住域名重绑定；写操作的 Origin 也必须是自己。 */
    private fun allowed(r: Req): Boolean {
        val h = r.head["host"] ?: return false; val name = h.substringBeforeLast(':').trim('[', ']')
        if (name != "localhost" && !name.matches(Regex("[0-9.]+|[0-9a-fA-F:%]+"))) return false
        if (r.method == "GET" || r.method == "HEAD") return true
        val o = r.head["origin"]; if (o != null && o.substringAfter("://") != h) return false
        return r.head["x-dengxia"] == "1"
    }

    private fun handle(r: Req): Reply {
        if (!allowed(r)) return Reply(403, "text/plain; charset=utf-8", "不允许的来源".toByteArray())
        if (r.method == "GET" || r.method == "HEAD") return get(r)
        if (r.method != "POST") return Reply(405, "text/plain", ByteArray(0))
        return post(r)
    }

    private fun get(r: Req): Reply = when (r.path) {
        "/", "/index.html" -> { events.onVisit(); Reply(200, "text/html; charset=utf-8", asset("index.html"), null, mapOf("Content-Security-Policy" to "default-src 'self'; style-src 'self' 'unsafe-inline'; script-src 'self' 'unsafe-inline'; img-src 'self' data: blob:; frame-ancestors 'none'; base-uri 'none'; form-action 'none'")) }
        "/api/books" -> json(state())
        "/api/export" -> text(Library.exportMarks(), "text/markdown; charset=utf-8", "灯下-划线与批注.md")
        "/api/backup" -> text(Library.backup(), "application/json; charset=utf-8", "灯下-备份-${java.time.LocalDate.now()}.json")
        "/api/log" -> text(Logs.text(), "text/plain; charset=utf-8", "灯下-诊断日志.txt")
        else -> if (r.path.startsWith("/cover/")) { val b = r.path.substring(7).toLongOrNull()?.let { Library.get(it) }; if (b != null && b.hasCover && b.cover.exists()) Reply(200, "image/jpeg", ByteArray(0), b.cover, mapOf("Cache-Control" to "private, max-age=3600")) else Reply(404, "text/plain", ByteArray(0)) } else Reply(404, "text/plain", ByteArray(0))
    }
    private fun asset(n: String) = App.ctx.assets.open("web/$n").use { it.readBytes() }

    private fun state(): JSONObject {
        val a = JSONArray(); for (b in Library.list(0, 0)) a.put(JSONObject().put("id", b.id).put("title", b.title).put("author", b.author).put("size", b.size).put("progress", b.progress.toDouble()).put("state", b.state).put("cover", b.hasCover))
        val f = JSONArray(); for (x in Faces.userFonts()) f.put(x)
        return JSONObject().put("version", BuildConfig.VERSION_NAME).put("books", a).put("fonts", f).put("marks", Library.markCount()).put("free", App.ctx.filesDir.usableSpace)
    }

    /** 每个接收任务都要有结局：成功、失败还是半路断开，画面上那一条都会收尾。[run] 返回显示的名字和说明。 */
    private fun task(name: String, run: (Int) -> Triple<String, String, JSONObject>): Reply {
        val id = seq.incrementAndGet()
        fun fail(m: String): Nothing { events.onResult(id, name, false, m); throw BookException(m) }
        try { val (title, msg, o) = run(id); events.onResult(id, title, true, msg); return json(o.put("ok", true)) }
        catch (e: BookException) { fail(e.message ?: "没有成功") }
        catch (e: java.io.IOException) { Logs.i("接收中断 ${e.message}"); fail(if (e.message?.contains("ENOSPC") == true) "投影仪存储空间不够" else "传输中断") }
        catch (e: Throwable) { Logs.e("接收 $name 出错", e); fail(if (e is OutOfMemoryError) "文件太大，内存不够" else "没有成功") }
    }

    private fun save(id: Int, r: Req, to: File, name: String) {
        if (r.len <= 0) throw BookException("文件是空的")
        if (r.len > App.ctx.filesDir.usableSpace - (60L shl 20)) throw BookException("投影仪存储空间不够")
        var n = 0L; var at = 0L; val b = ByteArray(1 shl 16)
        to.outputStream().use { o -> while (n < r.len) { val k = r.body.read(b, 0, b.size); if (k < 0) throw BookException("传输中断"); o.write(b, 0, k); n += k; val t = System.currentTimeMillis(); if (t - at > 120 || n == r.len) { at = t; events.onUpload(id, name, n, r.len) } } }
    }

    private fun post(r: Req): Reply {
        when (r.path) {
            "/api/upload" -> {
                val name = File(r.query["name"] ?: "book.epub").name.take(200); val t = File(Importer.tmpDir, "up-${System.nanoTime()}.epub")
                return task(name) { id -> try { save(id, r, t, name); val x = Importer.import(t, name, true); Triple(x.title, if (x.dup) "书架上已经有了" else "已加入书架", JSONObject().put("dup", x.dup).put("title", x.title).put("id", x.id)) } finally { t.delete() } }
            }
            "/api/font" -> {
                val name = File(r.query["name"] ?: "font.ttf").name.replace(Regex("[\\\\/:*?\"<>|]"), "_").take(120); val t = File(Faces.userDir, ".tmp-${System.nanoTime()}")
                return task(name) { id ->
                    try {
                        save(id, r, t, name); if (!Faces.valid(t)) throw BookException("这不是能用的字体文件（支持 TTF、OTF）")
                        val d = File(Faces.userDir, name); if (d.exists()) d.delete(); if (!t.renameTo(d)) throw BookException("字体没有存下来"); Triple(name, "字体已安装", JSONObject().put("title", name))
                    } finally { t.delete() }
                }
            }
            "/api/font/delete" -> { val n = File(r.query["name"] ?: "").name; val f = File(Faces.userDir, n); if (n.isNotEmpty() && f.isFile) f.delete(); with(app.dengxia.reader.data.Prefs) { if (cjkFont == "user:$n") cjkFont = "sans"; if (latinFont == "user:$n") latinFont = "auto" }; return json(JSONObject().put("ok", true)) }
            "/api/delete" -> { val b = r.query["id"]?.toLongOrNull()?.let { Library.get(it) } ?: throw BookException("找不到这本书"); Library.delete(b); App.ui { Covers.forget(b.id) }; return json(JSONObject().put("ok", true)) }
            "/api/state" -> { val b = r.query["id"]?.toLongOrNull()?.let { Library.get(it) } ?: throw BookException("找不到这本书"); Library.setState(b.id, if (r.query["s"] == "done") BookRow.DONE else BookRow.NEW); return json(JSONObject().put("ok", true)) }
            "/api/restore" -> {
                val t = File(Importer.tmpDir, "restore-${System.nanoTime()}")
                return task("备份") { id ->
                    try {
                        if (r.len > 64 shl 20) throw BookException("备份文件太大")
                        save(id, r, t, "备份"); val (a, b) = try { Library.restore(t.readText()) } catch (e: org.json.JSONException) { throw BookException("这不是灯下的备份文件") } catch (e: IllegalArgumentException) { throw BookException(e.message ?: "备份文件不对") }
                        Triple("阅读数据", "已恢复 $a 本" + if (b > 0) "\uFF0C另有 $b 本等书传上来后自动接上" else "", JSONObject().put("applied", a).put("pending", b))
                    } finally { t.delete() }
                }
            }
        }
        return Reply(404, "text/plain", ByteArray(0))
    }

    companion object {
        /** 本机的局域网地址，无线网优先。 */
        fun addresses(): List<String> = try {
            NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback && !it.name.startsWith("tun") && !it.name.startsWith("ppp") && !it.name.startsWith("rmnet") && !it.name.startsWith("dummy") }
                .sortedBy { if (it.name.startsWith("wlan")) 0 else if (it.name.startsWith("eth")) 1 else 2 }.flatMap { n -> n.inetAddresses.toList().filter { it is Inet4Address && !it.isLoopbackAddress }.map { it.hostAddress!! } }.distinct()
        } catch (e: Exception) { emptyList() }
    }
}
