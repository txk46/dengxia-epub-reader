package app.dengxia.core.epub

import app.dengxia.core.html.*
import java.io.Closeable
import java.io.File
import java.io.InputStream
import java.net.URLDecoder
import java.security.MessageDigest

class TocEntry(val title: String, val spine: Int, val fragment: String?, val level: Int, val offset: Int = -1) {
    /** 这一条在所在文件里的位置。 */
    fun at(s: Section): Int = if (offset >= 0) offset else if (fragment == null) 0 else s.anchors[fragment]?.start ?: 0
}

class SpineItem(val path: String, val mediaType: String, val size: Long, val linear: Boolean, val fixed: Boolean)

class Metadata(
    val title: String, val authors: List<String>, val language: String, val publisher: String?, val description: String?,
    val date: String?, val subjects: List<String>, val identifier: String?, val fixedLayout: Boolean, val rtl: Boolean,
) { val author: String get() = authors.joinToString("、") }

/** 一本打开的书。解析结果按需生成并缓存；可在任意线程调用。 */
class EpubBook private constructor(private val src: Source) : Closeable, ContentResources {
    private class Item(val id: String, val path: String, val type: String, val props: String)

    lateinit var meta: Metadata private set
    lateinit var spine: List<SpineItem> private set
    var toc: List<TocEntry> = emptyList(); private set
    var coverPath: String? = null; private set

    private val lower = HashMap<String, String>()
    private var prefix = ""
    private val obfuscated = HashMap<String, Int>()     // 路径 -> 1 IDPF, 2 Adobe
    private var idpfKey: ByteArray? = null; private var adobeKey: ByteArray? = null
    private val cssCache = HashMap<String, Stylesheet?>()
    private val sizeCache = HashMap<String, Long>()
    private val spineByPath = HashMap<String, Int>()

    /** 章节解析结果缓存：普通章节留几个，超大章节只留当前一个。 */
    private val sections = object : LinkedHashMap<Int, Section>(8, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<Int, Section>): Boolean {
            if (size <= 1) return false
            var total = 0L; for (s in values) total += s.length
            return size > 6 || total > 1_500_000
        }
    }
    private val lock = Any()

    companion object {
        fun open(file: File): EpubBook = open(Source.of(file))
        fun open(src: Source): EpubBook {
            val b = EpubBook(src)
            try { b.load() } catch (e: BookException) { src.close(); throw e } catch (e: Exception) { src.close(); throw BookException("无法解析这本书：${e.message ?: e.javaClass.simpleName}") }
            return b
        }

        fun normalize(path: String): String {
            if (!path.contains("./") && !path.contains("//") && !path.contains('\\')) return path.trimStart('/')
            val out = ArrayList<String>()
            for (p in path.replace('\\', '/').split('/')) when (p) { "", "." -> {}; ".." -> if (out.isNotEmpty()) out.removeAt(out.size - 1); else -> out.add(p) }
            return out.joinToString("/")
        }
    }

    // ---------- 打开 ----------

    private fun load() {
        for (n in src.names) lower.putIfAbsent(n.lowercase(), n)
        val container = src.names.firstOrNull { it.equals("META-INF/container.xml", true) } ?: src.names.filter { it.endsWith("/META-INF/container.xml", true) }.minByOrNull { it.length }
        if (container != null) prefix = container.substring(0, container.length - "META-INF/container.xml".length)
        var opf: String? = null
        if (container != null) {
            readText(container)?.let { t -> parse(t) { n, a -> if (n == "rootfile" && opf == null) a["full-path"]?.let { p -> opf = find(prefix + normalize(decodeUrl(p))) ?: find(normalize(decodeUrl(p))) } } }
        }
        if (opf == null) opf = src.names.filter { it.endsWith(".opf", true) }.minByOrNull { it.length }
        val opfPath = opf ?: throw BookException(if (src.names.any { it.endsWith(".mobi", true) }) "这是 MOBI 文件，不是 EPUB" else "不是有效的 EPUB 文件")
        loadOpf(opfPath)
    }

    private fun loadOpf(opfPath: String) {
        val text = readText(opfPath) ?: throw BookException("书籍缺少内容清单")
        val items = LinkedHashMap<String, Item>()
        val refs = ArrayList<Triple<String, Boolean, String>>()
        val titles = ArrayList<String>(); val authors = ArrayList<String>(); val subjects = ArrayList<String>(); val ids = LinkedHashMap<String, String>()
        var lang = ""; var pub: String? = null; var desc: String? = null; var date: String? = null
        var uid: String? = null; var coverId: String? = null; var ncxId: String? = null; var guideCover: String? = null
        var fixed = false; var rtl = false
        var cur: String? = null; var curId: String? = null; var curProp: String? = null; val buf = StringBuilder()
        val base = opfPath

        HtmlTokenizer(text, object : MarkupHandler {
            override fun onStart(name: String, attrs: Attrs, selfClosing: Boolean) {
                when (name) {
                    "package" -> uid = attrs["unique-identifier"]
                    "item" -> { val id = attrs["id"]; val h = attrs["href"]; if (id != null && h != null) items[id] = Item(id, resolve(base, h), attrs["media-type"]?.lowercase() ?: "", attrs["properties"] ?: "") }
                    "itemref" -> attrs["idref"]?.let { refs.add(Triple(it, attrs["linear"] != "no", attrs["properties"] ?: "")) }
                    "spine" -> { ncxId = attrs["toc"]; rtl = attrs["page-progression-direction"] == "rtl" }
                    "reference" -> if (attrs["type"]?.lowercase()?.contains("cover") == true && guideCover == null) guideCover = attrs["href"]?.let { resolve(base, it) }
                    "meta" -> {
                        if (attrs["name"]?.lowercase() == "cover") coverId = attrs["content"]
                        if (attrs["name"]?.lowercase() == "fixed-layout" && attrs["content"] == "true") fixed = true
                        curProp = attrs["property"]
                    }
                }
                if (!selfClosing) { cur = name; curId = attrs["id"]; buf.setLength(0) }
            }
            override fun onEnd(name: String) {
                if (name == cur) {
                    val v = buf.toString().trim().replace(Regex("\\s+"), " ")
                    if (v.isNotEmpty()) when (name) {
                        "title" -> titles.add(v)
                        "creator" -> authors.add(v)
                        "language" -> if (lang.isEmpty()) lang = v.lowercase()
                        "publisher" -> if (pub == null) pub = v
                        "description" -> if (desc == null) desc = v
                        "date" -> if (date == null) date = v.take(10)
                        "subject" -> subjects.add(v)
                        "identifier" -> ids[curId ?: "#${ids.size}"] = v
                        "meta" -> if (curProp == "rendition:layout" && v == "pre-paginated") fixed = true
                    }
                }
                cur = null
            }
            override fun onText(src: CharSequence, start: Int, end: Int) { if (cur != null && buf.length < 20000) buf.append(src, start, end) }
        }).run()

        val identifier = uid?.let { ids[it] } ?: ids.values.firstOrNull()
        loadEncryption(identifier, ids.values)

        val list = ArrayList<SpineItem>()
        for ((id, linear, props) in refs) {
            val it = items[id] ?: continue
            val real = find(it.path) ?: continue
            if (spineByPath.containsKey(real)) continue
            spineByPath[real] = list.size
            list.add(SpineItem(real, it.type, maxOf(1, src.size(real)), linear, fixed || "pre-paginated" in props))
        }
        if (list.isEmpty()) for (it in items.values) if ("html" in it.type) { val real = find(it.path) ?: continue; spineByPath[real] = list.size; list.add(SpineItem(real, it.type, maxOf(1, src.size(real)), true, fixed)) }
        if (list.isEmpty()) throw BookException("这本书没有可阅读的内容")
        spine = list

        val fileTitle = opfPath.substringAfterLast('/').substringBeforeLast('.')
        meta = Metadata(clean(titles.firstOrNull { it.isNotBlank() } ?: fileTitle), authors.map { clean(it) }.distinct(), lang, pub, desc?.let { stripTags(it) }, date, subjects, identifier, fixed, rtl)

        // 目录：优先 EPUB 3 导航文档，没有再用 NCX
        val nav = items.values.firstOrNull { "nav" in it.props.split(' ') }?.let { find(it.path) }
        if (nav != null) toc = runCatching { parseNav(nav) }.getOrDefault(emptyList())
        if (toc.size < 2) {
            val ncx = (ncxId?.let { items[it] } ?: items.values.firstOrNull { it.type == "application/x-dtbncx+xml" || it.path.endsWith(".ncx", true) })?.let { find(it.path) } ?: src.names.firstOrNull { it.endsWith(".ncx", true) }
            if (ncx != null) { val t = runCatching { parseNcx(ncx) }.getOrDefault(emptyList()); if (t.size > toc.size) toc = t }
        }

        coverPath = findCover(items, coverId, guideCover)
    }

    private fun clean(s: String) = s.replace('\u3000', ' ').trim()
    private fun stripTags(s: String): String {
        val once = HtmlTokenizer.decode(s, 0, s.length)
        val t = if (once.contains('<')) once.replace(Regex("(?i)<br\\s*/?>|</p>|</div>"), "\n").replace(Regex("<[^>]+>"), "") else once
        return HtmlTokenizer.decode(t, 0, t.length).lines().map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n")
    }

    private fun loadEncryption(id: String?, all: Collection<String>) {
        val p = find(prefix + "META-INF/encryption.xml") ?: return
        var alg: String? = null; var drm = false
        parse(readText(p) ?: return) { n, a ->
            if (n.endsWith("encryptionmethod")) alg = a["algorithm"]
            if (n.endsWith("cipherreference")) {
                val path = a["uri"]?.let { find(prefix + normalize(decodeUrl(it))) ?: find(normalize(decodeUrl(it))) }
                when {
                    alg == "http://www.idpf.org/2008/embedding" -> if (path != null) obfuscated[path] = 1
                    alg == "http://ns.adobe.com/pdf/enc#RC" -> if (path != null) obfuscated[path] = 2
                    path != null && (path.endsWith("html", true) || path.endsWith(".htm", true) || path.endsWith(".xml", true)) -> drm = true
                }
            }
        }
        if (drm) throw BookException("这本书有 DRM 加密，无法打开")
        if (id != null) idpfKey = MessageDigest.getInstance("SHA-1").digest(id.replace(Regex("[ \\t\\r\\n]"), "").toByteArray())
        adobeKey = (listOfNotNull(id) + all).firstNotNullOfOrNull { s ->
            val hex = s.substringAfterLast(':').replace("-", "")
            if (hex.length == 32 && hex.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) ByteArray(16) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() } else null
        }
    }

    // ---------- 目录 ----------

    private fun entry(title: String, href: String?, base: String, level: Int): TocEntry? {
        if (href == null) return null
        val path = resolve(base, href.substringBefore('#'))
        val i = spineByPath[find(path) ?: return null] ?: return null
        return TocEntry(title.replace(Regex("\\s+"), " ").trim().ifEmpty { "·" }, i, href.substringAfter('#', "").ifEmpty { null }?.let { decodeUrl(it) }, level)
    }

    private fun parseNcx(path: String): List<TocEntry> {
        val out = ArrayList<TocEntry>(); var depth = -1
        val titles = ArrayList<StringBuilder>(); val done = ArrayList<Boolean>(); var inText = false; var inMap = false
        HtmlTokenizer(readText(path) ?: return out, object : MarkupHandler {
            override fun onStart(name: String, attrs: Attrs, selfClosing: Boolean) {
                when (name) {
                    "navmap" -> inMap = true
                    "navpoint" -> { depth++; titles.add(StringBuilder()); done.add(false) }
                    "text" -> inText = !selfClosing
                    "content" -> if (inMap && depth >= 0 && !done[depth]) { done[depth] = true; entry(titles[depth].toString(), attrs["src"], path, depth)?.let { out.add(it) } }
                }
            }
            override fun onEnd(name: String) {
                when (name) { "text" -> inText = false; "navpoint" -> if (depth >= 0) { titles.removeAt(depth); done.removeAt(depth); depth-- }; "navmap" -> inMap = false }
            }
            override fun onText(src: CharSequence, start: Int, end: Int) { if (inMap && inText && depth >= 0 && !done[depth]) titles[depth].append(src, start, end) }
        }).run()
        return out
    }

    private fun parseNav(path: String): List<TocEntry> {
        val out = ArrayList<TocEntry>(); var active = false; var sawToc = false; var depth = -1; var href: String? = null; var inA = false; val t = StringBuilder()
        HtmlTokenizer(readText(path) ?: return out, object : MarkupHandler {
            override fun onStart(name: String, attrs: Attrs, selfClosing: Boolean) {
                when (name) {
                    "nav" -> { val ty = attrs["epub:type"] ?: attrs["role"] ?: ""; active = "toc" in ty || (ty.isEmpty() && !sawToc); if ("toc" in ty) { sawToc = true; out.clear() }; depth = -1 }
                    "ol", "ul" -> if (active) depth++
                    "a" -> if (active) { href = attrs["href"]; t.setLength(0); inA = true }
                    "span" -> if (active && !inA) { href = null; t.setLength(0) }
                }
            }
            override fun onEnd(name: String) {
                when (name) {
                    "nav" -> active = false
                    "ol", "ul" -> if (active) depth--
                    "a" -> if (active && inA) { inA = false; entry(t.toString(), href, path, maxOf(0, depth))?.let { out.add(it) } }
                }
            }
            override fun onText(src: CharSequence, start: Int, end: Int) { if (active && inA) t.append(src, start, end) }
        }).run()
        return out
    }

    /** 书里没有目录时，用各章的第一个标题临时生成。 */
    fun buildTocFromHeadings(): List<TocEntry> {
        val out = ArrayList<TocEntry>()
        for (i in spine.indices) {
            val s = section(i)
            var t: String? = null
            for (b in s.blocks) if (b is ParaBlock && !b.blank) { if (b.heading in 1..3 || (b.text.size <= 30 && b.align == Align.CENTER)) t = b.toString(); break }
            val name = t ?: s.title?.takeIf { it != meta.title && it.length < 40 && !it.equals("unknown", true) }
            if (name != null) out.add(TocEntry(name.replace('\n', ' '), i, null, 0))
        }
        return out
    }

    /** 目录明显坏了:大半条目指向同一处,或者全挤在开头、后面的正文都没有条目。 */
    private fun tocBroken(): Boolean {
        val t = toc; if (t.size < 5) return false
        if (t.distinctBy { it.spine to it.fragment }.size <= t.size * 0.65) return true
        if (t.distinctBy { it.spine }.size <= 2 && t.distinctBy { it.spine to it.at(section(it.spine)) }.size <= t.size * 0.65) return true
        val rest = spine.drop(t.maxOf { it.spine } + 1).filter { it.size > 6000 }
        return rest.size >= 4 && rest.sumOf { it.size } > spine.sumOf { it.size } * 0.5
    }

    /**
     * 有些书转换格式时把目录弄坏了:标题都对,跳转位置却全指向开头几个文件。
     * 先按标题文字在正文里重新定位;正文里没有标题、但条目数和正文文件数一致时,逐一对应;再不行就用正文里的标题。
     * 修好了返回 true。
     */
    fun repairToc(): Boolean {
        if (!tocBroken()) return false
        val t = toc; val keys = t.map { titleKey(it.title) }; val want = keys.filter { it.length >= 2 }.toHashSet()
        val spots = ArrayList<Spot>(); val run = ArrayList<Spot>(); val long = ArrayList<Int>()
        fun flush() { if (run.size < 4) spots.addAll(run); run.clear() }       // 连着四条以上都是标题,说明是书里自带的目录页,不算
        for (i in spine.indices) {
            val s = parseSection(i, false); if (s.length > 2000) long.add(i)
            s.forEachPara { p -> if (!p.blank) { val k = if (p.text.size <= 80) titleKey(p.toString()) else ""; if (k in want) run.add(Spot(i, p.start, k)) else flush() } }
            flush()
        }
        val fixed = matchTitles(t, keys, spots)
            ?: (if (long.size == t.size) t.mapIndexed { k, e -> TocEntry(e.title, long[k], null, e.level, 0) } else null)
            ?: buildTocFromHeadings().takeIf { h -> h.size >= 3 && h.count { it.spine in long } >= long.size * 0.6 }
            ?: return false
        toc = fixed; trim(); return true
    }
    private class Spot(val spine: Int, val at: Int, val key: String)

    /** 在正文里按顺序找标题。找到六成以上才算数。 */
    private fun matchTitles(t: List<TocEntry>, keys: List<String>, spots: List<Spot>): List<TocEntry>? {
        val byKey = HashMap<String, ArrayList<Int>>(); for ((i, k) in keys.withIndex()) byKey.getOrPut(k) { ArrayList() }.add(i)
        // 最长的一串「条目次序和正文次序都递增」的对应关系
        val tails = ArrayList<Int>(); val entry = ArrayList<Int>(); val prev = ArrayList<Int>()
        for (s in spots) for (i in byKey[s.key]!!.asReversed()) {
            var lo = 0; var hi = tails.size
            while (lo < hi) { val m = (lo + hi) ushr 1; if (entry[tails[m]] < i) lo = m + 1 else hi = m }
            entry.add(i); prev.add(if (lo > 0) tails[lo - 1] else -1)
            if (lo == tails.size) tails.add(entry.size - 1) else tails[lo] = entry.size - 1
        }
        if (tails.size < maxOf(3, (t.size * 0.6).toInt())) return null
        val hit = BooleanArray(t.size); var k = tails.last(); while (k >= 0) { hit[entry[k]] = true; k = prev[k] }
        val at = arrayOfNulls<Spot>(t.size); var j = 0
        for (i in t.indices) if (hit[i]) { while (spots[j].key != keys[i]) j++; at[i] = spots[j++] }
        val out = ArrayList<TocEntry>(); var last: Spot? = null
        for ((i, e) in t.withIndex()) {
            val s = at[i]
            if (s != null) { out.add(TocEntry(e.title, s.spine, null, e.level, s.at)); last = s; continue }
            // 没找到标题的条目:原来的位置夹在前后两条之间才保留
            val next = (i + 1 until t.size).firstNotNullOfOrNull { at[it] }
            if ((last == null || e.spine > last.spine) && (next == null || e.spine < next.spine)) out.add(e)
        }
        return out
    }
    private fun titleKey(s: String): String { val b = StringBuilder(s.length); for (c in s) if (c.isLetterOrDigit()) b.append(c.lowercaseChar()); return b.toString() }

    // ---------- 封面 ----------

    private fun findCover(items: Map<String, Item>, coverId: String?, guide: String?): String? {
        fun img(p: String?): String? = p?.let { find(it) }?.takeIf { imageSize(it) != 0L }
        items.values.firstOrNull { "cover-image" in it.props }?.let { img(it.path)?.let { p -> return p } }
        if (coverId != null) {
            val it = items[coverId] ?: items.values.firstOrNull { x -> x.path.endsWith(coverId) }
            if (it != null) { img(it.path)?.let { p -> return p }; if ("html" in it.type) firstImage(find(it.path))?.let { p -> return p } }
        }
        firstImage(guide?.let { find(it.substringBefore('#')) })?.let { return it }
        items.values.filter { it.type.startsWith("image/") && "cover" in (it.id + it.path.substringAfterLast('/')).lowercase() }.maxByOrNull { src.size(find(it.path) ?: "") }?.let { img(it.path)?.let { p -> return p } }
        for (k in 0 until minOf(2, spine.size)) if (spine[k].size < 12000) firstImage(spine[k].path)?.let { return it }
        return null
    }

    private fun firstImage(path: String?): String? {
        if (path == null) return null
        if (imageSize(path) != 0L) return path
        var r: String? = null
        parse(readText(path) ?: return null) { n, a -> if (r == null && (n == "img" || n == "image")) (a["src"] ?: a.href())?.let { h -> find(resolve(path, h))?.let { p -> val s = imageSize(p); if ((s ushr 32) > 100 && (s and 0xFFFFFFFFL) > 100) r = p } } }
        return r
    }

    // ---------- 内容 ----------

    fun section(i: Int): Section {
        synchronized(lock) { sections[i]?.let { return it } }
        val s = parseSection(i, false)
        markChapters(i, s)
        synchronized(lock) { sections[i] = s }
        return s
    }

    /** 解析但不进缓存，给后台统计页数用，免得把正在读的章节挤出去。 */
    fun parse(i: Int): Section {
        synchronized(lock) { sections[i]?.let { return it } }
        return if (spine[i].size > 2_000_000) section(i) else parseSection(i, false).also { markChapters(i, it) }
    }

    /** 一个文件里装了好几章时，让每章另起一页。依据目录指向的位置，以及分布不太密的大标题。 */
    private fun markChapters(i: Int, s: Section) {
        if (s.length < 5000 || s.blocks.size < 4) return
        val at = HashSet<Int>()
        val marks = toc.filter { it.spine == i && (it.offset > 0 || it.fragment != null && it.fragment in s.anchors) }.map { it.level to it.at(s) }
        for (level in 0..2) { val m = marks.filter { it.first <= level }; if (m.isNotEmpty() && s.length / m.size >= 2500) m.forEach { at.add(it.second) } }
        for (h in 1..2) { val m = s.blocks.filter { it is ParaBlock && it.heading in 1..h }; if (m.isNotEmpty() && s.length / m.size >= 4000) m.forEach { at.add(it.start) } }
        for (o in at) {
            var lo = 0; var hi = s.blocks.size - 1
            while (lo < hi) { val m = (lo + hi) ushr 1; if (s.blocks[m].end > o) hi = m else lo = m + 1 }
            // 「第三章」和章名分成两行、锚点在后一行时，从前一行开始
            while (lo > 0) { val b = s.blocks[lo - 1]; if (b is ParaBlock && (b.heading > 0 || b.blank && lo > 1 && (s.blocks[lo - 2] as? ParaBlock)?.let { it.heading > 0 } == true)) lo-- else break }
            if (lo > 0) s.blocks[lo].breakBefore = true
        }
    }

    private var noteIndex = -1; private var noteSection: Section? = null
    /** 含隐藏脚注的版本，只用来取注释正文。 */
    private fun sectionWithNotes(i: Int): Section {
        synchronized(lock) { if (noteIndex == i) return noteSection!! }
        val s = parseSection(i, true)
        synchronized(lock) { noteIndex = i; noteSection = s }
        return s
    }

    private fun parseSection(i: Int, showHidden: Boolean): Section {
        val item = spine.getOrNull(i) ?: return Section.EMPTY
        if (item.mediaType.startsWith("image/") && item.mediaType != "image/svg+xml") {
            val sz = imageSize(item.path)
            return Section(listOf(ImageBlock(null, 0, ImageRef(item.path, (sz ushr 32).toInt(), sz.toInt(), 0f, 0f, 0f, 0f, 0f, 0f, null, true), Align.CENTER, null)), emptyMap(), 1, null)
        }
        return BlockBuilder(readText(item.path) ?: return Section.EMPTY, item.path, this, showHidden).build()
    }

    /** 释放解析缓存（内存紧张时调用）。 */
    fun trim() = synchronized(lock) { sections.clear(); noteIndex = -1; noteSection = null }

    class Target(val spine: Int, val fragment: String?)

    /** 解析书内链接；外部网址返回 null。 */
    fun target(fromSpine: Int, href: String): Target? {
        if (href.startsWith("http:") || href.startsWith("https:") || href.startsWith("mailto:") || href.startsWith("javascript:")) return null
        val frag = href.substringAfter('#', "").ifEmpty { null }?.let { decodeUrl(it) }
        val p = href.substringBefore('#')
        val i = if (p.isEmpty()) fromSpine else spineByPath[find(resolve(spine[fromSpine].path, p)) ?: return null] ?: return null
        return Target(i, frag)
    }

    /** 取注释正文。找不到或目标不像注释（太长、是标题）时返回 null。 */
    fun noteText(fromSpine: Int, href: String, limit: Int = 1200): String? {
        val t = target(fromSpine, href) ?: return null
        val id = t.fragment ?: return null
        val s = sectionWithNotes(t.spine)
        val a = s.anchors[id] ?: return null
        val paras = ArrayList<ParaBlock>(); s.forEachPara { if (!it.blank) paras.add(it) }
        var k = paras.indexOfFirst { it.end >= a.start }
        if (k < 0) return null
        val sb = StringBuilder()
        if (a.end > a.start) {
            while (k < paras.size && paras[k].start < a.end && sb.length < limit) { add(sb, paras[k]); k++ }
        } else {
            if (paras[k].end == a.start && k + 1 < paras.size && paras[k].text.size > 2) { /* 锚点落在段尾，仍取本段 */ }
            add(sb, paras[k]); k++
        }
        // 注释可能分成几段：后面的段落如果不是以链接或编号开头，就一并带上
        while (k < paras.size && sb.length < limit && a.end <= a.start) {
            val p = paras[k]
            if (p.heading > 0 || p.links.any { it.start < 3 } || startsLikeNote(p.text) || p.box !== paras[k - 1].box && p.text.size > 400) break
            if (s.anchors.values.any { it.start == p.start }) break
            add(sb, p); k++
            if (k > 8 + paras.size) break
        }
        return sb.toString().trim().ifEmpty { null }
    }

    class NoteRef(val label: String, val text: String)

    /**
     * 判断一个链接是不是注释，是就返回正文。
     * 除了书里明确标出的脚注，像 [60]、①、* 这样的短标号或上标链接，只要目标是一段文字而不是标题，也算注释；
     * 注释列表里指回正文的链接不算。
     */
    fun note(fromSpine: Int, p: ParaBlock, l: Link): NoteRef? {
        val raw = StringBuilder(); for (k in l.start until minOf(l.end, p.text.size)) if (p.text[k] != OBJ) raw.append(p.text[k])
        val label = raw.toString().trim()
        l.inlineNote?.let { return NoteRef(label, it) }
        if (!l.note) {
            val icon = label.isEmpty() && p.imageAt(l.start)?.img?.let { it.w <= 80 && it.h <= 80 } == true
            if (!icon && !noteLabel.matches(label) && !(label.length <= 6 && label.any { it.isDigit() } && p.styleAt(l.start).shift == 1)) return null
        }
        val t = target(fromSpine, l.href) ?: return null
        val id = t.fragment ?: return null
        if (l.start <= 1 && !l.note) {
            // 段首的标号多半是注释列表里的「返回」链接：目标处的链接不在段首，说明那边才是正文
            val a = section(t.spine).anchors[id]
            if (a != null) { var back = false; section(t.spine).forEachPara { q -> if (a.start in q.start..q.end) for (x in q.links) if (x.start > 1 && Math.abs(q.start + x.start - a.start) <= 12) back = true }; if (back) return null }
        }
        if (!l.note) {
            val sec = sectionWithNotes(t.spine); val a = sec.anchors[id] ?: return null
            var head = false; sec.forEachPara { q -> if (a.start >= q.start && a.start < q.end && q.heading > 0) head = true }
            if (head) return null
        }
        val text = noteText(fromSpine, l.href) ?: return null
        return if (text == label) null else NoteRef(label, text)
    }
    private val looseLabel = Regex("[\u2460-\u2473\u3251-\u325F\u32B1-\u32BF]|[\\[\u3014\uFF08(\u3010]\\s*\\d{1,3}\\s*[\\]\u3015\uFF09)\u3011]|[*\uFF0A]{1,3}")

    /** 上标标号没有做成链接时,往后找第一个以同样标号开头的段落当作注释。 */
    fun looseNote(s: Section, p: ParaBlock, at: Int, end: Int): NoteRef? {
        val label = String(p.text, at, end - at).trim(); if (!looseLabel.matches(label)) return null
        var hit: ParaBlock? = null
        s.forEachPara { q ->
            if (hit != null || q.blank || q.start < p.end) return@forEachPara
            var i = 0; while (i < q.text.size && q.text[i].isWhitespace()) i++
            if (i + label.length < q.text.size && q.text.size > label.length + 1) { var k = 0; while (k < label.length && q.text[i + k] == label[k]) k++; if (k == label.length) hit = q }
        }
        val q = hit ?: return null
        return NoteRef(label, String(q.text).replace(OBJ.toString(), "").trim().removePrefix(label).trim().take(1200))
    }

    private val noteLabel = Regex("^[\\[(（〔【<〈]?\\s*(注|注释|译注|原注|校注|note|n)?\\s*[:：.]?\\s*([0-9０-９]{1,4}|[①-⑳㉑-㉟❶-❿⑴-⒇]|[ivxlc]{1,5}|[a-zA-Z]|[*＊†‡§¶#]{1,4}|[一二三四五六七八九十]{1,3}|注|注释|译注|原注)\\s*[\\])）〕】>〉.]?$", RegexOption.IGNORE_CASE)

    private fun add(sb: StringBuilder, p: ParaBlock) { if (sb.isNotEmpty()) sb.append('\n'); for (c in p.text) if (c != OBJ) sb.append(c) }
    private fun startsLikeNote(t: CharArray): Boolean { val c = t.firstOrNull() ?: return true; return c.isDigit() || c == '[' || c == '〔' || c == '【' || c in '①'..'⑳' || c == '*' || c == '注' }

    // ---------- 资源 ----------

    fun has(path: String) = find(path) != null

    /** 读取资源；被混淆的字体会自动还原。 */
    fun open(path: String): InputStream? {
        val real = find(path) ?: return null
        val s = src.open(real) ?: return null
        val kind = obfuscated[real] ?: return s
        val key = (if (kind == 1) idpfKey else adobeKey) ?: return s
        val data = s.use { it.readBytes() }
        val n = minOf(data.size, if (kind == 1) 1040 else 1024)
        for (k in 0 until n) data[k] = (data[k].toInt() xor key[k % key.size].toInt()).toByte()
        return data.inputStream()
    }

    fun bytes(path: String): ByteArray? = open(path)?.use { it.readBytes() }
    private fun readText(path: String): String? = open(path)?.use { TextDecoder.decode(it.readBytes()) }

    /** 路径容错：先精确匹配，再忽略大小写，最后按文件名兜底。 */
    fun find(path: String): String? {
        if (src.size(path) >= 0) return path
        lower[path.lowercase()]?.let { return it }
        if (prefix.isNotEmpty() && !path.startsWith(prefix)) lower[(prefix + path).lowercase()]?.let { return it }
        return null
    }

    override fun resolve(base: String, href: String): String {
        val h = decodeUrl(href.substringBefore('#').substringBefore('?').trim())
        if (h.isEmpty()) return base
        val dir = base.substringBeforeLast('/', "")
        return normalize(if (h.startsWith("/")) prefix + h.substring(1) else if (dir.isEmpty()) h else "$dir/$h")
    }

    override fun stylesheet(path: String): Stylesheet? {
        synchronized(cssCache) { if (cssCache.containsKey(path)) return cssCache[path] }
        synchronized(cssCache) { cssCache[path] = null }      // 防止 @import 循环引用
        val s = readText(path)?.let { t -> CssParser(t, { resolve(path, it) }, { stylesheet(it) }).parse() }
        synchronized(cssCache) { cssCache[path] = s }
        return s
    }

    override fun imageSize(path: String): Long {
        synchronized(sizeCache) { sizeCache[path]?.let { return it } }
        val v = find(path)?.let { src.open(it) }?.let { ImageSize.read(it) } ?: 0L
        synchronized(sizeCache) { sizeCache[path] = v }
        return v
    }

    /** 已加载样式表里声明的内嵌字体。 */
    fun fontFaces(): List<FontFaceRule> {
        for (n in src.names) if (n.endsWith(".css", true)) stylesheet(n)
        return synchronized(cssCache) { cssCache.values.filterNotNull().flatMap { it.fontFaces } }.distinctBy { it.family + it.weight + it.italic }.filter { find(it.src) != null }
    }

    private fun decodeUrl(s: String): String = if (!s.contains('%')) s else try { URLDecoder.decode(s.replace("+", "%2B"), "UTF-8") } catch (e: Exception) { s }

    private fun parse(t: String, f: (String, Attrs) -> Unit) = HtmlTokenizer(t, object : MarkupHandler {
        override fun onStart(name: String, attrs: Attrs, selfClosing: Boolean) = f(name, attrs)
        override fun onEnd(name: String) {}
        override fun onText(src: CharSequence, start: Int, end: Int) {}
    }).run()

    override fun close() { trim(); src.close() }
}
