package app.dengxia.bench

import app.dengxia.core.epub.*
import app.dengxia.core.html.*
import app.dengxia.core.layout.*
import java.io.File

fun main(args: Array<String>) {
    when (args.getOrNull(0)) {
        "parse" -> ParseBench.run(File(args[1]).readLines().filter { it.isNotBlank() })
        "layout" -> LayoutBench.run(File(args[1]).readLines().filter { it.isNotBlank() }, File(args[2]))
        "render" -> LayoutBench.render(args)
        "samples" -> LayoutBench.samples(args)
        "notes" -> File(args[1]).readLines().filter { it.isNotBlank() }.forEachIndexed { n, p ->
            val b = EpubBook.open(File(p)); var marked = 0; var ok = 0; var links = 0; val good = ArrayList<String>(); val other = ArrayList<String>(); val t0 = System.nanoTime(); var tested = 0
            for (i in b.spine.indices) b.section(i).forEachPara { q -> for (l in q.links) { links++; if (tested > 1500) continue; tested++; if (l.note || l.inlineNote != null) marked++
                val r = b.note(i, q, l); if (r != null) { ok++; if (good.size < 3 && ok % 17 == 3) good.add(r.label + "→" + r.text.take(26).replace('\n', '|')) } else if (other.size < 4 && links % 13 == 5) other.add(String(q.text, l.start, l.end - l.start).take(14)) } }
            if (links > 0) println("${n + 1} ${File(p).name.take(20)}: 链接 $links 标记 $marked 识别为注释 $ok/$tested ${(System.nanoTime() - t0) / 1000000}ms 例 $good 其他 $other"); b.close()
        }
        "tables" -> File(args[1]).readLines().filter { it.isNotBlank() }.forEachIndexed { n, p ->
            val b = EpubBook.open(File(p)); val hits = ArrayList<String>()
            for (i in b.spine.indices) { val s = b.section(i); for (x in s.blocks) if (x is TableBlock && x.rows.maxOf { r -> r.cells.size } > 1) hits.add("章$i@${x.start} ${x.rows.size}行x${x.rows.maxOf { r -> r.cells.size }}列") }
            if (hits.isNotEmpty()) println("${n + 1} ${File(p).name.take(24)}: ${hits.size} 个表 ${hits.take(6)}"); b.close()
        }
        else -> println("用法:parse|layout <书单文件> [字体目录];render <书> <字体目录> <输出目录> <章节> <起始页> <张数> [serif] [single] [publisher] [size=44]")
    }
}

/** 逐本解析,并把抽出的正文与"去标签后的原文"逐字对照。 */
object ParseBench {
    private fun naive(html: String): String {
        val sb = StringBuilder()
        var body = false; var skip = 0; var any = false
        val skips = setOf("script", "style", "title", "rp", "head", "audio", "video", "iframe", "annotation", "rt")
        val stack = ArrayList<String>()
        HtmlTokenizer(html, object : MarkupHandler {
            override fun onStart(name: String, attrs: Attrs, selfClosing: Boolean) {
                if (name == "body") { body = true; any = true; skip = 0; stack.clear(); return }
                if (selfClosing || name in BlockBuilder.VOID) return
                if (name in skips) { skip++; stack.add(name) }
            }
            override fun onEnd(name: String) { if (name in skips && stack.isNotEmpty() && stack.last() == name) { stack.removeAt(stack.size - 1); skip-- } }
            override fun onText(src: CharSequence, start: Int, end: Int) { if (skip == 0) for (i in start until end) { val c = src[i]; if (keep(c)) sb.append(c) } }
        }).run()
        return sb.toString()
    }
    private fun keep(c: Char) = !c.isWhitespace() && c != '\u00A0' && c != OBJ && c != '\u200B' && c.code >= 0x20 && c != '\uFEFF'

    fun run(paths: List<String>) {
        var ok = 0; var totalChars = 0L; var totalMs = 0L; val bad = ArrayList<String>(); val low = ArrayList<String>(); var noToc = 0; var noCover = 0
        for (p in paths) {
            val f = File(p); val name = f.name.take(36)
            val t0 = System.nanoTime()
            try {
                val b = EpubBook.open(f)
                val t1 = System.nanoTime()
                var ours = 0L; var theirs = 0L; var sample = ""; var slow = 0L
                for (i in b.spine.indices) {
                    val t2 = System.nanoTime()
                    val s = b.section(i)
                    slow = maxOf(slow, System.nanoTime() - t2)
                    val mine = StringBuilder()
                    s.forEachPara { q -> for (c in q.text) if (keep(c)) mine.append(c) }
                    if (b.spine[i].mediaType.startsWith("image/")) continue
                    val ref = naive(b.open(b.spine[i].path)!!.use { TextDecoder.decode(it.readBytes()) })
                    ours += mine.length; theirs += ref.length
                    if (Math.abs(mine.length - ref.length) > 2 && sample.length < 160) {
                        var k = 0; while (k < mine.length && k < ref.length && mine[k].lowercaseChar() == ref[k].lowercaseChar()) k++
                        sample += " [${b.spine[i].path.substringAfterLast('/')} 我${mine.length}/原${ref.length} @${k}: 原『${ref.substring(maxOf(0, k - 6), minOf(ref.length, k + 24))}』我『${mine.substring(maxOf(0, k - 6), minOf(mine.length, k + 24))}』]"
                    }
                }
                val ms = (System.nanoTime() - t0) / 1_000_000
                totalMs += ms; totalChars += ours; ok++
                if (b.toc.isEmpty()) { noToc++; println("无目录: $name -> 临时目录 ${b.buildTocFromHeadings().size} 条") }
                if (b.coverPath == null) { noCover++; println("无封面: $name") }
                val r = if (theirs == 0L) 1.0 else ours.toDouble() / theirs
                if (r < 0.995 || r > 1.005) low.add("%.4f %s 我%d 原%d%s".format(r, name, ours, theirs, sample.take(500)))
                if (slow > 1_500_000_000L) println("慢: $name 单章 ${slow / 1_000_000}ms")
                b.close()
            } catch (e: Throwable) { bad.add("$name: ${e.javaClass.simpleName} ${e.message} ${e.stackTrace.firstOrNull { it.className.startsWith("app.dengxia") }}") }
        }
        println("打开成功 $ok / ${paths.size},正文 ${totalChars / 10000} 万字,用时 $totalMs ms;无目录 $noToc,无封面 $noCover")
        println("失败 ${bad.size}:"); bad.forEach { println("  $it") }
        println("覆盖率异常 ${low.size}:"); low.forEach { println("  $it") }
    }
}

object LayoutBench {
    fun metrics(b: EpubBook): BookMetrics {
        val idx = b.spine.indices.sortedByDescending { b.spine[it].size }.take(4).sorted()
        return BookMetrics.of(idx.map { b.section(it) }, b.meta.language)
    }

    /** 1080p 下的版心。 */
    fun config(size: Float, double: Boolean, publisher: Boolean, lh: Float = 1.75f): LayoutConfig {
        val w = if (double) 780f else 1180f
        val width = Math.floor((w / size).toDouble()).toFloat() * size
        return LayoutConfig(width, 860f, size, lh, publisher = publisher)
    }

    fun render(a: Array<String>) {
        val b = EpubBook.open(File(a[1])); val out = File(a[3]); out.mkdirs()
        val opt = a.drop(7); val double = "single" !in opt
        val size = opt.firstOrNull { it.startsWith("size=") }?.substring(5)?.toFloat() ?: 44f
        val cfg = config(size, double, "publisher" in opt); val met = metrics(b); val m = AwtMeasurer(File(a[2]), "serif" in opt)
        println("正文字号 ${met.bodySize} 缩进 ${met.bodyIndent} 内边 ${met.insetL}/${met.insetR} 中文 ${met.cjk};共 ${b.spine.size} 章,目录 ${b.toc.size} 条")
        var sp = a[4].toInt(); var pg = a[5].toInt(); var left = a[6].toInt(); val l = Layouter(cfg, met, m)
        while (left > 0 && sp < b.spine.size) {
            val pages = l.layout(b.section(sp))
            while (pg < pages.size && left > 0) { Render.spread(b, pages, pg, cfg, met, m, File(out, "s%03d_p%03d.png".format(sp, pg)), double); pg += if (double) 2 else 1; left-- }
            sp++; pg = 0
        }
    }

    /** 自动挑出有代表性的页面(表格、图片、注释、引用、列表、标题)各画一张。 */
    fun samples(a: Array<String>) {
        val b = EpubBook.open(File(a[1])); val out = File(a[3]); out.mkdirs(); val pre = a[4]; val opt = a.drop(5)
        val double = "single" !in opt; val size = opt.firstOrNull { it.startsWith("size=") }?.substring(5)?.toFloat() ?: 44f
        val cfg = config(size, double, "publisher" in opt); val met = metrics(b); val m = AwtMeasurer(File(a[2]), "serif" in opt); val l = Layouter(cfg, met, m)
        var tabs: List<TableBlock> = emptyList()
        val want = linkedMapOf<String, (Page) -> Boolean>(
            "table" to { p -> tabs.any { it.start < p.end && it.end > p.start } },
            "image" to { p -> p.images.any { it.w > 200 } && p.lines.size > 3 },
            "inline" to { p -> p.images.any { it.w < 120 } },
            "note" to { p -> p.lines.any { q -> q.para.links.any { it.start >= q.start && it.start < q.end && (it.note || it.inlineNote != null) } } },
            "quote" to { p -> p.lines.any { q -> var x = q.para.box; var r = false; while (x != null) { r = r || x.style.quote; x = x.parent }; r } && p.lines.size > 5 },
            "list" to { p -> p.lines.count { it.marker != null } >= 3 },
            "title" to { p -> p.lines.any { it.para.heading > 0 } && p.lines.size > 6 },
            "box" to { p -> p.rects.any { it.kind == PageRect.FILL } },
            "text" to { p -> p.lines.size > 9 && p.images.isEmpty() },
        ).toMutableMap()
        println("${File(a[1]).name.take(40)}:正文字号 ${met.bodySize} 缩进 ${met.bodyIndent} 内边 ${met.insetL}/${met.insetR} 中文 ${met.cjk} 章 ${b.spine.size}")
        for (sp in b.spine.indices) {
            if (want.isEmpty()) break
            val s = b.section(sp); val cs = Layouter.chunks(s); val pages = l.layout(s, 0, if (cs.size > 1) cs[1] else s.blocks.size)
            tabs = s.blocks.filterIsInstance<TableBlock>().filter { it.rows.maxOf { r -> r.cells.size } > 1 }
            for (q in pages.indices) {
                val hit = want.entries.firstOrNull { it.value(pages[q]) } ?: continue
                if (hit.key == "text" && sp < b.spine.size / 3) continue
                want.remove(hit.key); val first = if (double) q - q % 2 else q
                Render.spread(b, pages, first, cfg, met, m, File(out, "$pre-${hit.key}.png"), double); println("  ${hit.key}: 章$sp 页$first")
            }
        }
    }

    /** 全部书做全书分页,检查不变量:偏移连续、内容不越界、每个字都排上了。 */
    fun run(paths: List<String>, fonts: File) {
        val m = AwtMeasurer(fonts, false); var ok = 0; var pagesAll = 0L; var ms = 0L; var chars = 0L; val bad = ArrayList<String>(); var over = 0; val overS = ArrayList<String>()
        for (p in paths) {
            val name = File(p).name.take(30)
            try {
                val b = EpubBook.open(File(p)); val met = metrics(b)
                for (cfg in listOf(config(44f, true, false), config(60f, false, true))) {
                    val l = Layouter(cfg, met, m)
                    for (i in b.spine.indices) {
                        val s = b.section(i); val t0 = System.nanoTime()
                        val cs = Layouter.chunks(s)
                        for (k in cs.indices) {
                            val to = if (k + 1 < cs.size) cs[k + 1] else s.blocks.size
                            val pages = l.layout(s, cs[k], to)
                            pagesAll += pages.size; var lastEnd = -1
                            for ((q, pg) in pages.withIndex()) {
                                if (pg.start < lastEnd - 0 && pg.start < lastEnd) { if (pg.start + 1 < lastEnd && s.blocks.none { it is TableBlock }) error("章$i 页$q 偏移倒退 ${pg.start} < $lastEnd") }
                                lastEnd = pg.end
                                for (ln in pg.lines) if (ln.right > cfg.width + cfg.fontSize * 0.75f || ln.x < -cfg.fontSize * 0.6f || ln.bottom > cfg.height + cfg.fontSize * 1.2f) { over++; if (overS.size < 25) overS.add("$name 章$i 页$q 右${ln.right.toInt()}/${cfg.width.toInt()} 左${ln.x.toInt()} 底${ln.bottom.toInt()} 「${String(ln.para.text, ln.start, minOf(30, ln.end - ln.start))}」") }
                                for (im in pg.images) if (im.x + im.w > cfg.width + 3 || im.y + im.h > cfg.height + 3 || im.w < 1) { over++; if (overS.size < 25) overS.add("$name 章$i 页$q 图片越界 ${im.x.toInt()},${im.y.toInt()} ${im.w.toInt()}x${im.h.toInt()}") }
                            }
                            // 每个非空段落都必须完整出现
                            if (s.blocks.none { it is TableBlock }) {
                                var want = 0; for (bi in cs[k] until to) { val x = s.blocks[bi]; if (x is ParaBlock && !x.blank && (cfg.publisher || x.pre || x.heading > 0 || Layouter.ornament(x) != 1)) for (c in x.text) if (!c.isWhitespace() && c != '\u00A0' && c != '\u200B') want++ }
                                var got = 0; for (pg in pages) for (ln in pg.lines) for (z in ln.start until ln.end) { val c = ln.para.text[z]; if (!c.isWhitespace() && c != '\u00A0' && c != '\u200B') got++ }
                                if (want != got) error("章$i 段$k 丢字:应 $want 实 $got")
                            }
                        }
                        ms += System.nanoTime() - t0; chars += s.length
                    }
                }
                ok++; b.close()
            } catch (e: Throwable) { bad.add("$name: ${e.javaClass.simpleName} ${e.message} @${e.stackTrace.firstOrNull { it.className.startsWith("app.dengxia.core") }}") }
        }
        println("排版通过 $ok / ${paths.size},共 $pagesAll 页,${chars / 10000} 万字,${ms / 1_000_000} ms")
        println("失败 ${bad.size}"); bad.forEach { println("  $it") }
        println("越界 $over"); overS.forEach { println("  $it") }
    }
}
