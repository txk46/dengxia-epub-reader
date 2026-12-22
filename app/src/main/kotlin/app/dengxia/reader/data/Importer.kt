package app.dengxia.reader.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import app.dengxia.core.epub.BookException
import app.dengxia.core.epub.EpubBook
import app.dengxia.core.layout.BookMetrics
import app.dengxia.reader.App
import app.dengxia.reader.Logs
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** 把外面的 EPUB 收进书库。全部在后台线程执行。 */
object Importer {
    class Result(val id: Long, val title: String, val dup: Boolean)

    val tmpDir: File get() = File(App.ctx.cacheDir, "upload").apply { mkdirs() }

    /** 导入一个文件或文件夹式 EPUB。[move] 为真时直接挪走源文件。失败抛出带中文说明的异常。 */
    @Synchronized fun import(src: File, name: String = src.name, move: Boolean = false): Result {
        val t0 = System.nanoTime()
        val tmp = File(tmpDir, "in-${System.nanoTime()}.epub")
        try {
            if (src.isDirectory) pack(src, tmp) else if (!move || !src.renameTo(tmp)) {
                if (src.length() > App.ctx.filesDir.usableSpace - (50L shl 20)) throw BookException("存储空间不够")
                src.inputStream().use { i -> tmp.outputStream().use { i.copyTo(it, 1 shl 16) } }; if (move) src.delete()
            }
            if (tmp.length() == 0L) throw BookException("文件是空的")
            val hash = hash(tmp); Library.byHash(hash)?.let { return Result(it.id, it.title, true) }
            val b = EpubBook.open(tmp)
            try {
                val m = b.meta; val title = m.title.trim().ifEmpty { name.substringBeforeLast('.') }.ifEmpty { "未命名" }
                val big = b.spine.indices.sortedByDescending { b.spine[it].size }.take(4).map { b.section(it) }
                if (big.all { it.length == 0 }) throw BookException("书里没有可显示的内容")
                val metrics = Library.metricsToString(BookMetrics.of(big, m.language))
                val file = "$hash.epub"; val dst = File(Library.books, file)
                val cover = b.coverPath?.let { try { cover(b, it) } catch (e: Throwable) { Logs.e("封面处理失败", e); null } }
                if (!tmp.renameTo(dst)) { tmp.copyTo(dst, true); tmp.delete() }
                val id = Library.insert(file, title, m.author.trim(), m.language, m.publisher ?: "", m.description ?: "", dst.length(), hash, metrics, false)
                if (cover != null) { File(Library.covers, "$id.jpg").outputStream().use { cover.compress(Bitmap.CompressFormat.JPEG, 90, it) }; cover.recycle(); Library.setCover(id) }
                Library.adopt(hash)
                Logs.i("导入 $id ${Fmt(dst.length())} 章节 ${b.spine.size} 用时 ${(System.nanoTime() - t0) / 1_000_000}ms")
                return Result(id, title, false)
            } finally { b.close() }
        } catch (e: BookException) { Logs.i("导入失败：${e.message}"); throw e }
        catch (e: OutOfMemoryError) { Logs.e("导入时内存不足", e); throw BookException("书太大，内存不够") }
        catch (e: Exception) { Logs.e("导入出错", e); throw BookException(if (e.message?.contains("ENOSPC") == true) "存储空间不够" else if (e is java.io.IOException) "文件读取出错" else "这本书的格式有问题") }
        finally { tmp.delete() }
    }
    private fun Fmt(n: Long) = "${n shr 10}KB"

    /**
     * 认出重复的书用的指纹:压缩包里每个文件的名字、大小和校验值。
     * 同一本书用不同工具打包(比如苹果图书的文件夹重新打包),指纹仍然相同。
     */
    private fun hash(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        val l = try {
            ZipFile(f).use { z ->
                val es = z.entries().toList().filter { !it.isDirectory }
                val root = es.map { it.name }.filter { it.endsWith("META-INF/container.xml", true) }.minByOrNull { it.length }?.dropLast("META-INF/container.xml".length) ?: ""
                es.filter { e -> val n = e.name.substringAfterLast('/'); e.name.startsWith(root) && n != "mimetype" && !n.startsWith(".") && !n.startsWith("iTunes") && !n.startsWith("com.apple") && "calibre_bookmarks" !in n }
                    .map { "${it.name.substring(root.length)}|${it.size}|${it.crc}" }.sorted()
            }
        } catch (e: Exception) { emptyList() }
        if (l.size > 2) { for (x in l) { md.update(x.toByteArray()); md.update(10) } }
        else RandomAccessFile(f, "r").use { r ->          // 压缩包目录坏了,退回到按文件本身比对
            md.update(f.length().toString().toByteArray()); val mb = 1 shl 20
            val a = ByteArray(minOf(f.length(), mb.toLong()).toInt()); r.readFully(a); md.update(a)
            if (f.length() > mb) { val n = minOf(f.length() - mb, mb.toLong()).toInt(); val z = ByteArray(n); r.seek(f.length() - n); r.readFully(z); md.update(z) }
        }
        return md.digest().take(16).joinToString("") { "%02x".format(it) }
    }

    /** 文件夹式 EPUB 打成一个文件。时间和顺序固定，同一本书打出来总是一样。 */
    private fun pack(dir: File, out: File) {
        val root = if (File(dir, "META-INF").isDirectory) dir else dir.listFiles()?.firstOrNull { File(it, "META-INF").isDirectory } ?: throw BookException("这个文件夹不是 EPUB")
        val files = root.walkTopDown().filter { it.isFile && !it.name.startsWith(".") && it.name != "iTunesMetadata.plist" }.map { it.relativeTo(root).path to it }.sortedBy { it.first }.toList()
        ZipOutputStream(out.outputStream().buffered(1 shl 16)).use { z ->
            val mt = "application/epub+zip".toByteArray(); val e = ZipEntry("mimetype"); e.method = ZipEntry.STORED; e.size = mt.size.toLong(); e.compressedSize = e.size; e.crc = CRC32().apply { update(mt) }.value; e.time = 315_619_200_000L; z.putNextEntry(e); z.write(mt); z.closeEntry()
            for ((n, f) in files) { if (n == "mimetype") continue; z.putNextEntry(ZipEntry(n).apply { time = 315_619_200_000L }); f.inputStream().use { it.copyTo(z, 1 shl 16) }; z.closeEntry() }
        }
    }

    private fun cover(b: EpubBook, path: String): Bitmap? {
        val sz = b.imageSize(path); val w = (sz ushr 32).toInt(); val h = sz.toInt(); if (w <= 0 || h <= 0) return null
        val o = BitmapFactory.Options(); o.inSampleSize = 1; while (w / (o.inSampleSize * 2) >= 420 && h / (o.inSampleSize * 2) >= 420) o.inSampleSize *= 2
        val raw = b.open(path)?.use { BitmapFactory.decodeStream(it.buffered(1 shl 15), null, o) } ?: return null
        val k = 420f / raw.width; if (k >= 1f) return raw
        return Bitmap.createScaledBitmap(raw, 420, maxOf(1, (raw.height * k).toInt()), true).also { if (it !== raw) raw.recycle() }
    }
}
