package app.dengxia.reader.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import app.dengxia.core.layout.BookMetrics
import app.dengxia.reader.App
import app.dengxia.reader.Logs
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.Collator
import java.time.LocalDate
import java.util.Locale

/** 书架上的一本书。 */
class BookRow(
    @JvmField val id: Long, @JvmField val file: String, @JvmField val title: String, @JvmField val author: String, @JvmField val lang: String,
    @JvmField val publisher: String, @JvmField val desc: String, @JvmField val added: Long, @JvmField var opened: Long,
    @JvmField var spine: Int, @JvmField var offset: Int, @JvmField var progress: Float, @JvmField var state: Int, @JvmField var fav: Boolean,
    @JvmField val size: Long, @JvmField val seconds: Long, @JvmField val hash: String, @JvmField val metrics: String, @JvmField val hasCover: Boolean,
) {
    val path get() = File(Library.books, file)
    val cover get() = File(Library.covers, "$id.jpg")
    /** 主标题：去掉副标题和括号里的宣传语，书架上看着清爽。 */
    val short: String by lazy {
        var e = title.length
        for (i in title.indices) if (i >= 2 && (title[i] in ":([" || title[i] in "\uFF1A\uFF08\u3010\u3014\u2014" || title.startsWith(" - ", i))) { e = i; break }
        if (title.substring(0, e).all { it.isDigit() || it == ' ' }) e = title.length         // 「2001: 太空漫游」这类不能只留数字
        title.substring(0, e).trim().trim('\u300A', '\u300B').ifEmpty { title }
    }
    val key: String by lazy { Pinyin.key(title) }
    val authorKey: String by lazy { Pinyin.key(author) }

    companion object { const val NEW = 0; const val READING = 1; const val DONE = 2 }
}

/** 划线。note 非空时带批注。 */
class Mark(@JvmField val id: Long, @JvmField val book: Long, @JvmField val spine: Int, @JvmField val start: Int, @JvmField val end: Int, @JvmField val text: String, @JvmField val note: String, @JvmField val time: Long)
class Bookmark(@JvmField val id: Long, @JvmField val book: Long, @JvmField val spine: Int, @JvmField val offset: Int, @JvmField val text: String, @JvmField val time: Long)

/** 书库：书目、进度、书签、划线、阅读时长，以及导入导出。 */
object Library {
    private class Db(c: Context) : SQLiteOpenHelper(c, "library.db", null, 1) {
        override fun onConfigure(db: SQLiteDatabase) { db.enableWriteAheadLogging() }
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL("CREATE TABLE books(id INTEGER PRIMARY KEY AUTOINCREMENT, file TEXT NOT NULL, title TEXT NOT NULL, author TEXT NOT NULL, lang TEXT NOT NULL, publisher TEXT NOT NULL, descr TEXT NOT NULL, added INTEGER NOT NULL, opened INTEGER NOT NULL DEFAULT 0, spine INTEGER NOT NULL DEFAULT 0, pos INTEGER NOT NULL DEFAULT 0, progress REAL NOT NULL DEFAULT 0, state INTEGER NOT NULL DEFAULT 0, fav INTEGER NOT NULL DEFAULT 0, size INTEGER NOT NULL, seconds INTEGER NOT NULL DEFAULT 0, hash TEXT NOT NULL, metrics TEXT NOT NULL DEFAULT '', cover INTEGER NOT NULL DEFAULT 0)")
            db.execSQL("CREATE INDEX books_hash ON books(hash)")
            db.execSQL("CREATE TABLE marks(id INTEGER PRIMARY KEY AUTOINCREMENT, book INTEGER NOT NULL, spine INTEGER NOT NULL, a INTEGER NOT NULL, b INTEGER NOT NULL, text TEXT NOT NULL, note TEXT NOT NULL DEFAULT '', time INTEGER NOT NULL)")
            db.execSQL("CREATE TABLE bookmarks(id INTEGER PRIMARY KEY AUTOINCREMENT, book INTEGER NOT NULL, spine INTEGER NOT NULL, pos INTEGER NOT NULL, text TEXT NOT NULL, time INTEGER NOT NULL)")
            db.execSQL("CREATE TABLE reading(day TEXT NOT NULL, book INTEGER NOT NULL, seconds INTEGER NOT NULL, pages INTEGER NOT NULL, PRIMARY KEY(day, book))")
            db.execSQL("CREATE TABLE counts(book INTEGER NOT NULL, k TEXT NOT NULL, data BLOB NOT NULL, time INTEGER NOT NULL, PRIMARY KEY(book, k))")
        }
        override fun onUpgrade(db: SQLiteDatabase, o: Int, n: Int) {}
    }

    private lateinit var helper: Db
    private val db get() = helper.writableDatabase
    lateinit var books: File private set
    lateinit var covers: File private set
    /** 书目有变化时加一，书架据此刷新。 */
    @Volatile var version = 0; private set
    private fun changed() { version++ }

    fun init(c: Context) {
        books = File(c.filesDir, "books").apply { mkdirs() }; covers = File(c.filesDir, "covers").apply { mkdirs() }
        helper = Db(c)
        App.bg { File(c.cacheDir, "upload").deleteRecursively() }
    }

    private const val COLS = "id,file,title,author,lang,publisher,descr,added,opened,spine,pos,progress,state,fav,size,seconds,hash,metrics,cover"
    private fun row(c: Cursor) = BookRow(c.getLong(0), c.getString(1), c.getString(2), c.getString(3), c.getString(4), c.getString(5), c.getString(6), c.getLong(7), c.getLong(8), c.getInt(9), c.getInt(10), c.getFloat(11), c.getInt(12), c.getInt(13) != 0, c.getLong(14), c.getLong(15), c.getString(16), c.getString(17), c.getInt(18) != 0)
    private fun <T> query(sql: String, vararg a: Any, f: (Cursor) -> T): List<T> = db.rawQuery(sql, Array(a.size) { a[it].toString() }).use { c -> val l = ArrayList<T>(c.count); while (c.moveToNext()) l.add(f(c)); l }

    // ---------- 书目 ----------

    fun all(): List<BookRow> = query("SELECT $COLS FROM books") { row(it) }
    fun get(id: Long): BookRow? = query("SELECT $COLS FROM books WHERE id=?", id) { row(it) }.firstOrNull()
    fun byHash(h: String): BookRow? = query("SELECT $COLS FROM books WHERE hash=?", h) { row(it) }.firstOrNull()
    fun count(): Int = query("SELECT COUNT(*) FROM books") { it.getInt(0) }.first()
    fun lastRead(): BookRow? = query("SELECT $COLS FROM books WHERE opened>0 ORDER BY opened DESC LIMIT 1") { row(it) }.firstOrNull()

    val FILTERS = listOf("全部", "在读", "未读", "读完", "收藏")
    val SORTS = listOf("最近", "书名", "作者")

    /** 按作者排序时,跳过名字前面括号里的国别。 */
    private val nation = Regex("^\\s*[\\[(\u3010\u3014\uFF08\uFF3B][^\\])\u3011\u3015\uFF09\uFF3D]{1,8}[\\])\u3011\u3015\uFF09\uFF3D]\\s*")
    fun list(filter: Int, sort: Int): List<BookRow> {
        val l = all().filter { when (filter) { 1 -> it.state == BookRow.READING; 2 -> it.state == BookRow.NEW; 3 -> it.state == BookRow.DONE; 4 -> it.fav; else -> true } }
        val co = Collator.getInstance(Locale.CHINA)
        return when (sort) {
            1 -> { val k = l.associate { it.id to co.getCollationKey(it.short.trimStart { c -> !c.isLetterOrDigit() }) }; l.sortedBy { k[it.id] } }
            2 -> { val k = l.associate { it.id to co.getCollationKey(it.author.replace(nation, "").ifEmpty { "\uFFFD" }) }; l.sortedWith(compareBy({ k[it.id] }, { it.added })) }
            else -> l.sortedByDescending { maxOf(it.opened, it.added) }
        }
    }

    fun insert(file: String, title: String, author: String, lang: String, publisher: String, desc: String, size: Long, hash: String, metrics: String, cover: Boolean): Long {
        val v = ContentValues(); v.put("file", file); v.put("title", title); v.put("author", author); v.put("lang", lang); v.put("publisher", publisher); v.put("descr", desc); v.put("added", System.currentTimeMillis()); v.put("size", size); v.put("hash", hash); v.put("metrics", metrics); v.put("cover", if (cover) 1 else 0)
        return db.insertOrThrow("books", null, v).also { changed() }
    }
    fun setCover(id: Long) { db.execSQL("UPDATE books SET cover=1 WHERE id=$id"); changed() }

    fun saveProgress(id: Long, spine: Int, offset: Int, progress: Float, touch: Boolean = true) = App.write {
        db.execSQL("UPDATE books SET spine=?,pos=?,progress=?,state=CASE WHEN state=0 THEN 1 ELSE state END" + (if (touch) ",opened=${System.currentTimeMillis()}" else "") + " WHERE id=?", arrayOf<Any>(spine, offset, progress, id)); changed()
    }
    fun setState(id: Long, s: Int) { db.execSQL("UPDATE books SET state=$s" + (if (s == BookRow.NEW) ",spine=0,pos=0,progress=0,opened=0" else "") + " WHERE id=$id"); changed() }
    fun setFav(id: Long, f: Boolean) { db.execSQL("UPDATE books SET fav=${if (f) 1 else 0} WHERE id=$id"); changed() }

    fun delete(b: BookRow) {
        db.beginTransaction()
        try { for (t in listOf("marks", "bookmarks", "counts")) db.delete(t, "book=?", arrayOf(b.id.toString())); db.delete("books", "id=?", arrayOf(b.id.toString())); db.setTransactionSuccessful() } finally { db.endTransaction() }
        b.path.delete(); b.cover.delete(); if (Prefs.lastBook == b.id) Prefs.lastBook = -1
        changed(); Logs.i("删除书籍 ${b.id}")
    }

    fun metricsToString(m: BookMetrics) = "${m.bodySize},${m.bodyIndent},${m.insetL},${m.insetR},${m.cjk}"
    fun metricsOf(s: String): BookMetrics? = try { val a = s.split(','); if (a.size < 5) null else BookMetrics(a[0].toFloat(), a[1].toFloat(), a[2].toFloat(), a[3].toFloat(), a[4].toBoolean()) } catch (e: Exception) { null }

    // ---------- 书签与划线 ----------

    fun bookmarks(book: Long): List<Bookmark> = query("SELECT id,book,spine,pos,text,time FROM bookmarks WHERE book=? ORDER BY spine,pos", book) { Bookmark(it.getLong(0), it.getLong(1), it.getInt(2), it.getInt(3), it.getString(4), it.getLong(5)) }
    fun addBookmark(book: Long, spine: Int, pos: Int, text: String) { val v = ContentValues(); v.put("book", book); v.put("spine", spine); v.put("pos", pos); v.put("text", text); v.put("time", System.currentTimeMillis()); db.insert("bookmarks", null, v) }
    fun deleteBookmark(id: Long) { db.delete("bookmarks", "id=?", arrayOf(id.toString())) }

    private fun mark(c: Cursor) = Mark(c.getLong(0), c.getLong(1), c.getInt(2), c.getInt(3), c.getInt(4), c.getString(5), c.getString(6), c.getLong(7))
    fun marks(book: Long): List<Mark> = query("SELECT id,book,spine,a,b,text,note,time FROM marks WHERE book=? ORDER BY spine,a", book) { mark(it) }
    fun addMark(book: Long, spine: Int, a: Int, b: Int, text: String, note: String = "", time: Long = System.currentTimeMillis()): Long { val v = ContentValues(); v.put("book", book); v.put("spine", spine); v.put("a", a); v.put("b", b); v.put("text", text); v.put("note", note); v.put("time", time); return db.insert("marks", null, v) }
    fun setNote(id: Long, note: String) { val v = ContentValues(); v.put("note", note); db.update("marks", v, "id=?", arrayOf(id.toString())) }
    fun deleteMark(id: Long) { db.delete("marks", "id=?", arrayOf(id.toString())) }
    fun markCount(): Int = query("SELECT COUNT(*) FROM marks") { it.getInt(0) }.first()

    // ---------- 页数缓存 ----------

    fun counts(book: Long, key: String): ByteArray? = query("SELECT data FROM counts WHERE book=? AND k=?", book, key) { it.getBlob(0) }.firstOrNull()
    fun saveCounts(book: Long, key: String, data: ByteArray) {
        db.execSQL("INSERT OR REPLACE INTO counts(book,k,data,time) VALUES(?,?,?,?)", arrayOf<Any>(book, key, data, System.currentTimeMillis()))
        db.execSQL("DELETE FROM counts WHERE book=? AND k NOT IN (SELECT k FROM counts WHERE book=? ORDER BY time DESC LIMIT 4)", arrayOf<Any>(book, book))
    }

    // ---------- 阅读统计 ----------

    fun addReading(book: Long, seconds: Int, pages: Int) = App.write {
        val day = LocalDate.now().toString()
        db.execSQL("INSERT OR IGNORE INTO reading(day,book,seconds,pages) VALUES(?,?,0,0)", arrayOf<Any>(day, book))
        db.execSQL("UPDATE reading SET seconds=seconds+?,pages=pages+? WHERE day=? AND book=?", arrayOf<Any>(seconds, pages, day, book))
        db.execSQL("UPDATE books SET seconds=seconds+? WHERE id=?", arrayOf<Any>(seconds, book))
    }
    /** 每天的阅读秒数。 */
    fun days(): Map<String, Int> = query("SELECT day,SUM(seconds) FROM reading GROUP BY day") { it.getString(0) to it.getInt(1) }.toMap()
    fun topBooks(n: Int): List<Pair<BookRow, Int>> = all().filter { it.seconds >= 60 }.sortedByDescending { it.seconds }.take(n).map { it to it.seconds.toInt() }

    // ---------- 备份与导出 ----------

    /** 阅读数据备份（不含书籍文件）。恢复时按内容指纹找到对应的书。 */
    fun backup(): String {
        val o = JSONObject(); o.put("app", "dengxia"); o.put("version", 1); o.put("time", System.currentTimeMillis()); o.put("settings", Prefs.toJson())
        val a = JSONArray()
        for (b in all()) {
            val j = JSONObject(); j.put("hash", b.hash); j.put("title", b.title); j.put("author", b.author); j.put("spine", b.spine); j.put("pos", b.offset); j.put("progress", b.progress.toDouble()); j.put("state", b.state); j.put("fav", b.fav); j.put("opened", b.opened); j.put("seconds", b.seconds)
            val m = JSONArray(); for (x in marks(b.id)) m.put(JSONObject().put("spine", x.spine).put("a", x.start).put("b", x.end).put("text", x.text).put("note", x.note).put("time", x.time)); j.put("marks", m)
            val k = JSONArray(); for (x in bookmarks(b.id)) k.put(JSONObject().put("spine", x.spine).put("pos", x.offset).put("text", x.text)); j.put("bookmarks", k)
            val d = JSONArray(); for (x in query("SELECT day,seconds,pages FROM reading WHERE book=?", b.id) { Triple(it.getString(0), it.getInt(1), it.getInt(2)) }) d.put(JSONArray().put(x.first).put(x.second).put(x.third)); j.put("days", d)
            a.put(j)
        }
        o.put("books", a)
        // 书还没传上来时，先把对应的记录留着，等书到了再接上
        File(App.ctx.filesDir, "pending.json").takeIf { it.exists() }?.let { o.put("pending", JSONArray(it.readText())) }
        return o.toString()
    }

    private val pendingFile get() = File(App.ctx.filesDir, "pending.json")

    /** 恢复备份。返回 已接上的书数 to 等待传书的书数。 */
    fun restore(text: String): Pair<Int, Int> {
        val o = JSONObject(text); if (o.optString("app") != "dengxia") throw IllegalArgumentException("这不是灯下的备份文件")
        o.optJSONObject("settings")?.let { Prefs.fromJson(it) }
        var ok = 0; val rest = JSONArray()
        for (key in listOf("books", "pending")) { val a = o.optJSONArray(key) ?: continue; for (i in 0 until a.length()) { val j = a.getJSONObject(i); if (apply(j)) ok++ else rest.put(j) } }
        if (rest.length() > 0) pendingFile.writeText(rest.toString()) else pendingFile.delete()
        changed(); Logs.i("恢复备份：接上 $ok 本，等待 ${rest.length()} 本"); return ok to rest.length()
    }

    /** 新书导入后，看看备份里有没有它的记录。 */
    fun adopt(hash: String) {
        if (!pendingFile.exists()) return
        try {
            val a = JSONArray(pendingFile.readText()); val rest = JSONArray()
            for (i in 0 until a.length()) { val j = a.getJSONObject(i); if (j.optString("hash") != hash || !apply(j)) rest.put(j) }
            if (rest.length() > 0) pendingFile.writeText(rest.toString()) else pendingFile.delete()
        } catch (e: Exception) { Logs.e("读取待恢复记录失败", e) }
    }

    private fun apply(j: JSONObject): Boolean {
        val b = byHash(j.optString("hash")) ?: return false; val id = b.id
        db.beginTransaction()
        try {
            if (j.optLong("opened") >= b.opened) db.execSQL("UPDATE books SET spine=?,pos=?,progress=?,state=?,opened=? WHERE id=?", arrayOf<Any>(j.optInt("spine"), j.optInt("pos"), j.optDouble("progress"), j.optInt("state"), j.optLong("opened"), id))
            db.execSQL("UPDATE books SET fav=MAX(fav,?),seconds=MAX(seconds,?) WHERE id=?", arrayOf<Any>(if (j.optBoolean("fav")) 1 else 0, j.optLong("seconds"), id))
            val have = marks(id); val ms = j.optJSONArray("marks") ?: JSONArray()
            for (i in 0 until ms.length()) { val m = ms.getJSONObject(i); if (have.none { it.spine == m.getInt("spine") && it.start == m.getInt("a") && it.end == m.getInt("b") }) addMark(id, m.getInt("spine"), m.getInt("a"), m.getInt("b"), m.getString("text"), m.optString("note"), m.optLong("time")) }
            val hb = bookmarks(id); val bs = j.optJSONArray("bookmarks") ?: JSONArray()
            for (i in 0 until bs.length()) { val m = bs.getJSONObject(i); if (hb.none { it.spine == m.getInt("spine") && it.offset == m.getInt("pos") }) addBookmark(id, m.getInt("spine"), m.getInt("pos"), m.getString("text")) }
            val ds = j.optJSONArray("days") ?: JSONArray()
            for (i in 0 until ds.length()) { val d = ds.getJSONArray(i); db.execSQL("INSERT OR IGNORE INTO reading(day,book,seconds,pages) VALUES(?,?,0,0)", arrayOf<Any>(d.getString(0), id)); db.execSQL("UPDATE reading SET seconds=MAX(seconds,?),pages=MAX(pages,?) WHERE day=? AND book=?", arrayOf<Any>(d.getInt(1), d.getInt(2), d.getString(0), id)) }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        return true
    }

    /** 全部划线与批注导出为 Markdown。 */
    fun exportMarks(): String {
        val sb = StringBuilder("# 灯下 · 划线与批注\n"); var any = false
        for (b in all().sortedByDescending { it.opened }) {
            val ms = marks(b.id); if (ms.isEmpty()) continue
            any = true; sb.append("\n## ").append(b.title); if (b.author.isNotEmpty()) sb.append(" / ").append(b.author); sb.append("\n\n")
            for (m in ms) { sb.append("> ").append(m.text.replace("\n", "\n> ")).append("\n"); if (m.note.isNotEmpty()) sb.append("\n").append(m.note).append("\n"); sb.append("\n") }
        }
        if (!any) sb.append("\n还没有划线。\n")
        return sb.toString()
    }
}
