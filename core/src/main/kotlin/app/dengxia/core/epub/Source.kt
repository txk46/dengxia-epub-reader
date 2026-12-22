package app.dengxia.core.epub

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.InputStream
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream

/** 书籍文件的统一读取接口：普通 EPUB(zip)和 Apple 图书的文件夹式 EPUB 都走这里。 */
interface Source : Closeable {
    val names: Collection<String>
    fun size(name: String): Long
    fun open(name: String): InputStream?
    override fun close() {}

    companion object {
        fun of(f: File): Source = if (f.isDirectory) DirSource(f) else try {
            ZipSource(f)
        } catch (e: Exception) {
            StreamSource(f)          // 中央目录损坏时，从头顺序扫描一遍
        }
    }
}

class ZipSource(file: File) : Source {
    private val zip: ZipFile = try {
        ZipFile(file)
    } catch (e: IllegalArgumentException) {
        ZipFile(file, charset("GB18030"))
    }
    private val index = LinkedHashMap<String, String>()

    init {
        try {
            for (e in zip.entries()) if (!e.isDirectory) index[e.name.replace('\\', '/')] = e.name
        } catch (e: Exception) { zip.close(); throw e }
        if (index.isEmpty()) { zip.close(); throw java.util.zip.ZipException("empty") }
    }

    override val names: Collection<String> get() = index.keys
    override fun size(name: String): Long = index[name]?.let { zip.getEntry(it)?.size } ?: -1
    override fun open(name: String): InputStream? = index[name]?.let { n -> zip.getEntry(n)?.let { zip.getInputStream(it) } }
    override fun close() = zip.close()
}

class DirSource(private val dir: File) : Source {
    private val index = LinkedHashMap<String, File>()
    init { dir.walkTopDown().filter { it.isFile && it.name != ".DS_Store" }.forEach { index[it.relativeTo(dir).path.replace(File.separatorChar, '/')] = it } }
    override val names: Collection<String> get() = index.keys
    override fun size(name: String): Long = index[name]?.length() ?: -1
    override fun open(name: String): InputStream? = index[name]?.inputStream()
}

/** 顺序读取损坏的 zip,能救多少救多少。 */
class StreamSource(file: File) : Source {
    private val data = LinkedHashMap<String, ByteArray>()

    init {
        var total = 0L
        try {
            ZipInputStream(file.inputStream().buffered()).use { z ->
                while (true) {
                    val e = z.nextEntry ?: break
                    if (e.isDirectory) continue
                    val out = ByteArrayOutputStream(); z.copyTo(out)
                    total += out.size()
                    if (total > 200_000_000) break
                    data[e.name.replace('\\', '/')] = out.toByteArray()
                }
            }
        } catch (e: Exception) { if (data.isEmpty()) throw BookException("文件已损坏，无法打开") }
        if (data.isEmpty()) throw BookException("不是有效的 EPUB 文件")
    }

    override val names: Collection<String> get() = data.keys
    override fun size(name: String): Long = data[name]?.size?.toLong() ?: -1
    override fun open(name: String): InputStream? = data[name]?.let { ByteArrayInputStream(it) }
}

/** 打不开的原因会直接显示给用户。 */
class BookException(message: String) : Exception(message)
