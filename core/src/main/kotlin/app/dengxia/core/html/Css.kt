package app.dengxia.core.html

/** 一条声明。长度类的值在解析时就转成数字,避免排版时反复解析字符串。 */
class Decl(@JvmField val prop: String, @JvmField val value: String, @JvmField val important: Boolean) {
    @JvmField val len: Len? = Len.parse(value)
}

/** CSS 长度。 */
class Len(@JvmField val v: Float, @JvmField val unit: Int) {
    companion object {
        const val NUM = 0; const val EM = 1; const val REM = 2; const val PCT = 3; const val PX = 4
        const val VW = 5; const val VH = 6; const val AUTO = 7

        fun parse(s: String): Len? {
            if (s.isEmpty()) return null
            if (s == "auto") return Len(0f, AUTO)
            var i = 0
            if (s[0] == '-' || s[0] == '+') i++
            val ds = i
            while (i < s.length && (s[i].isDigit() || s[i] == '.')) i++
            if (i == ds) return null
            val num = s.substring(0, i).toFloatOrNull() ?: return null
            return when (s.substring(i).trim()) {
                "" -> Len(num, NUM)
                "em" -> Len(num, EM)
                "rem" -> Len(num, REM)
                "%" -> Len(num / 100f, PCT)
                "px" -> Len(num, PX)
                "pt" -> Len(num * 4f / 3f, PX)
                "pc" -> Len(num * 16f, PX)
                "in" -> Len(num * 96f, PX)
                "cm" -> Len(num * 37.8f, PX)
                "mm" -> Len(num * 3.78f, PX)
                "ex", "ch" -> Len(num * 0.5f, EM)
                "vw", "vmin" -> Len(num / 100f, VW)
                "vh", "vmax" -> Len(num / 100f, VH)
                else -> null
            }
        }
    }
}

class AttrSel(val name: String, val op: Char, val value: String)

/** 复合选择器,如 p.note#x:first-child。 */
class Compound(
    @JvmField val tag: String?, @JvmField val id: String?, @JvmField val classes: List<String>,
    @JvmField val attrs: List<AttrSel>, @JvmField val firstChild: Boolean, @JvmField val nth: IntArray?,
) {
    val simple get() = attrs.isEmpty() && !firstChild && nth == null

    fun matches(e: Elem): Boolean {
        if (tag != null && tag != e.tag) return false
        if (id != null && id != e.id) return false
        for (c in classes) if (c !in e.classes) return false
        if (firstChild && e.index != 1) return false
        if (nth != null) {
            val a = nth[0]; val b = nth[1]; val d = e.index - b
            if (a == 0) { if (d != 0) return false } else if (d % a != 0 || d / a < 0) return false
        }
        for (s in attrs) {
            val v = e.attr(s.name) ?: return false
            val ok = when (s.op) {
                ' ' -> true
                '=' -> v == s.value
                '~' -> s.value in v.split(' ')
                '|' -> v == s.value || v.startsWith(s.value + "-")
                '^' -> v.startsWith(s.value)
                '$' -> v.endsWith(s.value)
                else -> v.contains(s.value)
            }
            if (!ok) return false
        }
        return true
    }
}

class Rule(@JvmField val parts: List<Compound>, @JvmField val combs: String, @JvmField val decls: List<Decl>, @JvmField val spec: Int, @JvmField val order: Int) {
    val key: Compound get() = parts.last()
    /** 只由一个不带伪类、属性的复合选择器组成,匹配结果可按"标签+类+id"缓存。 */
    val cacheable get() = parts.size == 1 && key.simple

    fun matches(e: Elem): Boolean = key.matches(e) && chain(e, parts.size - 2)

    private fun chain(e: Elem, i: Int): Boolean {
        if (i < 0) return true
        val want = parts[i]
        when (combs[i]) {
            '>' -> { val p = e.parent ?: return false; return want.matches(p) && chain(p, i - 1) }
            '+' -> { val p = e.prev ?: return false; return want.matches(p) && chain(p, i - 1) }
            '~' -> { var p = e.prev; while (p != null) { if (want.matches(p) && chain(p, i - 1)) return true; p = p.prev }; return false }
            else -> { var p = e.parent; while (p != null) { if (want.matches(p) && chain(p, i - 1)) return true; p = p.parent }; return false }
        }
    }
}

/** 匹配选择器所需的元素信息。 */
class Elem(
    @JvmField val tag: String, @JvmField val id: String?, @JvmField val classes: List<String>,
    private val attrs: Attrs?, @JvmField val parent: Elem?, @JvmField val index: Int, @JvmField var prev: Elem?,
) {
    fun attr(n: String): String? = attrs?.get(n)
}

class FontFaceRule(val family: String, val src: String, val weight: Int, val italic: Boolean)

class Stylesheet(val rules: List<CssRule>, val fontFaces: List<FontFaceRule>)

/** 解析出来的规则,尚未赋予全局顺序。 */
class CssRule(val parts: List<Compound>, val combs: String, val decls: List<Decl>, val spec: Int)

/**
 * 容错 CSS 解析器,只保留排版用得到的内容。
 * @param resolve 把样式表里的相对地址转成书内路径
 * @param import 读取 @import 的样式表
 */
class CssParser(
    private val text: String,
    private val resolve: (String) -> String = { it },
    private val import: (String) -> Stylesheet? = { null },
) {
    private val rules = ArrayList<CssRule>()
    private val faces = ArrayList<FontFaceRule>()

    fun parse(): Stylesheet {
        block(strip(text), 0)
        return Stylesheet(rules, faces)
    }

    private fun strip(s: String): String {
        if (!s.contains("/*") && !s.contains("<!--")) return s
        val sb = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            if (s.startsWith("/*", i)) { val e = s.indexOf("*/", i + 2); i = if (e < 0) s.length else e + 2; sb.append(' ') }
            else if (s.startsWith("<!--", i)) i += 4
            else if (s.startsWith("-->", i)) i += 3
            else sb.append(s[i++])
        }
        return sb.toString()
    }

    private fun block(s: String, depth: Int) {
        var i = 0
        while (i < s.length) {
            while (i < s.length && (s[i].isWhitespace() || s[i] == ';' || s[i] == '}')) i++
            if (i >= s.length) return
            if (s[i] == '@') { i = atRule(s, i, depth); continue }
            val open = s.indexOf('{', i)
            if (open < 0) return
            val close = matching(s, open)
            val decls = declarations(s.substring(open + 1, close))
            if (decls.isNotEmpty()) for (sel in splitTop(s.substring(i, open), ',')) selector(sel.trim())?.let {
                rules.add(CssRule(it.first, it.second, decls, specificity(it.first)))
            }
            i = close + 1
        }
    }

    private fun atRule(s: String, at: Int, depth: Int): Int {
        var j = at + 1
        while (j < s.length && (s[j].isLetter() || s[j] == '-')) j++
        val name = s.substring(at + 1, j).lowercase()
        val semi = s.indexOf(';', j); val open = s.indexOf('{', j)
        if (name == "import" || name == "charset" || name == "namespace" || open < 0 || (semi in 0 until open)) {
            if (name == "import") {
                val body = s.substring(j, if (semi < 0) s.length else semi)
                url(body)?.let { u -> import(resolve(u)) }?.let { rules.addAll(it.rules); faces.addAll(it.fontFaces) }
            }
            return if (semi < 0) s.length else semi + 1
        }
        val close = matching(s, open)
        val body = s.substring(open + 1, close)
        when (name) {
            "font-face" -> fontFace(body)
            "media" -> {
                val q = s.substring(j, open).lowercase()
                val skip = q.contains("print") || q.contains("amzn-mobi") || q.contains("max-width") || q.contains("max-device-width") ||
                    q.contains("orientation: portrait") || q.contains("orientation:portrait") || q.contains("prefers-color-scheme")
                if (!skip && depth < 4) block(body, depth + 1)
            }
            "supports", "layer" -> if (depth < 4) block(body, depth + 1)
        }
        return close + 1
    }

    private fun matching(s: String, open: Int): Int {
        var d = 0; var k = open
        while (k < s.length) {
            when (s[k]) {
                '{' -> d++
                '}' -> { d--; if (d == 0) return k }
                '"', '\'' -> { val e = s.indexOf(s[k], k + 1); if (e >= 0) { var q = k + 1; while (q < e && s[q] != '\n') q++; if (q == e) k = e } }
            }
            k++
        }
        return s.length
    }

    private fun fontFace(body: String) {
        val d = declarations(body)
        fun v(p: String) = d.lastOrNull { it.prop == p }?.value
        val fam = v("font-family")?.let { family(it) } ?: return
        val src = v("src") ?: return
        val pick = splitTop(src, ',').mapNotNull { url(it) }.firstOrNull { !it.startsWith("res:") && !it.startsWith("data:") } ?: return
        val w = when (val x = v("font-weight")) { "bold" -> 700; null, "normal" -> 400; else -> x.split(' ')[0].toIntOrNull() ?: 400 }
        faces.add(FontFaceRule(fam, resolve(pick), w, v("font-style").let { it == "italic" || it == "oblique" }))
    }

    private fun selector(s: String): Pair<List<Compound>, String>? {
        if (s.isEmpty()) return null
        val parts = ArrayList<Compound>(2); val combs = StringBuilder()
        var i = 0; var comb = ' '
        while (i < s.length) {
            while (i < s.length && s[i].isWhitespace()) i++
            if (i >= s.length) break
            if (s[i] == '>' || s[i] == '+' || s[i] == '~') { comb = s[i]; i++; continue }
            var tag: String? = null; var id: String? = null
            var classes: MutableList<String>? = null; var attrs: MutableList<AttrSel>? = null
            var first = false; var nth: IntArray? = null
            val start = i
            if (s[i] == '*') i++ else if (isIdent(s[i])) { val b = i; while (i < s.length && isIdent(s[i])) i++; tag = s.substring(b, i).lowercase().substringAfterLast('|') }
            while (i < s.length) {
                val c = s[i]
                if (c == '.' || c == '#') {
                    val b = ++i; while (i < s.length && isIdent(s[i])) i++
                    if (i == b) return null
                    val nm = s.substring(b, i).replace("\\", "")
                    if (c == '.') (classes ?: ArrayList<String>(2).also { classes = it }).add(nm) else id = nm
                } else if (c == '[') {
                    val e = s.indexOf(']', i); if (e < 0) return null
                    (attrs ?: ArrayList<AttrSel>(1).also { attrs = it }).add(attrSel(s.substring(i + 1, e)) ?: return null)
                    i = e + 1
                } else if (c == ':') {
                    val b = i; while (i < s.length && s[i] == ':') i++
                    val nb = i; while (i < s.length && isIdent(s[i])) i++
                    val nm = s.substring(nb, i).lowercase()
                    var arg = ""
                    if (i < s.length && s[i] == '(') { val e = s.indexOf(')', i); if (e < 0) return null; arg = s.substring(i + 1, e).trim().lowercase(); i = e + 1 }
                    if (i - b == 0) return null
                    when (nm) {
                        "first-child" -> first = true
                        "nth-child" -> nth = nth(arg) ?: return null
                        "link", "root" -> {}
                        else -> return null          // 其他伪类、伪元素不支持,整条规则忽略
                    }
                } else break
            }
            if (i == start) return null
            if (parts.isNotEmpty()) combs.append(comb)
            parts.add(Compound(tag, id, classes ?: emptyList(), attrs ?: emptyList(), first, nth))
            comb = ' '
        }
        return if (parts.isEmpty()) null else parts to combs.toString()
    }

    private fun nth(a: String): IntArray? {
        if (a == "odd") return intArrayOf(2, 1)
        if (a == "even") return intArrayOf(2, 0)
        a.toIntOrNull()?.let { return intArrayOf(0, it) }
        val m = Regex("([+-]?\\d*)n\\s*(?:([+-])\\s*(\\d+))?").matchEntire(a) ?: return null
        val k = when (val g = m.groupValues[1]) { "", "+" -> 1; "-" -> -1; else -> g.toIntOrNull() ?: return null }
        val b = (m.groupValues[3].toIntOrNull() ?: 0) * (if (m.groupValues[2] == "-") -1 else 1)
        return intArrayOf(k, b)
    }

    private fun attrSel(s: String): AttrSel? {
        val eq = s.indexOf('=')
        if (eq < 0) return AttrSel(s.trim().lowercase().replace('|', ':'), ' ', "")
        val op = if (eq > 0 && s[eq - 1] in "~|^$*") s[eq - 1] else '='
        val nm = s.substring(0, if (op == '=') eq else eq - 1).trim().lowercase().replace("\\", "").replace('|', ':')
        return if (nm.isEmpty()) null else AttrSel(nm, op, s.substring(eq + 1).trim().trim('"', '\''))
    }

    private fun specificity(p: List<Compound>): Int {
        var a = 0; var b = 0; var c = 0
        for (x in p) { if (x.id != null) a++; b += x.classes.size + x.attrs.size + (if (x.firstChild) 1 else 0) + (if (x.nth != null) 1 else 0); if (x.tag != null) c++ }
        return a * 10000 + b * 100 + c
    }

    companion object {
        private fun isIdent(c: Char) = c.isLetterOrDigit() || c == '-' || c == '_' || c == '\\' || c == '|' || c.code > 0x7F

        fun url(s: String): String? {
            val u = s.indexOf("url(")
            if (u >= 0) { val e = s.indexOf(')', u); return s.substring(u + 4, if (e < 0) s.length else e).trim().trim('"', '\'').ifEmpty { null } }
            val q = s.indexOfFirst { it == '"' || it == '\'' }
            if (q < 0) return null
            val e = s.indexOf(s[q], q + 1)
            return if (e < 0) null else s.substring(q + 1, e)
        }

        /** font-family 的第一个字体名,小写、去引号。 */
        fun family(v: String): String? = v.split(',').firstOrNull()?.trim()?.trim('"', '\'')?.trim()?.lowercase()?.ifEmpty { null }

        fun splitTop(s: String, sep: Char): List<String> {
            if (s.indexOf(sep) < 0) return listOf(s)
            val out = ArrayList<String>(4); var d = 0; var b = 0; var q = '\u0000'
            for (i in s.indices) {
                val c = s[i]
                if (q != '\u0000') { if (c == q) q = '\u0000'; continue }
                when (c) {
                    '"', '\'' -> q = c
                    '(', '[' -> d++
                    ')', ']' -> d--
                    sep -> if (d <= 0) { out.add(s.substring(b, i)); b = i + 1 }
                }
            }
            out.add(s.substring(b))
            return out
        }

        fun declarations(body: String): List<Decl> {
            val out = ArrayList<Decl>(6)
            for (part in splitTop(body, ';')) {
                val c = part.indexOf(':')
                if (c <= 0) continue
                val prop = part.substring(0, c).trim().lowercase()
                var v = part.substring(c + 1).trim()
                var imp = false
                val bang = v.lastIndexOf('!')
                if (bang >= 0 && v.substring(bang + 1).trim().equals("important", true)) { imp = true; v = v.substring(0, bang).trim() }
                if (v.isEmpty() || prop.isEmpty()) continue
                if (prop != "src" && prop != "font-family" && prop != "font") v = v.lowercase()
                expand(prop, v, imp, out)
            }
            return out
        }

        private val SIDES = arrayOf("top", "right", "bottom", "left")

        private fun expand(prop: String, v: String, imp: Boolean, out: MutableList<Decl>) {
            when (prop) {
                "margin", "padding" -> sides(v)?.let { s -> for (k in 0..3) out.add(Decl("$prop-${SIDES[k]}", s[k], imp)) }
                "border-width", "border-style", "border-color" -> sides(v)?.let { s ->
                    val p = prop.substring(7); for (k in 0..3) out.add(Decl("border-${SIDES[k]}-$p", s[k], imp))
                }
                "border" -> for (k in 0..3) border("border-${SIDES[k]}", v, imp, out)
                "border-top", "border-right", "border-bottom", "border-left" -> border(prop, v, imp, out)
                "font" -> font(v, imp, out)
                "background" -> {
                    val tok = splitTop(v.lowercase(), ' ').map { it.trim() }.filter { it.isNotEmpty() }
                    val color = tok.firstOrNull { Colors.parse(it) != null || it == "transparent" || it == "none" }
                    if (color != null) out.add(Decl("background-color", if (color == "none") "transparent" else color, imp))
                }
                "list-style" -> v.split(' ').firstOrNull { it in LIST_TYPES }?.let { out.add(Decl("list-style-type", it, imp)) }
                "text-decoration", "text-decoration-line" -> out.add(Decl("text-decoration", v, imp))
                "break-before", "-webkit-column-break-before" -> out.add(Decl("page-break-before", pageBreak(v), imp))
                "break-after", "-webkit-column-break-after" -> out.add(Decl("page-break-after", pageBreak(v), imp))
                "break-inside", "-webkit-column-break-inside" -> out.add(Decl("page-break-inside", if (v.startsWith("avoid")) "avoid" else "auto", imp))
                "duokan-text-indent" -> out.add(Decl("text-indent", v, imp))
                "margin-inline-start" -> out.add(Decl("margin-left", v, imp))
                "margin-inline-end" -> out.add(Decl("margin-right", v, imp))
                in KNOWN -> out.add(Decl(prop, v, imp))
            }
        }

        private fun pageBreak(v: String) = when (v) { "page", "column", "left", "right", "always", "recto", "verso" -> "always"; "avoid", "avoid-page", "avoid-column" -> "avoid"; else -> "auto" }

        private fun sides(v: String): Array<String>? {
            val t = v.split(' ', '\t', '\n').filter { it.isNotEmpty() }
            return when (t.size) {
                0 -> null
                1 -> arrayOf(t[0], t[0], t[0], t[0])
                2 -> arrayOf(t[0], t[1], t[0], t[1])
                3 -> arrayOf(t[0], t[1], t[2], t[1])
                else -> arrayOf(t[0], t[1], t[2], t[3])
            }
        }

        private fun border(p: String, v: String, imp: Boolean, out: MutableList<Decl>) {
            var w = "medium"; var st = "none"; var col: String? = null
            for (t in splitTop(v, ' ').map { it.trim() }.filter { it.isNotEmpty() }) when {
                t in BORDER_STYLES -> st = t
                t == "thin" || t == "medium" || t == "thick" || Len.parse(t) != null -> w = t
                else -> col = t
            }
            out.add(Decl("$p-width", w, imp)); out.add(Decl("$p-style", st, imp))
            if (col != null) out.add(Decl("$p-color", col, imp))
        }

        private fun font(v: String, imp: Boolean, out: MutableList<Decl>) {
            val tok = splitTop(v, ' ').map { it.trim() }.filter { it.isNotEmpty() }
            for ((i, t0) in tok.withIndex()) {
                val t = t0.lowercase()
                when {
                    t == "italic" || t == "oblique" -> out.add(Decl("font-style", t, imp))
                    t == "bold" || t == "bolder" || t == "lighter" || (t.length == 3 && t.toIntOrNull() != null) -> out.add(Decl("font-weight", t, imp))
                    t == "small-caps" -> out.add(Decl("font-variant", t, imp))
                    Len.parse(t.substringBefore('/')) != null || t.substringBefore('/') in SIZES -> {
                        out.add(Decl("font-size", t.substringBefore('/'), imp))
                        if (t.contains('/')) out.add(Decl("line-height", t.substringAfter('/'), imp))
                        val fam = tok.drop(i + 1).joinToString(" ")
                        if (fam.isNotEmpty()) out.add(Decl("font-family", fam, imp))
                        return
                    }
                }
            }
        }

        val SIZES = mapOf("xx-small" to 0.6f, "x-small" to 0.75f, "small" to 0.89f, "medium" to 1f, "large" to 1.2f, "x-large" to 1.5f, "xx-large" to 2f)
        val BORDER_STYLES = setOf("none", "hidden", "solid", "dashed", "dotted", "double", "groove", "ridge", "inset", "outset")
        val LIST_TYPES = setOf("none", "disc", "circle", "square", "decimal", "decimal-leading-zero", "lower-alpha", "lower-latin", "upper-alpha", "upper-latin", "lower-roman", "upper-roman", "cjk-ideographic", "simp-chinese-informal", "trad-chinese-informal")

        private val KNOWN = setOf(
            "font-family", "font-size", "font-weight", "font-style", "font-variant", "font-variant-caps", "color", "background-color",
            "text-align", "text-indent", "line-height", "letter-spacing", "text-transform", "white-space", "vertical-align",
            "margin-top", "margin-right", "margin-bottom", "margin-left", "padding-top", "padding-right", "padding-bottom", "padding-left",
            "border-top-width", "border-right-width", "border-bottom-width", "border-left-width",
            "border-top-style", "border-right-style", "border-bottom-style", "border-left-style",
            "border-top-color", "border-right-color", "border-bottom-color", "border-left-color",
            "display", "float", "width", "height", "max-width", "max-height", "min-width", "list-style-type", "visibility", "src",
            "page-break-before", "page-break-after", "page-break-inside", "writing-mode", "-epub-writing-mode", "-webkit-writing-mode",
        )
    }
}

/** 颜色解析,返回 ARGB;解析不了返回 null。 */
object Colors {
    private val named = mapOf(
        "black" to 0x000000, "white" to 0xFFFFFF, "red" to 0xFF0000, "green" to 0x008000, "blue" to 0x0000FF, "gray" to 0x808080, "grey" to 0x808080,
        "silver" to 0xC0C0C0, "maroon" to 0x800000, "purple" to 0x800080, "fuchsia" to 0xFF00FF, "magenta" to 0xFF00FF, "lime" to 0x00FF00,
        "olive" to 0x808000, "yellow" to 0xFFFF00, "navy" to 0x000080, "teal" to 0x008080, "aqua" to 0x00FFFF, "cyan" to 0x00FFFF, "orange" to 0xFFA500,
        "brown" to 0xA52A2A, "darkblue" to 0x00008B, "darkgreen" to 0x006400, "darkred" to 0x8B0000, "darkgray" to 0xA9A9A9, "darkgrey" to 0xA9A9A9,
        "dimgray" to 0x696969, "dimgrey" to 0x696969, "lightgray" to 0xD3D3D3, "lightgrey" to 0xD3D3D3, "gold" to 0xFFD700, "indigo" to 0x4B0082,
        "crimson" to 0xDC143C, "steelblue" to 0x4682B4, "royalblue" to 0x4169E1, "saddlebrown" to 0x8B4513, "sienna" to 0xA0522D, "chocolate" to 0xD2691E,
        "firebrick" to 0xB22222, "tomato" to 0xFF6347, "coral" to 0xFF7F50, "pink" to 0xFFC0CB, "beige" to 0xF5F5DC, "ivory" to 0xFFFFF0, "whitesmoke" to 0xF5F5F5,
        "darkslategray" to 0x2F4F4F, "slategray" to 0x708090, "midnightblue" to 0x191970, "darkorange" to 0xFF8C00, "seagreen" to 0x2E8B57, "skyblue" to 0x87CEEB,
        "lightblue" to 0xADD8E6, "lightyellow" to 0xFFFFE0, "khaki" to 0xF0E68C, "violet" to 0xEE82EE, "gainsboro" to 0xDCDCDC,
    )

    fun parse(s0: String): Int? {
        val s = s0.trim()
        if (s.isEmpty()) return null
        if (s[0] == '#') {
            val h = s.substring(1)
            val v = h.toLongOrNull(16) ?: return null
            return when (h.length) {
                3 -> { val r = (v shr 8 and 15).toInt(); val g = (v shr 4 and 15).toInt(); val b = (v and 15).toInt(); argb(r * 17, g * 17, b * 17) }
                6 -> 0xFF000000.toInt() or v.toInt()
                8 -> ((v and 0xFF) shl 24 or (v shr 8)).toInt()
                else -> null
            }
        }
        if (s.startsWith("rgb")) {
            val p = s.substringAfter('(', "").substringBefore(')').split(',', ' ', '/').filter { it.isNotBlank() }
            if (p.size < 3) return null
            fun c(x: String): Int? = if (x.endsWith("%")) x.dropLast(1).toFloatOrNull()?.let { (it * 2.55f).toInt() } else x.toFloatOrNull()?.toInt()
            val r = c(p[0]) ?: return null; val g = c(p[1]) ?: return null; val b = c(p[2]) ?: return null
            val a = if (p.size > 3) ((p[3].removeSuffix("%").toFloatOrNull() ?: 1f) * (if (p[3].endsWith("%")) 2.55f else 255f)).toInt().coerceIn(0, 255) else 255
            return (a shl 24) or (argb(r.coerceIn(0, 255), g.coerceIn(0, 255), b.coerceIn(0, 255)) and 0xFFFFFF)
        }
        return named[s]?.let { 0xFF000000.toInt() or it }
    }

    private fun argb(r: Int, g: Int, b: Int) = 0xFF000000.toInt() or (r shl 16) or (g shl 8) or b
}

/** 一个章节用到的全部样式规则,按最右侧选择器建索引。 */
class StyleSet(sheets: List<Stylesheet>) {
    private val byId = HashMap<String, MutableList<Rule>>()
    private val byClass = HashMap<String, MutableList<Rule>>()
    private val byTag = HashMap<String, MutableList<Rule>>()
    private val any = ArrayList<Rule>()
    private val cache = HashMap<String, List<Decl>>()

    init {
        var order = 0
        for (s in sheets) for (r in s.rules) {
            val rule = Rule(r.parts, r.combs, r.decls, r.spec, order++)
            val k = rule.key
            when {
                k.id != null -> byId.getOrPut(k.id) { ArrayList(1) }.add(rule)
                k.classes.isNotEmpty() -> byClass.getOrPut(k.classes[0]) { ArrayList(2) }.add(rule)
                k.tag != null -> byTag.getOrPut(k.tag) { ArrayList(2) }.add(rule)
                else -> any.add(rule)
            }
        }
    }

    /** 依层叠顺序返回命中的声明(后面的覆盖前面的)。 */
    fun match(e: Elem): List<Decl> {
        val key = if (e.id == null && e.classes.isEmpty()) e.tag else e.tag + "." + e.classes.joinToString(".") + (if (e.id != null && byId.containsKey(e.id)) "#" + e.id else "")
        cache[key]?.let { return it }
        var cacheable = true
        val hit = ArrayList<Rule>(6)
        fun scan(l: List<Rule>?) { if (l != null) for (r in l) { if (!r.cacheable) { if (!mayMatch(r.key, e)) continue; cacheable = false }; if (r.matches(e)) hit.add(r) } }
        scan(any); scan(byTag[e.tag]); for (c in e.classes) scan(byClass[c]); if (e.id != null) scan(byId[e.id])
        val out: List<Decl> = if (hit.isEmpty()) emptyList() else {
            hit.sortWith { a, b -> if (a.spec != b.spec) a.spec.compareTo(b.spec) else a.order.compareTo(b.order) }
            val l = ArrayList<Decl>(hit.size * 4); var imp = false
            for (r in hit) for (d in r.decls) if (d.important) imp = true else l.add(d)
            if (imp) for (r in hit) for (d in r.decls) if (d.important) l.add(d)
            l
        }
        if (cacheable && cache.size < 4000) cache[key] = out
        return out
    }

    /** 最右侧的标签、类、id 都对不上时,不管上下文如何都不会命中,不影响缓存。 */
    private fun mayMatch(k: Compound, e: Elem): Boolean {
        if (k.tag != null && k.tag != e.tag) return false
        if (k.id != null && k.id != e.id) return false
        for (c in k.classes) if (c !in e.classes) return false
        return true
    }
}
