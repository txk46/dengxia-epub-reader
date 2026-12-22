package app.dengxia.core

import app.dengxia.core.epub.*
import app.dengxia.core.html.*
import app.dengxia.core.layout.*
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.*

/** 用内存里的小样书检查解析与排版规则。 */
class CoreTest {
    private class Mem(val files: Map<String, ByteArray>) : Source {
        override val names get() = files.keys
        override fun size(name: String) = files[name]?.size?.toLong() ?: -1
        override fun open(name: String) = files[name]?.let { ByteArrayInputStream(it) }
    }

    /** 每个字宽固定为一个字号(西文半个),便于推算。 */
    private object Fixed : TextMeasurer {
        override fun measure(text: CharArray, start: Int, end: Int, font: FontSpec, out: FloatArray, at: Int) { for (i in start until end) out[at + i - start] = if (text[i].isLowSurrogate()) 0f else if (font.cjk) font.size else font.size / 2 }
        override fun leftBlank(c: Char, font: FontSpec) = font.size / 2
        override fun rightBlank(c: Char, font: FontSpec) = font.size / 2
    }

    private val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 13, 0x49, 0x48, 0x44, 0x52, 0, 0, 2, 0x58, 0, 0, 3, 0x20, 8, 2, 0, 0, 0)

    private fun files(chapters: Map<String, String>, css: String = "", prefix: String = "", opfExtra: String = "", nav: String? = null, extra: Map<String, ByteArray> = emptyMap()): Map<String, ByteArray> {
        val m = LinkedHashMap<String, ByteArray>()
        m[prefix + "mimetype"] = "application/epub+zip".toByteArray()
        m[prefix + "META-INF/container.xml"] = """<?xml version="1.0"?><container><rootfiles><rootfile full-path="OEBPS/content.opf"/></rootfiles></container>""".toByteArray()
        val items = chapters.keys.joinToString("") { """<item id="${it.substringBefore('.')}" href="$it" media-type="application/xhtml+xml"/>""" }
        val refs = chapters.keys.joinToString("") { """<itemref idref="${it.substringBefore('.')}"/>""" }
        m[prefix + "OEBPS/content.opf"] = """<?xml version="1.0"?><package unique-identifier="id"><metadata><dc:title>样书 &amp; 测试</dc:title><dc:creator>甲</dc:creator><dc:creator>乙</dc:creator><dc:language>zh-CN</dc:language></metadata><manifest>$items<item id="css" href="s.css" media-type="text/css"/>${if (nav != null) """<item id="nav" properties="nav" href="nav.xhtml" media-type="application/xhtml+xml"/>""" else ""}$opfExtra</manifest><spine>$refs</spine></package>""".toByteArray()
        m[prefix + "OEBPS/s.css"] = css.toByteArray()
        if (nav != null) m[prefix + "OEBPS/nav.xhtml"] = nav.toByteArray()
        for ((k, v) in chapters) m[prefix + "OEBPS/$k"] = """<html><head><link rel="stylesheet" href="s.css"/></head><body>$v</body></html>""".toByteArray()
        for ((k, v) in extra) m[prefix + k] = v
        return m
    }
    private fun book(body: String, css: String = "") = EpubBook.open(Mem(files(mapOf("a.xhtml" to body), css)))
    private fun paras(s: Section) = ArrayList<ParaBlock>().also { l -> s.forEachPara { if (!it.blank) l.add(it) } }

    @Test fun 元数据与作者() { val b = book("<p>正文</p>"); assertEquals("样书 & 测试", b.meta.title); assertEquals("甲、乙", b.meta.author) }

    @Test fun 残缺标签不丢字() {
        val s = book("<p>第一段<p>第二段<b>粗<i>斜</b>体</i><div>第三段</p></div>尾巴 &nbsp;&hellip;&#x4E2D;&bad;").section(0)
        val all = s.plainText(); for (w in listOf("第一段", "第二段粗斜体", "第三段", "尾巴", "…中", "&bad;")) assertTrue(w in all, "缺少「$w」:$all")
    }

    @Test fun 国标编码() {
        val src = files(mapOf("a.xhtml" to "")).toMutableMap()
        src["OEBPS/a.xhtml"] = "<?xml version=\"1.0\" encoding=\"gb2312\"?><html><body><p>春眠不觉晓</p></body></html>".toByteArray(charset("GB18030"))
        assertEquals("春眠不觉晓", EpubBook.open(Mem(src)).section(0).plainText())
    }

    @Test fun 样式层叠() {
        val s = book("""<p class="c">居中<span id="x" style="color:red">红</span></p><p>普通</p>""", "p{text-indent:2em} .c{text-align:center;font-weight:bold} /* 注释 */ @media print{p{display:none}} p:first-letter{font-size:3em}").section(0)
        val p = paras(s); assertEquals(Align.CENTER, p[0].align); assertEquals(700, p[0].styleAt(0).weight); assertTrue(p[0].styleAt(2).color != 0); assertEquals(2f, p[1].indent)
    }

    @Test fun 脚注弹窗() {
        val b = EpubBook.open(Mem(files(mapOf(
            "a.xhtml" to """<p>正文<sup><a id="r1" href="n.xhtml#n1">[1]</a></sup>继续<a epub:type="noteref" href="#h">注</a></p><aside epub:type="footnote" id="h"><p>隐藏脚注</p></aside>""",
            "n.xhtml" to """<h2 id="t">注释</h2><p id="n1"><a href="a.xhtml#r1">[1]</a>第一条注释。</p><p id="n2"><a href="a.xhtml#r2">[2]</a>第二条。</p>"""))))
        val p = paras(b.section(0))[0]
        assertEquals("[1]第一条注释。", b.note(0, p, p.links[0])!!.text)
        assertEquals("隐藏脚注", b.note(0, p, p.links[1])!!.text)
        assertFalse("隐藏脚注" in b.section(0).plainText())
        val q = paras(b.section(1))[1]; assertNull(b.note(1, q, q.links[0]), "注释列表里的返回链接不应当作注释")
    }

    @Test fun 封面与目录() {
        val nav = """<html><body><nav epub:type="toc"><ol><li><a href="a.xhtml">上篇</a><ol><li><a href="b.xhtml#k%20z">第一章</a></li></ol></li></ol></nav></body></html>"""
        val b = EpubBook.open(Mem(files(mapOf("a.xhtml" to """<svg><image xlink:href="i/c.png"/></svg>""", "b.xhtml" to "<h1 id='k z'>第一章</h1><p>文</p>"), nav = nav, extra = mapOf("OEBPS/i/c.png" to png))))
        assertEquals("OEBPS/i/c.png", b.coverPath); assertEquals(listOf("上篇" to 0, "第一章" to 1), b.toc.map { it.title to it.level }); assertEquals("k z", b.toc[1].fragment)
        assertTrue((b.section(0).blocks[0] as ImageBlock).img.let { it.w == 600 && it.h == 800 && it.fullPage })
    }

    private val long = "这一段正文足够长，用来凑够一章的篇幅。".repeat(150)
    private fun nav(vararg t: Pair<String, String>) = "<html><body><nav epub:type=\"toc\"><ol>" + t.joinToString("") { "<li><a href=\"${it.second}\">${it.first}</a></li>" } + "</ol></nav></body></html>"
    private fun names(n: Int) = (1..n).map { "c$it.xhtml" }

    @Test fun 修复目录_按标题重新定位() {
        val f = names(6).mapIndexed { i, n -> n to "<p>第 ${i + 1} 章　标题${i + 1}</p><p>$long</p>" }.toMap()
        val b = EpubBook.open(Mem(files(f, nav = nav(*(1..6).map { "第${it}章 标题$it" to "c1.xhtml" }.toTypedArray()))))
        assertTrue(b.repairToc()); assertEquals((0..5).toList(), b.toc.map { it.spine }); assertTrue(b.toc.all { it.at(b.section(it.spine)) == 0 }); assertFalse(b.repairToc(), "修好以后不该再修")
    }
    @Test fun 修复目录_同一个文件里的各章() {
        val body = "<p>目录</p>" + (1..6).joinToString("") { "<p>标题$it</p>" } + "<p>前言</p>" + (1..6).joinToString("") { "<p>标题$it</p><p>$long</p>" }
        val b = EpubBook.open(Mem(files(mapOf("c1.xhtml" to body, "c2.xhtml" to "<p>封底</p>"), nav = nav(*(1..6).map { "标题$it" to "c1.xhtml" }.toTypedArray()))))
        assertTrue(b.repairToc()); val s = b.section(0); val text = s.plainText()
        assertEquals(6, b.toc.size); assertEquals(b.toc.map { it.at(s) }.sorted().distinct(), b.toc.map { it.at(s) })
        assertTrue(b.toc[0].at(s) > 20, "不能定位到书里自带的目录页"); assertTrue(text.isNotEmpty())
        assertTrue(s.blocks.count { it.breakBefore } >= 5, "每章应当另起一页")
    }
    @Test fun 修复目录_正文没有标题时按文件对应() {
        val f = linkedMapOf("c0.xhtml" to "<p>版权页</p>"); names(6).forEach { f[it] = "<p>$long</p>" }
        val b = EpubBook.open(Mem(files(f, nav = nav(*(1..6).map { "第${it}章" to (if (it < 4) "c1.xhtml" else "c2.xhtml") }.toTypedArray()))))
        assertTrue(b.repairToc()); assertEquals((1..6).toList(), b.toc.map { it.spine }); assertEquals("第6章", b.toc[5].title)
    }
    @Test fun 正常的目录不改动() {
        val f = names(6).associateWith { "<h2>标题</h2><p>$long</p>" }
        val b = EpubBook.open(Mem(files(f, nav = nav(*names(6).map { it to it }.toTypedArray())))); val t = b.toc
        assertFalse(b.repairToc()); assertTrue(t === b.toc)
        val parts = EpubBook.open(Mem(files(f, nav = nav("上" to "c1.xhtml", "下" to "c4.xhtml")))); assertFalse(parts.repairToc(), "只分上下部的目录是正常的")
    }

    @Test fun 文件夹式与多套一层的压缩包() {
        val m = files(mapOf("a.xhtml" to "<p>内容</p>"), prefix = "某书.epub/")
        val out = ByteArrayOutputStream(); ZipOutputStream(out).use { z -> for ((k, v) in m) { z.putNextEntry(ZipEntry(k)); z.write(v); z.closeEntry() } }
        val tmp = File.createTempFile("dengxia", ".epub"); tmp.writeBytes(out.toByteArray())
        assertEquals("内容", EpubBook.open(tmp).use { it.section(0).plainText() })
        tmp.writeBytes(out.toByteArray().copyOf(out.size() - 60))       // 截断尾部,中央目录损坏
        assertEquals("内容", EpubBook.open(tmp).use { it.section(0).plainText() })
        tmp.delete()
        val dir = File.createTempFile("dengxia", "dir").let { it.delete(); it.mkdirs(); it }
        for ((k, v) in m) File(dir, k).let { it.parentFile.mkdirs(); it.writeBytes(v) }
        assertEquals("内容", EpubBook.open(dir).use { it.section(0).plainText() }); dir.deleteRecursively()
    }

    @Test fun 不是书的文件给出中文原因() {
        val tmp = File.createTempFile("dengxia", ".epub"); tmp.writeText("hello"); val e = assertFailsWith<BookException> { EpubBook.open(tmp) }; assertTrue("EPUB" in e.message!!); tmp.delete()
        val drm = files(mapOf("a.xhtml" to "<p>x</p>"), extra = mapOf("META-INF/encryption.xml" to """<encryption><EncryptedData><EncryptionMethod Algorithm="http://www.w3.org/2001/04/xmlenc#aes128-cbc"/><CipherData><CipherReference URI="OEBPS/a.xhtml"/></CipherData></EncryptedData></encryption>""".toByteArray()))
        assertTrue("DRM" in assertFailsWith<BookException> { EpubBook.open(Mem(drm)) }.message!!)
    }

    private fun pages(b: EpubBook, w: Float = 400f, h: Float = 300f, fs: Float = 20f, pub: Boolean = false): List<Page> {
        val s = b.section(0); return Layouter(LayoutConfig(w, h, fs, publisher = pub), BookMetrics.of(listOf(s), "zh"), Fixed).layout(s)
    }

    @Test fun 避头尾与标点() {
        val text = "春眠不觉晓,处处闻啼鸟。夜来风雨声,花落知多少?".replace(",", "，").replace("?", "？").repeat(40) + "“引号”《书名》（括号）".repeat(60)
        for (w in 200..420 step 7) for (p in pages(book("<p>$text</p>"), w.toFloat())) for (l in p.lines) {
            assertTrue(l.para.text[l.start] !in "，。？”》）、", "行首出现了「${l.para.text[l.start]}」"); assertTrue(l.para.text[l.end - 1] !in "“《（", "行尾出现了开引号")
            assertTrue(l.right <= w + 20 * 0.7f, "超出版心 ${l.right} > $w")
        }
    }

    @Test fun 分页连续且不丢字() {
        val b = book("<h1>标题</h1>" + (1..80).joinToString("") { "<p>第${it}段,混排 English words 与 12345 数字。${"长".repeat(it * 3)}</p>" } + "<table border='1'>" + (1..40).joinToString("") { "<tr><td>甲$it</td><td>乙${"长内容".repeat(it % 7)}</td></tr>" } + "</table><p>尾</p>")
        val s = b.section(0); val ps = pages(b); var got = 0; ps.forEach { p -> p.lines.forEach { l -> got += String(l.para.text, l.start, l.end - l.start).count { !it.isWhitespace() } } }
        var want = 0; s.forEachPara { p -> want += p.text.count { !it.isWhitespace() } }
        assertEquals(want, got); for (i in 1 until ps.size) assertTrue(ps[i].start >= ps[i - 1].start)
        assertEquals(0, Layouter.pageOf(ps, 0)); assertEquals(ps.size - 1, Layouter.pageOf(ps, s.length - 1))
    }

    @Test fun 英文断词() {
        assertEquals(listOf(2, 6), Hyphenator.points("hyphenation").toList().take(2)); assertTrue(Hyphenator.points("the").isEmpty())
    }

    @Test fun 超长章节切块() {
        val s = book((1..3000).joinToString("") { "<p>${"字".repeat(100)}</p>" }).section(0); val c = Layouter.chunks(s)
        assertTrue(c.size > 4); for (i in 1 until c.size) assertTrue(s.blocks[c[i]].start - s.blocks[c[i - 1]].start <= 60_200)
    }

    @Test fun 分隔线与注音() {
        val s = book("<p>----------------</p><p>* * *</p><p><ruby>漢<rt>かん</rt>字<rt>じ</rt></ruby>完</p>").section(0); val p = paras(s)
        assertEquals(1, Layouter.ornament(p[0])); assertEquals(2, Layouter.ornament(p[1])); assertEquals("漢字完", p[2].toString()); assertEquals(listOf("かん", "じ"), p[2].rubies.map { it.text })
    }
}
