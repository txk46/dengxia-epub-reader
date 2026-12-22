package app.dengxia.core.html

/** 构建内容块时需要的书内资源。 */
interface ContentResources {
    fun stylesheet(path: String): Stylesheet?
    /** 图片原始尺寸,高 32 位宽、低 32 位高;读不到返回 0。 */
    fun imageSize(path: String): Long
    fun resolve(base: String, href: String): String
}

/**
 * 把一个 XHTML 文件流式转换为内容块列表。
 * @param showHidden 为真时保留平时隐藏的脚注内容(供注释弹窗取文)
 */
class BlockBuilder(private val html: String, private val base: String, private val res: ContentResources, private val showHidden: Boolean = false) : MarkupHandler {

    private object D { const val INLINE = 0; const val BLOCK = 1; const val NONE = 2; const val ITEM = 3; const val TABLE = 4; const val ROWS = 5; const val ROW = 6; const val CELL = 7 }

    private class Node(@JvmField val elem: Elem) {
        @JvmField var text = TextStyle()
        @JvmField var display = D.INLINE
        @JvmField var align = Align.START
        @JvmField var indent = 0f; @JvmField var indentSet = false
        @JvmField var lineHeight = 0f
        @JvmField var ghost = false           // 文字颜色是透明的:扫描版漫画盖在图上的隐形识别文字,不显示
        @JvmField var pre = 0                 // 0 折叠空白 1 保留 2 只保留换行
        @JvmField var listType = "disc"; @JvmField var counter = 0
        @JvmField var box: Box? = null
        @JvmField var heading = 0
        @JvmField var children = 0; @JvmField var lastChild: Elem? = null
        @JvmField var breakAfter = false
        @JvmField var linkStart = -1; @JvmField var href: String? = null; @JvmField var noteLink = false
        @JvmField var anchor: Anchor? = null
        @JvmField var table: TableCtx? = null
        @JvmField var closing: String = ""      // q 的收尾引号
    }

    private class TableCtx(@JvmField val start: Int) {
        val rows = ArrayList<Row>(); var cells: ArrayList<Cell>? = null; var rowHeader = false
        var cellBlocks: ArrayList<Block>? = null; var colspan = 1; var rowspan = 1; var header = false; var bg = 0; var middle = false
        var bordered = false; var lined = false
        lateinit var outer: ArrayList<Block>
        var headSection = false
    }

    private var sheets = ArrayList<Stylesheet>()
    private var styleSet: StyleSet? = null
    private val styleText = StringBuilder()
    private var inStyle = false; private var inTitle = false
    private val title = StringBuilder()
    private val stack = ArrayList<Node>(32)
    private var out = ArrayList<Block>()
    private val anchors = HashMap<String, Anchor>()
    private var base0 = 0                       // 当前段落的起始偏移
    private var skip: String? = null; private var skipDepth = 0
    private var pendingBreak = false
    private var pendingMarker: String? = null
    private var sawBody = false

    // 当前段落
    private val sb = StringBuilder()
    private var runAt = IntArray(16); private val runStyle = ArrayList<TextStyle>()
    private val links = ArrayList<Link>(); private val images = ArrayList<InlineImage>(); private val rubies = ArrayList<Ruby>()
    private var ws = 0                          // 0 无 1 空格 2 含换行的空白
    private var paraNode: Node? = null
    private var rubyStart = -1; private var rubyText: StringBuilder? = null
    private val interned = HashMap<TextStyle, TextStyle>()
    private val boxStyles = HashMap<BoxStyle, BoxStyle>()

    fun build(): Section {
        val root = Node(Elem("#root", null, emptyList(), null, null, 1, null)); root.display = D.BLOCK
        stack.add(root)
        HtmlTokenizer(html, this).run()
        while (stack.size > 1) pop()
        flush()
        return Section(out, anchors, base0, title.toString().trim().ifEmpty { null })
    }

    // ---------- 标签 ----------

    override fun onStart(name: String, attrs: Attrs, selfClosing: Boolean) {
        if (skip != null) { if (!selfClosing && name == skip) skipDepth++; return }
        when (name) {
            "html", "head", "meta", "base", "col", "colgroup", "param", "source", "track", "link", "title", "style" -> { headTag(name, attrs, selfClosing); return }
            "script", "audio", "video", "iframe", "canvas", "rp", "rtc", "annotation", "annotation-xml", "template", "select", "textarea", "noscript", "map", "datalist", "desc", "defs", "page-map", "metadata" -> {
                if (!selfClosing) { skip = name; skipDepth = 1 }; return
            }
        }
        if (inTitle) inTitle = false
        if (name == "body") sawBody = true
        autoClose(name)
        val parent = stack.last()
        val id = attrs["id"]?.ifEmpty { null } ?: if (name == "a") attrs["name"]?.ifEmpty { null } else null
        val cls = attrs["class"]?.let { splitClasses(it) } ?: emptyList()
        parent.children++
        val prev = parent.lastChild
        prev?.prev?.prev?.prev = null                     // 只保留最近几个兄弟,避免长链占内存
        val elem = Elem(name, id, cls, if (attrs.size > 0 && needsAttrs(attrs)) attrs.copy() else null, parent.elem, parent.children, prev)
        parent.lastChild = elem
        val node = Node(elem)
        compute(node, parent, attrs)

        val type = attrs["epub:type"] ?: attrs["role"]
        val footnoteBody = (name == "aside" && type != null && ("footnote" in type || "rearnote" in type || "endnote" in type)) || "duokan-footnote-content" in cls || "duokan-footnote-item" in cls
        if (footnoteBody && showHidden) { if (node.display == D.NONE) node.display = D.BLOCK }
        else if (footnoteBody && (name == "aside" || name == "ol")) node.display = D.NONE
        if (node.display == D.NONE && showHidden && id != null) node.display = if (name in INLINE_TAGS) D.INLINE else D.BLOCK
        if (node.display == D.NONE) { if (!selfClosing && name !in VOID) { skip = name; skipDepth = 1 }; return }

        if (node.display != D.INLINE) openBlock(node, parent, name, attrs) else node.box = parent.box
        if (id != null && id !in anchors) { val a = Anchor(base0 + sb.length, -1); anchors[id] = a; if (node.display != D.INLINE) node.anchor = a }

        when (name) {
            "br" -> { newline(); return }
            "hr" -> { rule(node, attrs); return }
            "img", "image" -> { image(node, attrs, cls); return }
            "wbr" -> { put('\u200B', node); return }
            "svg" -> node.display = D.INLINE
            "q" -> { node.closing = "\u201D"; appendRaw("\u201C", node) }
            "ruby" -> rubyStart = posAfterSpace(node)
            "rt" -> if (!selfClosing) rubyText = StringBuilder()
            "object", "embed" -> { val src = attrs["data"] ?: attrs["src"]; if (src != null && isImage(src)) { image(node, attrs, cls); if (!selfClosing && name == "object") { skip = name; skipDepth = 1 }; return } }
            "input" -> return
            "a" -> attrs.href()?.let { h ->
                node.href = h; node.linkStart = posAfterSpace(node)
                node.noteLink = (type != null && ("noteref" in type || "footnote" in type)) || cls.any { it.contains("footnote") || it.contains("noteref") }
            }
        }
        if (selfClosing || name in VOID) { if (node.display != D.INLINE) closeBlock(node); closeAnchor(node); return }
        stack.add(node)
    }

    override fun onEnd(name: String) {
        if (skip != null) { if (name == skip && --skipDepth == 0) skip = null; return }
        when (name) {
            "style" -> { if (inStyle) { inStyle = false; sheets.add(css(styleText.toString())); styleText.setLength(0); styleSet = null }; return }
            "title" -> { inTitle = false; return }
            "html", "head", "br", "hr", "img" -> return
        }
        var k = stack.size - 1
        while (k > 0 && stack[k].elem.tag != name) {
            // 行内标签的收尾不允许越过单元格边界
            if (stack[k].display == D.CELL && name in INLINE_TAGS) return
            k--
        }
        if (k <= 0) { if (name == "p") flush(); return }
        while (stack.size > k) pop()
    }

    override fun onText(src: CharSequence, start: Int, end: Int) {
        if (skip != null) return
        if (inStyle) { styleText.append(src, start, end); return }
        if (inTitle) { if (title.length < 200) title.append(src, start, minOf(end, start + 200)); return }
        rubyText?.let { r -> for (i in start until end) if (!src[i].isWhitespace()) r.append(src[i]); return }
        val node = stack.last()
        if (node.table != null && node.display != D.CELL) { for (i in start until end) if (!src[i].isWhitespace()) { append(src, start, end, node); return }; return }
        append(src, start, end, node)
    }

    private fun headTag(name: String, attrs: Attrs, selfClosing: Boolean) {
        when (name) {
            "title" -> if (!selfClosing) { if (sawBody) { skip = "title"; skipDepth = 1 } else inTitle = true }
            "style" -> if (!selfClosing) inStyle = true
            "link" -> {
                val rel = attrs["rel"]?.lowercase() ?: ""
                if ("stylesheet" in rel && "alternate" !in rel) attrs.href()?.let { h -> res.stylesheet(res.resolve(base, h))?.let { sheets.add(it); styleSet = null } }
            }
        }
    }

    private fun css(text: String) = CssParser(text, { res.resolve(base, it) }, { res.stylesheet(it) }).parse()

    private fun autoClose(name: String) {
        fun closeTo(tags: Set<String>, stop: Set<String>) {
            var k = stack.size - 1
            while (k > 0) { val t = stack[k].elem.tag; if (t in tags) { while (stack.size > k) pop(); return }; if (t in stop) return; k-- }
        }
        when (name) {
            "p", "h1", "h2", "h3", "h4", "h5", "h6" -> if (stack.any { it.elem.tag == "p" }) {
                var k = stack.size - 1
                while (k > 0) { val nd = stack[k]; if (nd.elem.tag == "p") { while (stack.size > k) pop(); break }; if (nd.display != D.INLINE) break; k-- }
            }
            "li" -> closeTo(setOf("li"), setOf("ul", "ol", "table"))
            "dt", "dd" -> closeTo(setOf("dt", "dd"), setOf("dl", "table"))
            "tr" -> closeTo(setOf("tr"), setOf("table"))
            "td", "th" -> closeTo(setOf("td", "th"), setOf("tr", "table"))
            "tbody", "thead", "tfoot" -> closeTo(setOf("tbody", "thead", "tfoot"), setOf("table"))
            "rt" -> closeTo(setOf("rt"), setOf("ruby"))
        }
    }

    private fun pop() {
        val nd = stack.removeAt(stack.size - 1)
        when (nd.elem.tag) {
            "rt" -> { val r = rubyText; rubyText = null; if (r != null && rubyStart in 0 until sb.length) { rubies.add(Ruby(rubyStart, sb.length, r.toString())); rubyStart = sb.length }; return }
            "ruby" -> rubyStart = -1
        }
        if (nd.closing.isNotEmpty()) appendRaw(nd.closing, nd)
        val href = nd.href
        if (href != null && sb.length > nd.linkStart && nd.linkStart >= 0) links.add(Link(nd.linkStart, sb.length, href, nd.noteLink))
        if (nd.display != D.INLINE) closeBlock(nd)
        closeAnchor(nd)
    }

    private fun closeAnchor(nd: Node) { nd.anchor?.let { it.end = maxOf(it.start, base0) } }

    // ---------- 块 ----------

    private fun openBlock(nd: Node, parent: Node, name: String, attrs: Attrs) {
        flush()
        val t = currentTable()
        when (nd.display) {
            D.TABLE -> { val c = TableCtx(base0); c.outer = out; c.bordered = (attrs["border"] ?: "0") != "0"; nd.table = c }
            D.ROWS -> { nd.table = t; t?.headSection = name == "thead" }
            D.ROW -> { nd.table = t; if (t != null) { endRow(t); t.cells = ArrayList(); t.rowHeader = t.headSection } }
            D.CELL -> {
                nd.table = t
                if (t != null) {
                    if (t.cells == null) t.cells = ArrayList()
                    t.colspan = attrs["colspan"]?.trim()?.toIntOrNull()?.coerceIn(1, 50) ?: 1
                    t.rowspan = attrs["rowspan"]?.trim()?.toIntOrNull()?.coerceIn(1, 200) ?: 1
                    t.header = name == "th"; t.bg = nd.box?.style?.bg ?: 0
                    nd.box?.style?.let { if (it.bl > 0 || it.br > 0) t.bordered = true else if (it.bt > 0 || it.bb > 0) t.lined = true }
                    t.middle = true
                    t.cellBlocks = ArrayList(); out = t.cellBlocks!!
                    nd.box = null
                }
            }
            else -> if (name == "caption") nd.box = parent.box
        }
        if (nd.display == D.ITEM) {
            val list = parent
            list.counter++
            val start = attrs["value"]?.trim()?.toIntOrNull(); if (start != null) list.counter = start
            pendingMarker = marker(nd.listType, list.counter)
        }
    }

    private fun currentTable(): TableCtx? { for (k in stack.indices.reversed()) { stack[k].table?.let { return it } }; return null }

    private fun endRow(t: TableCtx) { t.cells?.let { if (it.isNotEmpty()) t.rows.add(Row(it, t.rowHeader || it.all { c -> c.header })) }; t.cells = null }

    private fun closeBlock(nd: Node) {
        flush()
        val t = nd.table
        when (nd.display) {
            D.CELL -> if (t != null) { t.cells?.add(Cell(t.cellBlocks ?: emptyList(), t.colspan, t.rowspan, t.header, t.bg, t.middle)); t.cellBlocks = null; out = t.outer }
            D.ROW -> if (t != null) endRow(t)
            D.ROWS -> t?.headSection = false
            D.TABLE -> if (t != null) {
                endRow(t); out = t.outer
                if (t.rows.isNotEmpty()) emit(TableBlock(nd.box, t.start, base0, t.rows, t.bordered, t.lined))
            }
            D.ITEM -> pendingMarker = null
        }
        if (nd.breakAfter) pendingBreak = true
    }

    private fun emit(b: Block) {
        if (pendingBreak) { b.breakBefore = true; pendingBreak = false }
        pendingMarker?.let { b.marker = it; pendingMarker = null }
        out.add(b)
    }

    // ---------- 段落文字 ----------

    private fun posAfterSpace(nd: Node): Int { if (ws != 0 && sb.isNotEmpty()) { addSpace(nd); ws = 0 }; return sb.length }

    private fun mark(nd: Node) {
        if (paraNode == null) paraNode = blockOf(nd)
        val st = nd.text
        val n = runStyle.size
        if (n > 0 && runStyle[n - 1] === st) return
        if (n > 0 && runAt[n - 1] == sb.length) { runStyle[n - 1] = st; return }
        if (n == runAt.size) runAt = runAt.copyOf(n * 2)
        runAt[n] = sb.length; runStyle.add(st)
    }

    private fun blockOf(nd: Node): Node { if (nd.display != D.INLINE) return nd; for (k in stack.indices.reversed()) if (stack[k].display != D.INLINE) return stack[k]; return stack[0] }

    private fun put(c: Char, nd: Node) { if (ws != 0) { if (sb.isNotEmpty()) addSpace(nd); ws = 0 }; mark(nd); sb.append(c) }

    private fun addSpace(nd: Node) { val l = sb[sb.length - 1]; if (l != ' ' && l != '\n') { mark(nd); sb.append(' ') } }

    private fun appendRaw(s: String, nd: Node) { for (c in s) put(c, nd) }

    private fun append(src: CharSequence, start: Int, end: Int, nd: Node) {
        if (nd.ghost) return
        if (nd.pre == 1) {
            for (i in start until end) when (val c = src[i]) {
                '\r' -> {}
                '\n' -> { mark(nd); sb.append('\n') }
                '\t' -> { mark(nd); sb.append("    ") }
                else -> { mark(nd); sb.append(if (c == ' ') '\u00A0' else c) }
            }
            return
        }
        val tr = nd.text.transform; val caps = nd.text.smallCaps
        for (i in start until end) {
            var c = src[i]
            if (c == ' ' || c == '\t' || c == '\r' || c == '\n') {
                if (c == '\n' && nd.pre == 2) { newline(); continue }
                if (ws == 0) ws = 1
                if (c == '\n') ws = 2
                continue
            }
            if (c.code < 0x20 || c == '\uFEFF') continue
            if (ws != 0) {
                if (sb.isNotEmpty()) {
                    val p = sb[sb.length - 1]
                    val drop = p == ' ' || p == '\n' || (ws == 2 && isWide(p) && isWide(c))   // 源码换行不应在汉字间产生空格
                    if (!drop) { mark(nd); sb.append(' ') }
                }
                ws = 0
            }
            if (tr != 0) c = when (tr) {
                1 -> c.uppercaseChar()
                2 -> c.lowercaseChar()
                else -> if (sb.isEmpty() || !sb[sb.length - 1].isLetterOrDigit() && sb[sb.length - 1] != '\'' && sb[sb.length - 1] != '\u2019') c.uppercaseChar() else c
            }
            if (caps && c in 'a'..'z') { markCaps(nd); sb.append(c.uppercaseChar()) } else { mark(nd); sb.append(c) }
        }
    }

    private var capsFrom: TextStyle? = null; private var capsTo: TextStyle? = null
    /** 小型大写:小写字母转大写并缩小。 */
    private fun markCaps(nd: Node) {
        if (capsFrom !== nd.text) { capsFrom = nd.text; capsTo = intern(nd.text.copy(size = nd.text.size * 0.8f)) }
        if (paraNode == null) paraNode = blockOf(nd)
        val st = capsTo!!; val n = runStyle.size
        if (n > 0 && runStyle[n - 1] === st) return
        if (n > 0 && runAt[n - 1] == sb.length) { runStyle[n - 1] = st; return }
        if (n == runAt.size) runAt = runAt.copyOf(n * 2)
        runAt[n] = sb.length; runStyle.add(st)
    }

    private fun isWide(c: Char) = Cjk.isCjk(c) || Cjk.isCjkPunct(c) || Cjk.isAmbiguous(c)

    private fun newline() {
        ws = 0
        val nd = stack.last()
        while (sb.isNotEmpty() && sb[sb.length - 1] == ' ') sb.setLength(sb.length - 1)
        trimRuns()
        mark(nd); sb.append('\n')
    }

    private fun trimRuns() { while (runStyle.size > 1 && runAt[runStyle.size - 1] >= sb.length) runStyle.removeAt(runStyle.size - 1) }

    private fun flush() {
        ws = 0
        if (sb.isEmpty()) { reset(); return }
        val nd = paraNode ?: blockOf(stack.last())
        // 还没关闭的链接,在段落断开处先收一段,剩下的并入下一段
        for (s in stack) if (s.href != null && s.linkStart in 0 until sb.length) { links.add(Link(s.linkStart, sb.length, s.href!!, s.noteLink)); s.linkStart = 0 } else if (s.href != null) s.linkStart = 0
        var e = sb.length
        while (e > 0 && (sb[e - 1] == ' ' || sb[e - 1] == '\n')) e--
        if (e == 0) { if (sb.contains('\n') && out.isNotEmpty() && out.last() !is ImageBlock) blank(nd); reset(); return }
        sb.setLength(e); trimRuns()
        if (images.isNotEmpty() && onlyImages()) {
            for (im in images) { emit(ImageBlock(nd.box, base0, im.img, nd.align, links.firstOrNull { im.at >= it.start && im.at < it.end })); base0 += 1 }
            reset(); return
        }
        if (isBlank(0, e)) { if (images.isEmpty()) { blank(nd); reset(); return } }
        split(nd, e)
        reset()
    }

    private fun blank(nd: Node) {
        if (out.lastOrNull().let { it is ParaBlock && it.blank }) return
        val st = if (runStyle.isEmpty()) nd.text else runStyle[0]
        emit(ParaBlock(nd.box, base0, charArrayOf(' '), intArrayOf(0), arrayOf(st), Align.START, 0f, false, 0f, false, 0, true, emptyList(), emptyList(), emptyList(), st.size)); base0 += 2
    }

    private fun onlyImages(): Boolean { for (c in sb) if (c != OBJ && c != ' ' && c != '\n' && c != '\u00A0' && c != '\u3000') return false; return true }
    private fun isBlank(s: Int, e: Int): Boolean { for (i in s until e) { val c = sb[i]; if (c != ' ' && c != '\n' && c != '\u00A0' && c != '\u3000' && c != '\u200B') return false }; return true }

    /** 用连续换行或"换行+全角空格"分段的旧式排版,拆成真正的段落;夹在文字里的大图也单独成块。 */
    private fun split(nd: Node, n: Int) {
        val pre = nd.pre == 1
        val cuts = ArrayList<Int>(2)
        if (!pre) for (i in 0 until n) {
            if (sb[i] == '\n' && i + 1 < n && (sb[i + 1] == '\n' || sb[i + 1] == '\u3000' || (sb[i + 1] == '\u00A0' && i + 2 < n && sb[i + 2] == '\u00A0'))) cuts.add(i)
        }
        for (im in images) if (bigImage(im.img)) { cuts.add(im.at); cuts.add(im.at + 1) }
        if (cuts.isEmpty()) { para(nd, 0, n); return }
        cuts.sort()
        val origin = base0
        var s = 0
        for (c in cuts + n) {
            if (c > s || (c == s && c < n && sb[c] == OBJ)) {
                var a = s; var b = c
                while (a < b && (sb[a] == '\n' || sb[a] == ' ')) a++
                while (b > a && (sb[b - 1] == '\n' || sb[b - 1] == ' ')) b--
                if (b > a) {
                    val im = if (b - a == 1 && sb[a] == OBJ) images.firstOrNull { it.at == a } else null
                    base0 = origin + a
                    if (im != null) { emit(ImageBlock(nd.box, base0, im.img, nd.align, links.firstOrNull { a >= it.start && a < it.end })); base0 += 1 }
                    else if (!isBlank(a, b) || hasImage(a, b)) para(nd, a, b)
                }
            }
            s = c
        }
        base0 = maxOf(base0, origin + n + 1)
    }

    private fun hasImage(a: Int, b: Int): Boolean { for (im in images) if (im.at in a until b) return true; return false }
    private fun bigImage(r: ImageRef) = if (r.hEm > 0 || r.wEm > 0) r.hEm > 4f || r.wEm > 12f else if (r.wPct > 0.4f) true else r.h > 96 && r.w > 160

    private fun para(nd: Node, a: Int, b: Int) {
        val chars = CharArray(b - a); sb.getChars(a, b, chars, 0)
        var f = runStyle.size - 1
        while (f > 0 && runAt[f] > a) f--
        var l = f
        while (l + 1 < runStyle.size && runAt[l + 1] < b) l++
        val ra = IntArray(l - f + 1) { maxOf(0, runAt[f + it] - a) }
        val rs = Array(l - f + 1) { runStyle[f + it] }
        val lk = if (links.isEmpty()) emptyList() else links.filter { it.end > a && it.start < b }.map { Link(maxOf(0, it.start - a), minOf(b, it.end) - a, it.href, it.note, it.inlineNote) }.sortedBy { it.start }
        val im = if (images.isEmpty()) emptyList() else images.filter { it.at in a until b }.map { if (a == 0) it else InlineImage(it.at - a, it.img) }
        val rb = if (rubies.isEmpty()) emptyList() else rubies.filter { it.start >= a && it.end <= b }.map { if (a == 0) it else Ruby(it.start - a, it.end - a, it.text) }
        emit(ParaBlock(nd.box, base0, chars, ra, rs, nd.align, nd.indent, nd.indentSet, nd.lineHeight, nd.pre == 1, nd.heading, false, lk, im, rb, nd.text.size))
        base0 += (b - a) + 1
    }

    private fun reset() { sb.setLength(0); runStyle.clear(); links.clear(); images.clear(); rubies.clear(); paraNode = null; ws = 0; if (rubyStart >= 0) rubyStart = 0 }

    // ---------- 图片与横线 ----------

    private fun isImage(s: String): Boolean { val l = s.substringBefore('?').lowercase(); return l.endsWith(".jpg") || l.endsWith(".jpeg") || l.endsWith(".png") || l.endsWith(".gif") || l.endsWith(".webp") || l.endsWith(".bmp") || l.endsWith(".svg") }

    private fun image(nd: Node, attrs: Attrs, cls: List<String>) {
        val raw = attrs["src"] ?: attrs.href() ?: attrs["data"] ?: return
        val alt = attrs["alt"]?.trim()?.ifEmpty { null } ?: attrs["title"]?.trim()?.ifEmpty { null }
        val noteClass = cls.any { it.contains("footnote") || it.contains("footer_note") }
        val noteText = attrs["zy-footnote"] ?: attrs["data-wr-footernote"] ?: (if (noteClass) alt else null)
        if (raw.startsWith("data:") || raw.startsWith("http:") || raw.startsWith("https:")) { if (noteText != null) noteMark(nd, noteText); return }
        val path = res.resolve(base, raw)
        val size = res.imageSize(path); val w = (size ushr 32).toInt(); val h = size.toInt()
        if (noteText != null && noteText.length > 1) { noteMark(nd, noteText); return }
        if (w == 0 || h == 0) { if (alt != null && alt.length in 1..40 && !isImage(alt)) { /* 图缺失时保留说明文字 */ appendRaw("[$alt]", nd) }; return }
        var wEm = 0f; var wPct = 0f; var hEm = 0f; var hPct = 0f; var mEm = 0f; var mPct = 0f
        fun len(v: String?): Len? = v?.let { Len.parse(it.trim().lowercase()) }
        fun apply(p: String, l: Len?) {
            if (l == null || l.unit == Len.AUTO) return
            val pct = if (l.unit == Len.PCT) l.v else if (l.unit == Len.VW || l.unit == Len.VH) l.v else 0f
            val em = if (pct > 0) 0f else toEm(l, nd.text.size)
            when (p) { "width" -> { wEm = em; wPct = pct }; "height" -> { hEm = em; hPct = pct }; "max-width" -> { mEm = em; mPct = pct } }
        }
        if (nd.elem.tag == "img") { apply("width", len(attrs["width"])); apply("height", len(attrs["height"])) }
        for (d in decls(nd.elem, attrs)) if (d.prop == "width" || d.prop == "height" || d.prop == "max-width") apply(d.prop, d.len)
        val inSvg = nd.elem.tag == "image"
        val ref = ImageRef(path, w, h, wEm, wPct, hEm, hPct, mEm, mPct, alt, inSvg)
        if (inSvg) { flush() }
        put(OBJ, nd); images.add(InlineImage(sb.length - 1, ref))
        if (nd.display != D.INLINE || inSvg) flush()
    }

    /** 掌阅、微信读书等把注释写在图片属性里,这里换成可点的小标记。 */
    private fun noteMark(nd: Node, text: String) {
        val s = posAfterSpace(nd); val old = nd.text
        nd.text = intern(old.copy(shift = 1, inLink = true)); put('\u6CE8', nd); nd.text = old
        links.add(Link(s, sb.length, "", true, text))
    }

    private fun rule(nd: Node, attrs: Attrs) {
        flush()
        var vis = true; var w = 1f
        var anyStyle = false; var styleNone = 0
        for (d in decls(nd.elem, attrs)) when (d.prop) {
            "border-top-style", "border-bottom-style" -> { anyStyle = true; if (d.value == "none" || d.value == "hidden") styleNone++ }
            "height" -> if (d.len?.v == 0f && d.len.unit != Len.AUTO) styleNone++
            "width" -> d.len?.let { if (it.unit == Len.PCT) w = it.v.coerceIn(0.05f, 1f) }
            "visibility" -> if (d.value == "hidden") vis = false
            "display" -> if (d.value == "none") vis = false
        }
        if (anyStyle && styleNone >= 2) vis = false
        emit(RuleBlock(nd.box ?: stack.last().box, base0, vis, w)); base0 += 2
        if (nd.breakAfter) pendingBreak = true
    }

    // ---------- 样式计算 ----------

    private fun decls(e: Elem, attrs: Attrs): List<Decl> {
        val set = styleSet ?: StyleSet(sheets).also { styleSet = it }
        val m = set.match(e)
        val inline = attrs["style"] ?: return m
        val d = inlineCache.getOrPut(inline) { CssParser.declarations(inline) }
        return if (d.isEmpty()) m else if (m.isEmpty()) d else m + d
    }
    private val inlineCache = HashMap<String, List<Decl>>()

    private fun needsAttrs(a: Attrs): Boolean { for (i in 0 until a.size) { val n = a.nameAt(i); if (n != "class" && n != "id" && n != "style" && n != "src" && n != "href") return true }; return false }
    private val classCache = HashMap<String, List<String>>()
    private fun splitClasses(s: String) = classCache.getOrPut(s) { s.split(' ', '\t', '\n').filter { it.isNotEmpty() } }
    private fun intern(t: TextStyle) = interned.getOrPut(t) { t }

    private fun toEm(l: Len, size: Float): Float = when (l.unit) {
        Len.EM -> l.v * size
        Len.REM -> l.v
        Len.PX -> l.v / 16f
        Len.PCT -> l.v * 25f
        Len.VW, Len.VH -> l.v * 25f
        Len.NUM -> if (l.v == 0f) 0f else l.v / 16f
        else -> 0f
    }

    private fun compute(nd: Node, parent: Node, attrs: Attrs) {
        val tag = nd.elem.tag
        nd.align = parent.align; nd.indent = parent.indent; nd.indentSet = parent.indentSet; nd.lineHeight = parent.lineHeight
        nd.pre = parent.pre; nd.listType = parent.listType; nd.heading = parent.heading; nd.ghost = parent.ghost
        nd.display = when (tag) {
            in INLINE_TAGS -> D.INLINE
            "li" -> D.ITEM
            "table" -> D.TABLE
            "tbody", "thead", "tfoot" -> D.ROWS
            "tr" -> D.ROW
            "td", "th" -> D.CELL
            in BLOCK_TAGS -> D.BLOCK
            else -> D.INLINE
        }
        val p = parent.text
        var size = p.size; var weight = p.weight; var italic = p.italic; var color = p.color; var bg = if (nd.display == D.INLINE) p.bg else 0
        var family = p.family; var mono = p.mono; var ul = p.underline; var st = p.strike; var shift = p.shift; var ls = p.letterSpacing
        var tr = p.transform; var caps = p.smallCaps; var inLink = p.inLink
        var mt = 0f; var mr = 0f; var mb = 0f; var ml = 0f; var mrP = 0f; var mlP = 0f
        var pt = 0f; var pr = 0f; var pb = 0f; var pl = 0f
        val bw = floatArrayOf(-1f, -1f, -1f, -1f); val bs = BooleanArray(4); var bc = 0
        var boxBg = 0; var wPct = 0f; var wEm = 0f; var avoid = false; var quote = false; var list = false
        var float = false

        when (tag) {
            "b", "strong", "th" -> weight = maxOf(700, weight)
            "i", "em", "cite", "dfn", "var", "address" -> italic = true
            "u", "ins" -> ul = true
            "s", "strike", "del" -> st = true
            "sup" -> { shift = 1; size *= 0.7f }
            "sub" -> { shift = 2; size *= 0.7f }
            "small" -> size *= 0.85f
            "big" -> size *= 1.2f
            "code", "tt", "kbd", "samp" -> mono = true
            "pre" -> { mono = true; nd.pre = 1; mt = 1f; mb = 1f }
            "h1", "h2", "h3", "h4", "h5", "h6" -> {
                val l = tag[1] - '0'; nd.heading = l; weight = 700
                size *= floatArrayOf(2f, 1.5f, 1.17f, 1f, 0.9f, 0.85f)[l - 1]
                val m = floatArrayOf(0.67f, 0.83f, 1f, 1.33f, 1.67f, 2.33f)[l - 1] * size; mt = m; mb = m
                nd.indent = 0f; nd.indentSet = true
            }
            "p" -> { mt = size; mb = size }
            "blockquote" -> { mt = size; mb = size; ml = 2.5f; mr = 2.5f; quote = true }
            "figure" -> { mt = size; mb = size; ml = 1f; mr = 1f }
            "ul", "ol", "menu", "dir" -> { if (parent.elem.tag != "li") { mt = size; mb = size }; pl = 2f; list = true; nd.counter = (attrs["start"]?.trim()?.toIntOrNull() ?: 1) - 1
                nd.listType = if (tag == "ol") when (attrs["type"]) { "a" -> "lower-alpha"; "A" -> "upper-alpha"; "i" -> "lower-roman"; "I" -> "upper-roman"; else -> "decimal" } else if (parent.listType == "disc" && stack.any { it.elem.tag == "ul" }) "circle" else "disc" }
            "dl" -> { mt = size; mb = size }
            "dd" -> ml = 2f
            "hr" -> { mt = 0.5f; mb = 0.5f }
            "center", "caption" -> { nd.align = Align.CENTER; nd.indent = 0f }
            "td" -> { nd.indent = 0f; nd.align = Align.START }
            "font" -> { attrs["color"]?.let { Colors.parse(it.lowercase()) }?.let { color = it }; attrs["size"]?.trim()?.let { s -> val k = (if (s.startsWith("+") || s.startsWith("-")) 3 + (s.toIntOrNull() ?: 0) else s.toIntOrNull() ?: 3).coerceIn(1, 7); size = p.size * floatArrayOf(0.63f, 0.82f, 1f, 1.13f, 1.5f, 2f, 3f)[k - 1] } }
            "mark" -> bg = 0xFFFFF3A0.toInt()
            "a" -> if (attrs.href() != null) inLink = true
        }
        if (tag == "th") nd.align = Align.CENTER
        attrs["align"]?.lowercase()?.let { if (tag != "img" && tag != "table") align(it)?.let { a -> nd.align = a } }

        val ds = decls(nd.elem, attrs)
        // 字号先算,其他 em 值都以它为基准
        for (d in ds) if (d.prop == "font-size") {
            val l = d.len
            size = when {
                l == null -> CssParser.SIZES[d.value] ?: if (d.value == "smaller") p.size * 0.85f else if (d.value == "larger") p.size * 1.2f else size
                l.unit == Len.EM -> l.v * p.size
                l.unit == Len.PCT -> l.v * p.size
                l.unit == Len.REM -> l.v
                l.unit == Len.PX -> l.v / 16f
                l.unit == Len.NUM -> if (l.v <= 0f) size else if (l.v < 5) l.v * p.size else l.v / 16f
                else -> size
            }
            if (size <= 0f) size = p.size
        }
        for (d in ds) {
            val l = d.len
            when (d.prop) {
                "font-weight" -> weight = when (d.value) { "bold" -> 700; "normal" -> 400; "bolder" -> minOf(900, p.weight + 300); "lighter" -> maxOf(100, p.weight - 100); else -> d.value.toIntOrNull()?.coerceIn(100, 900) ?: weight }
                "font-style" -> italic = d.value == "italic" || d.value.startsWith("oblique")
                "font-family" -> { family = CssParser.family(d.value); mono = d.value.contains("monospace", true) || d.value.contains("courier", true) || d.value.contains("consolas", true) }
                "font-variant", "font-variant-caps" -> caps = d.value.contains("small-caps")
                "color" -> if (d.value == "transparent") nd.ghost = !showHidden else Colors.parse(d.value)?.let { color = it; nd.ghost = false }
                "background-color" -> {
                    // 整页的底色由配色方案决定;白底就是纸的颜色,也不当成强调框
                    val v = if (d.value == "transparent" || tag == "body" || tag == "html") 0 else Colors.parse(d.value) ?: 0
                    val c = if (v and 0xFCFCFC == 0xFCFCFC) 0 else v
                    if (nd.display == D.INLINE) bg = c else boxBg = c
                }
                "text-align" -> align(d.value)?.let { nd.align = it }
                "text-indent" -> if (l != null) { nd.indent = toEm(l, size); nd.indentSet = true }
                "line-height" -> if (l != null) nd.lineHeight = when (l.unit) { Len.NUM, Len.EM -> l.v; Len.PCT -> l.v; Len.PX -> l.v / 16f / size; Len.REM -> l.v / size; else -> 0f } else if (d.value == "normal") nd.lineHeight = 0f
                "letter-spacing" -> ls = if (l != null && l.unit != Len.PCT) toEm(l, size) / size else 0f
                "text-transform" -> tr = when (d.value) { "uppercase" -> 1; "lowercase" -> 2; "capitalize" -> 3; else -> 0 }
                "text-decoration" -> { if ("none" in d.value) { ul = false; st = false } else { if ("underline" in d.value) ul = true; if ("line-through" in d.value) st = true } }
                "white-space" -> nd.pre = when (d.value) { "pre", "pre-wrap", "break-spaces" -> 1; "pre-line" -> 2; else -> 0 }
                "vertical-align" -> when (d.value) {
                    "super", "text-top" -> { shift = 1 }
                    "sub" -> shift = 2
                    "baseline", "middle", "top", "bottom" -> shift = if (tag == "sup" || tag == "sub") 0 else if (nd.display == D.INLINE) p.shift else 0
                    else -> if (l != null && nd.display == D.INLINE && l.unit != Len.NUM) { val v = toEm(l, size); shift = if (v > 0.15f) 1 else if (v < -0.15f) 2 else shift }
                }
                "list-style-type" -> nd.listType = d.value
                "visibility" -> if (d.value == "hidden" || d.value == "collapse") nd.display = D.NONE
                "display" -> nd.display = display(d.value, nd.display, tag)
                "float" -> float = d.value == "left" || d.value == "right"
                "page-break-before" -> if (d.value == "always" && nd.display != D.INLINE) pendingBreak = pendingBreak || base0 > 0 || sb.isNotEmpty()
                "page-break-after" -> nd.breakAfter = d.value == "always"
                "page-break-inside" -> avoid = d.value == "avoid"
                "width" -> if (l != null && nd.display != D.INLINE) { if (l.unit == Len.PCT) wPct = l.v else if (l.unit != Len.AUTO) wEm = toEm(l, size) }
                "margin-top" -> if (l != null) mt = vlen(l, size)
                "margin-bottom" -> if (l != null) mb = vlen(l, size)
                "margin-left" -> if (l != null) { if (l.unit == Len.PCT) { mlP = l.v; ml = 0f } else { ml = toEm(l, size); mlP = 0f } }
                "margin-right" -> if (l != null) { if (l.unit == Len.PCT) { mrP = l.v; mr = 0f } else { mr = toEm(l, size); mrP = 0f } }
                "padding-top" -> if (l != null) pt = vlen(l, size)
                "padding-bottom" -> if (l != null) pb = vlen(l, size)
                "padding-left" -> if (l != null) pl = if (l.unit == Len.PCT) l.v * 20f else toEm(l, size)
                "padding-right" -> if (l != null) pr = if (l.unit == Len.PCT) l.v * 20f else toEm(l, size)
                else -> if (d.prop.startsWith("border-")) {
                    val side = when { d.prop.startsWith("border-top") -> 0; d.prop.startsWith("border-right") -> 1; d.prop.startsWith("border-bottom") -> 2; else -> 3 }
                    when {
                        d.prop.endsWith("-style") -> bs[side] = d.value != "none" && d.value != "hidden"
                        d.prop.endsWith("-width") -> bw[side] = when (d.value) { "thin" -> 0.06f; "medium" -> 0.15f; "thick" -> 0.3f; else -> l?.let { toEm(it, size) } ?: -1f }
                        d.prop.endsWith("-color") -> Colors.parse(d.value)?.let { bc = it }
                    }
                }
            }
        }
        // sup/sub 常被 CSS 重新指定字号;没有上下标标签而只靠 vertical-align 的,也保证字号缩小
        if (shift != 0 && p.shift == 0 && size > p.size * 0.86f) size = p.size * 0.7f
        if (p.shift != 0 && shift != 0 && (tag == "sup" || tag == "sub" || tag == "small")) size = p.size
        if (float && nd.display == D.BLOCK && tag == "span") nd.display = D.INLINE
        if (float && tag == "span" && size > p.size * 1.6f) size = p.size * 1.6f       // 首字下沉改为适度放大
        size = size.coerceIn(0.3f, 6f)
        nd.text = intern(TextStyle(size, weight, italic, color, bg, family, mono, ul, st, shift, ls.coerceIn(-0.1f, 1f), tr, caps, inLink))

        if (nd.display != D.INLINE) {
            if (tag == "svg") return
            fun b(i: Int) = if (bs[i]) (if (bw[i] < 0) 0.15f else bw[i]) else 0f
            if (wPct >= 1f || wPct <= 0f) wPct = 0f
            val s = BoxStyle(mt, mr, mb, ml, mrP, mlP, pt, pr, pb, pl, b(0), b(1), b(2), b(3), bc, boxBg, wPct, wEm, quote, list, avoid)
            nd.box = if (s == PLAIN) parent.box else Box(parent.box, boxStyles.getOrPut(s) { s })
            if (s != PLAIN && nd.box!!.depth > 24) nd.box = parent.box
        }
    }

    private fun vlen(l: Len, size: Float) = if (l.unit == Len.AUTO) 0f else if (l.unit == Len.PCT) l.v * 20f else toEm(l, size)

    private fun align(v: String): Int? = when (v) { "left" -> Align.LEFT; "right", "end" -> Align.RIGHT; "center", "-webkit-center", "middle" -> Align.CENTER; "justify" -> Align.JUSTIFY; "start", "initial" -> Align.START; else -> null }

    private fun display(v: String, cur: Int, tag: String): Int = when (v) {
        "none" -> D.NONE
        "block", "flex", "grid", "flow-root" -> if (cur == D.INLINE || cur == D.NONE) D.BLOCK else if (tag in TABLE_PARTS) cur else if (cur == D.ITEM) D.BLOCK else cur
        "list-item" -> D.ITEM
        "inline", "inline-block", "inline-flex" -> if (cur == D.BLOCK || cur == D.ITEM) (if (v == "inline") D.INLINE else D.BLOCK) else cur
        "table" -> if (tag == "table") D.TABLE else D.BLOCK
        else -> cur
    }

    private fun marker(type: String, n: Int): String? = when (type) {
        "none" -> null
        "disc" -> "\u2022"
        "circle" -> "\u25E6"
        "square" -> "\u25AA"
        "decimal" -> "$n."
        "decimal-leading-zero" -> (if (n < 10) "0$n" else "$n") + "."
        "lower-alpha", "lower-latin" -> alpha(n) + "."
        "upper-alpha", "upper-latin" -> alpha(n).uppercase() + "."
        "lower-roman" -> roman(n).lowercase() + "."
        "upper-roman" -> roman(n) + "."
        "cjk-ideographic", "simp-chinese-informal", "trad-chinese-informal" -> cn(n) + "\u3001"
        else -> "\u2022"
    }
    private fun alpha(n: Int): String { var k = n; val s = StringBuilder(); while (k > 0) { k--; s.append('a' + k % 26); k /= 26 }; return s.reverse().toString().ifEmpty { "0" } }
    private fun roman(n: Int): String { var k = n; val s = StringBuilder(); val v = intArrayOf(1000, 900, 500, 400, 100, 90, 50, 40, 10, 9, 5, 4, 1); val r = arrayOf("M", "CM", "D", "CD", "C", "XC", "L", "XL", "X", "IX", "V", "IV", "I"); if (n !in 1..3999) return "$n"; for (i in v.indices) while (k >= v[i]) { s.append(r[i]); k -= v[i] }; return s.toString() }
    private fun cn(n: Int): String { val d = "〇一二三四五六七八九"; return when { n in 1..9 -> "${d[n]}"; n == 10 -> "十"; n in 11..19 -> "十${d[n % 10]}"; n in 20..99 -> "${d[n / 10]}十" + (if (n % 10 > 0) "${d[n % 10]}" else ""); else -> "$n" } }

    companion object {
        private val PLAIN = BoxStyle()
        val VOID = setOf("br", "hr", "img", "wbr", "input", "embed", "area", "image")
        val TABLE_PARTS = setOf("table", "tbody", "thead", "tfoot", "tr", "td", "th")
        val INLINE_TAGS = setOf("a", "abbr", "acronym", "b", "bdi", "bdo", "big", "br", "cite", "code", "data", "del", "dfn", "em", "embed", "font", "i", "img", "image", "input", "ins", "kbd", "label", "mark", "object", "q", "rb", "rt", "ruby", "s", "samp", "small", "span", "strike", "strong", "sub", "sup", "svg", "time", "tt", "u", "var", "wbr", "text", "tspan", "g", "math")
        val BLOCK_TAGS = setOf("address", "article", "aside", "blockquote", "body", "center", "dd", "details", "dialog", "dir", "div", "dl", "dt", "fieldset", "figcaption", "figure", "footer", "form", "h1", "h2", "h3", "h4", "h5", "h6", "header", "hgroup", "hr", "legend", "main", "menu", "nav", "ol", "p", "pre", "section", "summary", "ul", "caption")
    }
}
