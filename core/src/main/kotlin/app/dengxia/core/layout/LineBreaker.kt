package app.dengxia.core.layout

import app.dengxia.core.html.*

/**
 * 段落断行。中文按避头尾规则逐行填满,并做标点挤压、行尾标点悬挂、中西文自动间距;
 * 西文段落用整段最优断行(Knuth–Plass 的简化版)加断词,避免两端对齐时出现大空档。
 * 内部缓冲区会复用,一个实例只能在一个线程里用。
 */
class LineBreaker(private val cfg: LayoutConfig, private val metrics: BookMetrics, private val m: TextMeasurer, private val fonts: FontResolver) {
    private var cap = 0
    private var adv = FloatArray(0)          // 每个字的宽度
    private var gap = FloatArray(0)          // 与前一个字之间的中西文间距
    private var openCut = FloatArray(0)      // 前引号、前括号左侧可裁掉的空白
    private var closeCut = FloatArray(0)     // 句读、后括号右侧可裁掉的空白
    private var cutL = BooleanArray(0)       // 行内就要裁(标点相邻)
    private var cutR = BooleanArray(0)
    private var brk = BooleanArray(0)        // 能否在该字之前换行
    private var pre = FloatArray(0)          // 宽度前缀和
    private var spc = IntArray(0)            // 空格数前缀和
    private var wide = IntArray(0)           // 可拉伸字距数前缀和

    // 断行结果
    var count = 0; private set
    var ls = IntArray(64); private set
    var le = IntArray(64); private set
    var flag = ByteArray(64); private set    // 1 需补连字符 2 段内强制换行或末行

    private lateinit var p: ParaBlock
    private lateinit var t: CharArray
    private lateinit var scr: ByteArray
    private var n = 0
    private var scale = 1f
    private var latinDominant = false
    var em = 0f; private set
    /** 本段是否允许断词。表格单元格、整段都是链接的目录条目不断词。 */
    var hyphenate = true
    val latin get() = latinDominant

    private fun ensure(k: Int) {
        if (k <= cap) return
        cap = maxOf(k, cap * 2, 512)
        adv = FloatArray(cap); gap = FloatArray(cap); openCut = FloatArray(cap); closeCut = FloatArray(cap)
        cutL = BooleanArray(cap); cutR = BooleanArray(cap); brk = BooleanArray(cap); pre = FloatArray(cap); spc = IntArray(cap); wide = IntArray(cap)
    }

    private fun add(s: Int, e: Int, f: Int) {
        if (count == ls.size) { ls = ls.copyOf(count * 2); le = le.copyOf(count * 2); flag = flag.copyOf(count * 2) }
        ls[count] = s; le[count] = e; flag[count] = f.toByte(); count++
    }

    // ---------- 准备 ----------

    /** 测量并标注整段。[imgW] 给出行内图片的宽度。 */
    fun prepare(para: ParaBlock, scale: Float, imgW: (InlineImage) -> Float) {
        p = para; t = para.text; n = t.size; this.scale = scale
        ensure(n + 2)
        scr = para.script ?: scripts(para).also { para.script = it }
        val head = para.heading > 0
        for (k in para.runStyle.indices) {
            val e = if (k + 1 < para.runAt.size) para.runAt[k + 1] else n
            val st = para.runStyle[k]
            var i = para.runAt[k]
            while (i < e) {
                var j = i + 1
                while (j < e && scr[j] == scr[i]) j++
                val f = fonts.font(st, scr[i].toInt() == 0, head, scale)
                m.measure(t, i, j, f, adv, i)
                if (st.letterSpacing != 0f && cfg.publisher) for (q in i until j) adv[q] += st.letterSpacing * f.size
                i = j
            }
        }
        for (im in para.images) adv[im.at] = imgW(im)
        em = fonts.size(mainStyle(para), head) * scale

        var cjk = 0; var lat = 0; var nb = 0; var sp = 0
        for (i in 0 until n) { val c = t[i]; if (c == ' ') sp++ else if (c == '\u00A0') nb++ else if (isWide(c)) cjk++ else if (c.isLetterOrDigit()) lat++ }
        latinDominant = cjk * 4 < lat
        val nbBreak = nb > 6 && nb > sp

        pre[0] = 0f; spc[0] = 0; wide[0] = 0
        var run = 0
        for (i in 0 until n) {
            val c = t[i]
            while (run + 1 < para.runAt.size && para.runAt[run + 1] <= i) run++
            openCut[i] = 0f; closeCut[i] = 0f; gap[i] = 0f; cutL[i] = false; cutR[i] = false
            if (c == '\n' || c == '\u200B' || c == '\u00AD') adv[i] = 0f
            if (scr[i].toInt() == 0) {
                if (isOpener(c)) {
                    val f = fonts.font(para.runStyle[run], true, head, scale)
                    if (adv[i] > f.size * 0.9f) openCut[i] = (m.leftBlank(c, f) - f.size * 0.04f).coerceIn(0f, f.size * 0.5f)
                } else if (isCloser(c)) {
                    val f = fonts.font(para.runStyle[run], true, head, scale)
                    if (adv[i] > f.size * 0.9f) closeCut[i] = (m.rightBlank(c, f) - f.size * 0.04f).coerceIn(0f, f.size * 0.5f)
                }
            }
            if (i > 0) {
                val a = t[i - 1]
                brk[i] = canBreak(i, nbBreak)
                if (closeCut[i - 1] > 0f && (closeCut[i] > 0f || openCut[i] > 0f || c == '\u3000')) cutR[i - 1] = true
                if (openCut[i] > 0f && openCut[i - 1] > 0f) cutL[i] = true
                // 汉字与西文字母、数字之间留四分之一弱的间距
                if ((isHan(a) && isLatinAlnum(c)) || (isLatinAlnum(a) && isHan(c))) {
                    val sa = para.styleAt(i - 1); val sb = para.runStyle[run]
                    if (sa.shift == 0 && sb.shift == 0 && !sb.mono) gap[i] = em * 0.18f
                } else if (i > 1 && isHan(c) && (a == ',' || a == ';' || a == ':' || a == '!' || a == '?') && isWide(t[i - 2])) gap[i] = em * 0.22f     // 中文里误用的半角标点
            } else brk[0] = false
        }
        for (i in 0 until n) {
            pre[i + 1] = pre[i] + gap[i] + adv[i] - (if (cutL[i]) openCut[i] else 0f) - (if (cutR[i]) closeCut[i] else 0f)
            spc[i + 1] = spc[i] + (if (t[i] == ' ') 1 else 0)
            wide[i + 1] = wide[i] + (if (i > 0 && stretchy(i)) 1 else 0)
        }
    }

    private fun mainStyle(p: ParaBlock): TextStyle {
        if (p.runStyle.size == 1) return p.runStyle[0]
        val ms = p.mainSize
        for (s in p.runStyle) if (s.size == ms && s.shift == 0) return s
        return p.runStyle[0]
    }

    private fun lead(i: Int) = if (cutL[i]) 0f else openCut[i]
    private fun tail(i: Int) = if (cutR[i]) 0f else closeCut[i]

    /** [s, e) 排成一行时的自然宽度(行首行尾标点已裁)。 */
    private fun width(s: Int, e: Int): Float = if (e <= s) 0f else pre[e] - pre[s] - gap[s] - lead(s) - tail(e - 1)

    /** 只求整段的最宽行和最长不可断片段,供表格定列宽。 */
    fun extents(from: Int): FloatArray {
        var mx = 0f; var mn = 0f; var s = from; var seg = from
        for (i in from..n) {
            if (i == n || t[i] == '\n') { mx = maxOf(mx, width(s, i)); s = i + 1 }
            if (i == n || (i > from && brk[i]) || t[i] == ' ' || t[i] == '\n') { if (i > seg) mn = maxOf(mn, width(seg, i)); seg = if (i < n && (t[i] == ' ' || t[i] == '\n')) i + 1 else i }
        }
        return floatArrayOf(mn, mx)
    }

    // ---------- 断行 ----------

    fun breakLines(from: Int, w: Float, firstIndent: Float) {
        count = 0
        if (!p.pre && n - from <= 160 && (p.heading > 0 || p.align == Align.CENTER) && title(from, w)) return
        count = 0
        if (latinDominant && !p.pre && n - from > 12 && optimal(from, w, firstIndent)) return
        count = 0
        greedy(from, w, firstIndent)
    }

    /** 标题:行数最少的前提下,优先在空格、冒号、破折号处换行,各行长短尽量接近。 */
    private fun title(from: Int, w: Float): Boolean {
        var a = from
        while (a < n) {
            var b = a; while (b < n && t[b] != '\n') b++
            if (!titleSegment(a, b, w)) return false
            a = b + 1
        }
        return count > 0
    }

    private fun titleSegment(a0: Int, b0: Int, w: Float): Boolean {
        var a = a0; while (a < b0 && isGap(t[a])) a++
        var b = b0; while (b > a && isGap(t[b - 1])) b--
        if (a >= b) { add(a0, b0, 2); return true }
        if (width(a, b) <= w + 0.5f) { add(a, b, 2); return true }
        var k = 0
        cand(k++, a, 0)
        for (i in a + 1 until b) if (brk[i] && !isGap(t[i])) cand(k++, i, 0)
        cand(k++, b, 2)
        cost[0] = 0.0
        for (x in 1 until k) {
            cost[x] = Double.MAX_VALUE; prev[x] = -1
            var e = cp[x]; while (e > a && isGap(t[e - 1])) e--
            for (y in x - 1 downTo 0) {
                if (cost[y] == Double.MAX_VALUE) continue
                val s = cp[y]; if (s >= e) continue
                val wd = width(s, e)
                if (wd > w + 0.5f) break
                val r = ((w - wd) / w).toDouble()
                var d = 3.0 + r * r                          // 先保证行数最少
                if (x < k - 1) { val c = t[cp[x] - 1]; d += if (isGap(c)) 0.0 else if (c in "\uFF1A:\u2014\uFF0C\u3001\uFF1B\u3002\uFF01\uFF1F\u300B\uFF09") 0.12 else if (latinDominant) 0.1 else 0.5 }
                if (e - s < 3) d += 0.8
                if (cost[y] + d < cost[x]) { cost[x] = cost[y] + d; prev[x] = y }
            }
        }
        if (prev[k - 1] < 0) return false
        var c = 0; var x = k - 1
        while (x > 0) { c++; x = prev[x] }
        val base = count; for (q in 0 until c) add(0, 0, 0)
        x = k - 1; var q = base + c - 1
        while (x > 0) { val y = prev[x]; ls[q] = cp[y]; le[q] = cp[x]; flag[q] = 2; q--; x = y }
        return true
    }

    private fun isGap(c: Char) = c == ' ' || c == '\u3000' || c == '\u00A0'

    private fun greedy(from: Int, w: Float, ind: Float) {
        var s = from
        while (s < n) {
            while (s < n && t[s] == ' ') s++
            if (s >= n) break
            val avail = (if (count == 0) w - ind else w) + 0.5f
            val base = pre[s] + gap[s] + lead(s)
            var last = -1; var i = s; var end: Int; var f = 0
            while (true) {
                if (i >= n) { end = n; f = 2; break }
                val c = t[i]
                if (c == '\n') { end = i; f = 2; break }
                if (i > s && brk[i]) last = i
                if (c != ' ' && pre[i + 1] - base - tail(i) > avail) {
                    // 句读差一点放不下时悬挂到版心外,免得把前一个字带到下一行
                    if (i > s && closeCut[i] > 0f && pre[i] - base - tail(i - 1) <= avail && pre[i + 1] - base - tail(i) - avail < minOf(em, cfg.fontSize) * 0.62f && (i + 1 >= n || t[i + 1] == '\n' || brk[i + 1])) {
                        end = i + 1; if (end >= n || t[end] == '\n') f = 2; break
                    }
                    val h = hyphen(s, i, last, base, avail)
                    if (h > 0) { end = h; f = 1; break }
                    if (last > s) { end = last; break }
                    end = maxOf(i, s + 1)
                    while (end < n && (t[end].isLowSurrogate() || isCombining(t[end]))) end++
                    break
                }
                i++
            }
            add(s, end, f)
            s = end
            if (s < n && t[s] == '\n') s++
        }
        if (count == 0) add(from, n, 2)
    }

    private fun hyphenWidth(i: Int): Float { one[0] = '-'; m.measure(one, 0, 1, fonts.font(p.styleAt(i), false, p.heading > 0, scale), oneW, 0); return oneW[0] }
    private val one = CharArray(1); private val oneW = FloatArray(1)

    private fun hyphen(s: Int, i: Int, last: Int, base: Float, avail: Float): Int {
        if (!hyphenate || !cfg.hyphenate || p.heading > 0 || !isLetter(t[i])) return 0
        var ws = i; while (ws > s && isLetter(t[ws - 1])) ws--
        var we = i; while (we < n && isLetter(t[we])) we++
        if (we - ws < 7) return 0                  // 中文里夹的短单词不拆
        if (last > s && avail - (pre[last] - base) < em * 1.1f) return 0
        val pts = Hyphenator.points(String(t, ws, we - ws))
        val hw = hyphenWidth(ws)
        for (k in pts.indices.reversed()) if (pts[k] >= 3 && we - ws - pts[k] >= 3 && ws + pts[k] <= i && pre[ws + pts[k]] - base + hw <= avail) return ws + pts[k]
        return 0
    }

    // 最优断行的候选点
    private var cp = IntArray(256); private var ct = ByteArray(256); private var cost = DoubleArray(256); private var prev = IntArray(256)
    private fun cand(k: Int, pos: Int, type: Int) {
        if (k >= cp.size) { val z = cp.size * 2; cp = cp.copyOf(z); ct = ct.copyOf(z); cost = cost.copyOf(z); prev = prev.copyOf(z) }
        cp[k] = pos; ct[k] = type.toByte()
    }

    private fun optimal(from: Int, w: Float, ind: Float): Boolean {
        var a = from
        while (a < n) {
            var b = a; while (b < n && t[b] != '\n') b++
            if (!segment(a, b, w, if (a == from) ind else 0f)) return false
            a = b + 1
        }
        return count > 0
    }

    private fun segment(a0: Int, b0: Int, w: Float, ind: Float): Boolean {
        var a = a0; while (a < b0 && t[a] == ' ') a++
        if (a >= b0) { add(a0, a0, 2); return true }
        var b = b0; while (b > a && t[b - 1] == ' ') b--
        var k = 0
        cand(k++, a, 0)
        val hy = hyphenate && cfg.hyphenate && p.heading == 0
        var i = a
        while (i < b) {
            if (i > a && brk[i]) cand(k++, i, 0)
            if (hy && isLetter(t[i]) && (i == a || !isLetter(t[i - 1]))) {
                var e = i; while (e < b && isLetter(t[e])) e++
                if (e - i >= 6) for (pt in Hyphenator.points(String(t, i, e - i))) cand(k++, i + pt, 1)
                i = e
            } else i++
        }
        cand(k++, b, 2)
        val sw = maxOf(em * 0.18f, spaceWidth())
        val hw = hyphenWidth(a)
        cost[0] = 0.0
        for (x in 1 until k) {
            cost[x] = Double.MAX_VALUE; prev[x] = -1
            var e = cp[x]; while (e > a && t[e - 1] == ' ') e--
            val ty = ct[x].toInt()
            for (y in x - 1 downTo 0) {
                if (cost[y] == Double.MAX_VALUE) continue
                var s = cp[y]; while (s < e && t[s] == ' ') s++
                if (s >= e) continue
                val nat = width(s, e) + (if (ty == 1) hw else 0f)
                val av = if (y == 0) w - ind else w
                val slack = av - nat
                val ns = spc[e] - spc[s]
                val shrink = ns * sw * 0.22f
                if (slack < -shrink - 0.5f) break
                val stretch = ns * sw * 0.7f + (wide[e] - wide[s + 1]) * em * 0.06f + em * 0.02f
                val r = if (slack >= 0) (if (ty == 2) 0f else slack / stretch) else -slack / maxOf(shrink, 0.1f)
                val bad = minOf(100.0 * r * r * r, 1e7)
                var d = (10 + bad + (if (ty == 1) 55 else 0)).let { it * it }
                if (ty == 1 && ct[y].toInt() == 1) d += 12000.0
                if (ty == 2 && y > 0 && nat < w * 0.1f) d += 4000.0
                val cst = cost[y] + d
                if (cst < cost[x]) { cost[x] = cst; prev[x] = y }
            }
        }
        if (prev[k - 1] < 0) return false
        // 回溯
        var c = 0; var x = k - 1
        while (x > 0) { c++; x = prev[x] }
        val base = count; for (q in 0 until c) add(0, 0, 0)
        x = k - 1; var q = base + c - 1
        while (x > 0) {
            val y = prev[x]
            var s = cp[y]; while (s < b && t[s] == ' ') s++
            ls[q] = s; le[q] = cp[x]; flag[q] = ct[x]
            q--; x = y
        }
        return true
    }

    private fun spaceWidth(): Float { for (i in 0 until n) if (t[i] == ' ' && adv[i] > 0f) return adv[i]; return em * 0.22f }

    // ---------- 行内定位 ----------

    private var ca = IntArray(256); private var cx = FloatArray(256); private var cn = 0
    private fun chunk(at: Int, x: Float) { if (cn == ca.size) { ca = ca.copyOf(cn * 2); cx = cx.copyOf(cn * 2) }; ca[cn] = at; cx[cn] = x; cn++ }
    var right = 0f; private set
    val chunkAt: IntArray get() = ca.copyOf(cn)
    val chunkX: FloatArray get() = cx.copyOf(cn)

    /** 计算第 [k] 行每个绘制片段的位置。[x0] 为行首,[avail] 为可用宽度。 */
    fun place(k: Int, x0: Float, avail: Float, align: Int, justify: Boolean): Float {
        val s = ls[k]; var b = le[k]; val f = flag[k].toInt()
        while (b > s && (t[b - 1] == ' ' || t[b - 1] == '\u3000' && b < n)) b--
        cn = 0
        if (b <= s) { right = x0; return x0 }
        val hw = if (f == 1) hyphenWidth(b - 1) else 0f
        var slack = avail - width(s, b) - hw
        // 悬挂的标点不参与对齐
        var body = b
        if (slack < -0.5f && closeCut[b - 1] > 0f && b - 1 > s) { body = b - 1; slack = avail - width(s, body) }
        var exS = 0f; var exG = 0f
        var x = x0
        if (justify && f != 2) {
            val ns = spc[body] - spc[s]; val ng = wide[body] - wide[s + 1]
            if (slack != 0f && ns + ng > 0) {
                val wg = if (latinDominant) 0.2f else 1f; val wsp = if (latinDominant) 1f else 1.6f
                val per = slack / (ns * wsp + ng * wg)
                exS = per * wsp; exG = if (ng > 0) per * wg else 0f
                if (slack > 0) {
                    if (ng == 0 && exS > em * 1.9f) exS = 0f
                    // 行内有很长的西文词时,宁可右边不齐也不要把字拉得太散
                    if (exG > em * 0.26f && !latinDominant) { exG = em * 0.04f; exS = minOf(exS, em * 0.2f) }
                } else { exS = maxOf(exS, -spaceWidth() * 0.4f); exG = maxOf(exG, -em * 0.04f) }
            }
        } else when (align) {
            Align.CENTER -> x += slack / 2
            Align.RIGHT -> x += slack
        }
        val first = x
        var fresh = true; var run = p.runIndex(s); var curRun = -1; var curScr = -1; var obj = false
        for (i in s until b) {
            val c = t[i]
            while (run + 1 < p.runAt.size && p.runAt[run + 1] <= i) run++
            if (i > s) {
                if (c.isLowSurrogate() || isCombining(c)) { x += adv[i]; continue }
                if (gap[i] != 0f) { x += gap[i]; fresh = true }
                if (exG != 0f && i < body && stretchy(i)) { x += exG; fresh = true }
            }
            if (c == ' ') { x += adv[i] + exS; if (exS != 0f || fresh) fresh = true; continue }
            if (c == '\u00A0') { x += adv[i]; fresh = true; continue }
            val lc = if (cutL[i] || i == s) openCut[i] else 0f
            val rc = if (cutR[i] || i == b - 1) closeCut[i] else 0f
            if (fresh || run != curRun || scr[i].toInt() != curScr || c == OBJ || obj || lc > 0f) { chunk(i, x - lc); curRun = run; curScr = scr[i].toInt() }
            fresh = rc > 0f; obj = c == OBJ
            x += adv[i] - lc - rc
        }
        right = x + hw
        return first
    }

    // ---------- 规则 ----------

    private fun dotRun(i: Int): Int {
        var k = 1; var a = i; while (a + 2 < n && t[a + 1] == ' ' && t[a + 2] == '.') { a += 2; k++ }
        a = i; while (a - 2 >= 0 && t[a - 1] == ' ' && t[a - 2] == '.') { a -= 2; k++ }
        return k
    }

    private fun stretchy(i: Int): Boolean {
        val a = t[i - 1]; val b = t[i]
        if (a == ' ' || b == ' ' || b.isLowSurrogate() || isCombining(b)) return false
        if ((a == '\u2014' && b == '\u2014') || (a == '\u2026' && b == '\u2026')) return false
        return isWide(a) && scr[i - 1].toInt() == 0 || isWide(b) && scr[i].toInt() == 0
    }

    private fun canBreak(i: Int, nbBreak: Boolean): Boolean {
        val a = t[i - 1]; val b = t[i]
        if (b == ' ' || b == '\n') return false
        if (a == '\n' || a == '\u200B' || a == '\u00AD') return true
        if (b.isLowSurrogate() || isCombining(b) || b == '\u200D' || a == '\u200D') return false
        if (a == '\u00A0') return nbBreak && !noStart(b)
        if (b == '\u00A0' || a == '\u2060' || b == '\u2060') return false
        if (b == '.' && a == ' ') return dotRun(i) > 5               // 「. . . . . .」式的长点线可以断,普通省略号不拆开
        if (noStart(b)) return false
        if (a == ' ') return true
        if (noEnd(a)) return false
        if (a == '\u2014' && b == '\u2014') return false
        if (isWide(a) || isWide(b) || scr[i - 1].toInt() == 0 || scr[i].toInt() == 0) return true
        if ((a == '-' || a == '\u2010' || a == '\u2013' || a == '\u2014') && i >= 2 && t[i - 2].isLetterOrDigit() && b.isLetterOrDigit()) return true
        if (a == '/' && i >= 2 && t[i - 2].isLetter() && b.isLetter()) return true
        return false
    }

    companion object {
        private const val NO_START = ")]},.:;!?%\u2030\u00B0\u2032\u2033\u2103\u201D\u2019\u2026\u3001\u3002\uFF0C\uFF0E\uFF1A\uFF1B\uFF01\uFF1F\u300D\u300F\uFF09\u300B\u3009\u3011\u3015\u3017\uFF3D\uFF5D\u00B7\u30FB\u30FC\u3005\u303B\uFF5E\u301C\uFF05\uFE5A\u301E\u301F\u00BB" +
            "\u3041\u3043\u3045\u3047\u3049\u3063\u3083\u3085\u3087\u308E\u309B\u309C\u30A1\u30A3\u30A5\u30A7\u30A9\u30C3\u30E3\u30E5\u30E7\u30EE\u30F5\u30F6"
        private const val NO_END = "([{\u201C\u2018\u300C\u300E\uFF08\u300A\u3008\u3010\u3014\u3016\uFF3B\uFF5B\uFFE5\uFF04$\u00A5\u00A3\u20AC\u301D\u00AB"
        private const val OPENERS = "\u201C\u2018\u300C\u300E\uFF08\u300A\u3008\u3010\u3014\u3016\uFF3B\uFF5B\u301D"
        private const val CLOSERS = "\u201D\u2019\u3001\u3002\uFF0C\uFF0E\uFF1A\uFF1B\uFF01\uFF1F\u300D\u300F\uFF09\u300B\u3009\u3011\u3015\u3017\uFF3D\uFF5D\u301E\u301F"
        private fun bits(s: String) = BooleanArray(65536).also { for (c in s) it[c.code] = true }
        private val noStartT = bits(NO_START); private val noEndT = bits(NO_END); private val openT = bits(OPENERS); private val closeT = bits(CLOSERS)
        fun noStart(c: Char) = noStartT[c.code]
        fun noEnd(c: Char) = noEndT[c.code]
        fun isOpener(c: Char) = openT[c.code]
        fun isCloser(c: Char) = closeT[c.code]
        fun isWide(c: Char) = c == OBJ || c.code >= 0x2E80 && (Cjk.isCjk(c) || Cjk.isCjkPunct(c))
        fun isHan(c: Char) = c.code in 0x3040..0x9FFF && Cjk.isCjk(c) || c.code in 0xF900..0xFAFF || c.isSurrogate()
        fun isLetter(c: Char) = c in 'a'..'z' || c in 'A'..'Z'
        fun isLatinAlnum(c: Char) = c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c.code in 0xC0..0x24F || c.code in 0x370..0x52F
        fun isCombining(c: Char) = c.code in 0x300..0x36F || c.code in 0xFE00..0xFE0F || c.code in 0x20D0..0x20FF || c == '\u3099' || c == '\u309A'

        /** 判断每个字属于中文还是西文语境:0 中文,1 西文。决定用哪款字体以及弯引号占一格还是半格。 */
        fun scripts(p: ParaBlock): ByteArray {
            val t = p.text; val n = t.size; val s = ByteArray(n)
            var cjk = 0; var lat = 0
            for (i in 0 until n) {
                val c = t[i]
                s[i] = if (c == OBJ || Cjk.isCjk(c) || Cjk.isCjkPunct(c)) { if (c != OBJ) cjk++; 0 } else if (Cjk.isAmbiguous(c)) 2 else if (c == ' ' || c == '\u00A0') 3 else { if (c.isLetterOrDigit()) lat++; 1 }
            }
            val dom: Byte = if (cjk > 0 && cjk * 3 >= lat) 0 else if (cjk + lat == 0) 0 else 1
            var openD: Byte = -1; var openS: Byte = -1
            for (i in 0 until n) {
                if (s[i].toInt() != 2) continue
                val c = t[i]
                var a = i - 1; while (a >= 0 && (s[a].toInt() == 3 || t[a] == c)) a--
                var b = i + 1; while (b < n && (s[b].toInt() == 3 || t[b] == c)) b++
                val pa = if (a >= 0) s[a].toInt() else -1
                val pb = if (b < n) (if (s[b].toInt() == 2) -1 else s[b].toInt()) else -1
                val near = i > 0 && isLatinAlnum(t[i - 1]); val nextL = i + 1 < n && isLatinAlnum(t[i + 1])
                s[i] = when (c) {
                    '\u2018', '\u201C' -> {
                        val r: Byte = if (dom.toInt() == 1) (if (pa == 0 && pb == 0) 0 else 1) else if (i > 0 && t[i - 1] == ' ' && pa == 1 && pb == 1) 1 else 0
                        if (c == '\u2018') openS = r else openD = r
                        r
                    }
                    '\u2019' -> if (near && nextL) 1 else if (openS >= 0) openS.also { openS = -1 } else if (near) 1 else dom
                    '\u201D' -> if (openD >= 0) openD.also { openD = -1 } else dom
                    else -> if (pa == 0 || pb == 0) 0 else if (pa == 1 || pb == 1) 1 else dom
                }
            }
            for (i in 0 until n) if (s[i].toInt() == 3) s[i] = if (i > 0) s[i - 1] else if (n > 1 && s[1].toInt() != 3) s[1] else dom
            return s
        }
    }
}
