package app.dengxia.core.layout

import app.dengxia.core.html.*

/**
 * 把内容块排成页。实例不可跨线程共享。
 * 坐标以版心左上角为原点;第一行字的上沿贴齐版心顶部,行距多出的部分不占版心。
 */
class Layouter(private val cfg: LayoutConfig, private val metrics: BookMetrics, private val measurer: TextMeasurer) {
    val fonts = FontResolver(cfg, metrics)
    private val lb = LineBreaker(cfg, metrics, measurer, fonts)
    private val em = cfg.fontSize
    private val unit = em / metrics.bodySize          // CSS 1em(根字号)对应的像素

    /**
     * 排 [from, to) 的块。
     * @param detail 为假时只求分页位置,不生成绘制数据,用于后台统计全书页数
     */
    fun layout(s: Section, from: Int = 0, to: Int = s.blocks.size, detail: Boolean = true): List<Page> {
        val f = Flow(cfg.width, cfg.height, true, detail, 1f)
        f.opening = from == 0
        f.run(s.blocks, from, to)
        return f.pages
    }

    private fun ratio(p: ParaBlock) = p.mainSize / metrics.bodySize
    private fun isBody(b: Block?) = b is ParaBlock && !b.blank && b.heading == 0 && b.align != Align.CENTER && b.align != Align.RIGHT && ratio(b) in 0.9f..1.1f
    private fun isTitle(b: Block?) = b is ParaBlock && !b.blank && (b.heading > 0 || b.text.size <= 40 && b.align == Align.CENTER && (ratio(b) > 1.12f || b.runStyle.all { it.weight >= 600 }))

    private class Deco(val box: Box, var y0: Float, val x: Float, val w: Float) { var used = false }

    private inner class Flow(val w: Float, val h: Float, val paged: Boolean, val detail: Boolean, val scale: Float) {
        val pages = ArrayList<Page>()
        var lines = ArrayList<TextLine>(); var images = ArrayList<PageImage>(); var rects = ArrayList<PageRect>()
        var y = 0f; var start = -1; var end = 0; var opening = false
        private val open = ArrayList<Deco>()
        private var content = 0
        private var lastHalf = 0f
        val empty get() = content == 0
        private val fem = em * scale

        fun run(bs: List<Block>, from: Int, to: Int) {
            var prev: Block? = null
            val only = to - from == 1 && bs[from] is ImageBlock
            for (i in from until to) {
                val b = bs[i]
                if (b.breakBefore && !empty && paged) newPage()
                transition(prev, b)
                val next = if (i + 1 < to) bs[i + 1] else null
                when (b) {
                    is ParaBlock -> if (b.blank) blank(b) else para(b, next)
                    is ImageBlock -> image(b, next, only)
                    is RuleBlock -> rule(b)
                    is TableBlock -> table(b)
                }
                if (b !is RuleBlock && !(b is ParaBlock && b.blank)) opening = false
                prev = b
            }
            transition(prev, null)
            if (paged && !empty) newPage()
        }

        // ---------- 分页与装饰 ----------

        private var solo = false            // 这一页只有一张图,阅读时独占整屏
        fun newPage() {
            for (d in open) { if (d.used) deco(d, y) }
            rects.sortBy { it.depth }
            val single = lines.isEmpty() && images.size == 1 && (solo || images[0].h > h * 0.6f); solo = false
            if (single) rects.clear()
            pages.add(Page(lines, images, rects, maxOf(0, start), end, single))
            lines = ArrayList(); images = ArrayList(); rects = ArrayList()
            y = 0f; start = -1; content = 0; opening = false
            for (d in open) { d.y0 = y; d.used = false; y += padT(d.box.style) }
        }

        private fun used(from: Int, to: Int) { if (start < 0) start = from; end = maxOf(end, to); content++; for (d in open) d.used = true }

        private fun deco(d: Deco, y1: Float) {
            if (!detail) return
            val st = d.box.style; val dep = d.box.depth; val hh = y1 - d.y0
            if (hh <= 0) return
            if (st.bg != 0) rects.add(PageRect(d.x, d.y0, d.w, hh, PageRect.FILL, st.bg, dep))
            val c = st.bColor
            fun t(v: Float) = if (v <= 0f) 0f else maxOf(1.5f, minOf(v * unit, em * 0.12f))
            if (st.bt > 0) rects.add(PageRect(d.x, d.y0, d.w, t(st.bt), PageRect.LINE, c, dep))
            if (st.bb > 0) rects.add(PageRect(d.x, y1 - t(st.bb), d.w, t(st.bb), PageRect.LINE, c, dep))
            if (st.bl > 0) rects.add(PageRect(d.x, d.y0, t(st.bl), hh, PageRect.LINE, c, dep))
            if (st.br > 0) rects.add(PageRect(d.x + d.w - t(st.br), d.y0, t(st.br), hh, PageRect.LINE, c, dep))
        }

        private fun padT(s: BoxStyle) = if (!s.decorated) 0f else if (s.bt > 0 || s.bg != 0 || s.bl > 0 && s.br > 0) (s.pt * unit).coerceIn(0.45f * fem, 1.2f * fem) else 0f
        private fun padB(s: BoxStyle) = if (!s.decorated) 0f else if (s.bb > 0 || s.bg != 0 || s.bl > 0 && s.br > 0) (s.pb * unit).coerceIn(0.45f * fem, 1.2f * fem) else 0f

        private fun margin(v: Float, cap: Float) = if (v <= 0f) 0f else (v * unit * scale).coerceAtMost(cap * fem)

        private fun transition(a: Block?, b: Block?) {
            var x = a?.box; var z = b?.box
            while (x !== z) if ((x?.depth ?: 0) >= (z?.depth ?: 0)) x = x?.parent else z = z?.parent
            val common = x
            var m = 0f
            var q = a?.box
            val cap = if (cfg.publisher) 8f else 2.2f
            while (q !== common) {
                val st = q!!.style
                if (st.decorated) { y += padB(st); val d = open.lastOrNull(); if (d != null && d.box === q) { open.removeAt(open.size - 1); if (d.used) deco(d, y) }; m = 0f }
                if (cfg.publisher || !(q === a!!.box && isBody(a))) m = maxOf(m, margin(st.mb, cap))
                q = q.parent
            }
            if (b == null) return
            var inBox = false
            val opens = ArrayList<Box>(4); q = b.box; while (q !== common) { opens.add(q!!); q = q.parent }
            for (k in opens.indices.reversed()) {
                val o = opens[k]; val st = o.style
                if (cfg.publisher || !(o === b.box && isBody(b))) m = maxOf(m, margin(st.mt, cap))
                if (st.decorated) {
                    gap(maxOf(m, if (a == null) 0f else 0.4f * fem), b); m = 0f
                    val l = insetL(o.parent); open.add(Deco(o, y, l, w - l - insetR(o.parent))); y += padT(st); inBox = padT(st) > 0f
                }
            }
            if (!cfg.publisher && a != null && !inBox) {
                val base = if (isBody(a) && isBody(b)) paraGap() else maxOf(paraGap(), 0.3f * fem)
                m = maxOf(m, if (a is ParaBlock && a.blank) 0f else base)
                if (isTitle(b) && !isTitle(a)) m = maxOf(m, 1f * fem)
                if (isTitle(a)) m = maxOf(m, if (isTitle(b)) 0.4f * fem else 0.9f * fem)
            }
            gap(m, b)
        }

        /** 无缩进的西文书靠段间距区分段落,至少留半行。 */
        private fun paraGap(): Float = (if (!metrics.cjk && indentEm() < 0.1f) maxOf(cfg.paraGap, 0.6f) else cfg.paraGap) * fem

        private fun gap(m: Float, b: Block) {
            if (!empty || (y > 0f && open.isNotEmpty() && content > 0)) { y += m; return }
            // 章节开头的标题略微下沉,其余情况页首不留空
            if (paged && opening && y == 0f && isTitle(b)) y = minOf(maxOf(m, h * 0.06f), h * 0.2f)
            else if (cfg.publisher && opening && y == 0f) y = minOf(m, h * 0.3f)
        }

        private fun inset(b0: Box?, left: Boolean): Float {
            var sum = 0f; var special = 0f; var b = b0
            while (b != null) {
                val st = b.style
                val css = if (left) st.ml + st.pl + st.bl + st.mlPct * (cfg.width / unit) else st.mr + st.pr + st.br + st.mrPct * (cfg.width / unit)
                if (cfg.publisher) sum += css
                else if (st.list) { if (left && css >= 0.5f) special += 1.7f }
                else if (st.quote) { if (css > 0.2f) special += 1.6f }
                else if (st.decorated && (st.bg != 0 || (if (left) st.bl > 0 else st.br > 0))) special += (if (left) st.pl else st.pr).coerceIn(0.7f, 1.4f) + (if (left) st.ml else st.mr).coerceIn(0f, 2f)
                else sum += css
                b = b.parent
            }
            if (cfg.publisher) return (sum.coerceAtLeast(0f) * unit * scale).coerceAtMost(w * 0.36f)
            val rest = sum - (if (left) metrics.insetL else metrics.insetR)
            return ((if (rest > 0.6f) minOf(rest / metrics.bodySize, 3f) else 0f) + special).times(fem).coerceAtMost(w * 0.32f)
        }
        private fun insetL(b: Box?) = inset(b, true)
        private fun insetR(b: Box?) = inset(b, false)

        // ---------- 段落 ----------

        private fun indentEm(): Float = when (cfg.indent) {
            LayoutConfig.INDENT_NONE -> 0f
            LayoutConfig.INDENT_TWO -> 2f
            else -> if (metrics.cjk) 2f else if (metrics.bodyIndent >= 0.4f) 1.5f else 0f
        }

        private fun indentOf(p: ParaBlock, fs: Float, li: Float): Float {
            if (p.pre || p.heading > 0 || p.marker != null || p.align == Align.CENTER || p.align == Align.RIGHT) return 0f
            if (cfg.publisher) return (p.indent * unit * scale).coerceIn(-li, w * 0.4f)
            if (p.indent < -0.3f) return maxOf(-li, -2f * fem)
            var b = p.box; while (b != null) { if (b.style.list) return 0f; b = b.parent }
            if (metrics.bodyIndent >= 0.5f && p.indentSet && p.indent < 0.2f) return 0f            // 原书特意不缩进的段落
            var nl = 0; for (c in p.text) if (c == '\n') nl++
            if (nl >= 2) return 0f                                                                // 诗歌一类的多行段落
            return indentEm() * fs
        }

        private fun contentStart(p: ParaBlock): Int {
            if (p.pre || cfg.publisher && p.indent <= 0.1f) return 0
            var i = 0
            while (i < p.text.size - 1 && (p.text[i] == '\u3000' || p.text[i] == '\u00A0' || p.text[i] == ' ' || p.text[i] == '\u200B')) i++
            return i
        }

        private fun lineHeight(p: ParaBlock): Float {
            if (cfg.publisher && p.lineHeight > 0.8f) return p.lineHeight.coerceIn(1.15f, 2.6f)
            val r = ratio(p)
            return if (p.heading > 0 || r > 1.2f) minOf(cfg.lineHeight, 1.45f) else if (p.pre) minOf(cfg.lineHeight, 1.5f) else cfg.lineHeight
        }

        private fun inlineSize(im: InlineImage, fs: Float, maxW: Float): FloatArray {
            val g = im.img; val ar = g.w.toFloat() / g.h
            var hh = when {
                g.hEm > 0 -> g.hEm * unit * scale
                g.wEm > 0 -> g.wEm * unit * scale / ar
                g.h <= 64 && g.w <= 64 -> fs * 0.95f
                else -> g.h / 16f * fem * 0.9f
            }
            hh = minOf(hh, cfg.height * 0.4f); var ww = hh * ar
            if (ww > maxW) { hh *= maxW / ww; ww = maxW }
            return floatArrayOf(ww, hh)
        }

        private fun para(p: ParaBlock, next: Block?) {
            val orn = if (cfg.publisher || p.pre || p.heading > 0) 0 else ornament(p)
            if (orn == 1) { ruleLine(0.36f); if (!empty) end = maxOf(end, p.end); return }
            val align = if (orn == 2) Align.CENTER else p.align
            var li = insetL(p.box); var ri = insetR(p.box)
            if (p.marker != null) li = maxOf(li, 1.7f * fem)
            if (w - li - ri < 7 * fem && paged) { li = minOf(li, 1.7f * fem); ri = 0f }
            val aw = w - li - ri
            val fs0 = fonts.size(p.runStyle[0], p.heading > 0) * scale
            lb.prepare(p, scale) { inlineSize(it, fs0, aw)[0] }
            val fs = lb.em
            val ind = if (orn == 2 || !paged) 0f else indentOf(p, fs, li)
            lb.hyphenate = paged && !(p.links.isNotEmpty() && p.text.size < 160 && p.links.sumOf { it.end - it.start } * 5 > p.text.size * 4)
            lb.breakLines(contentStart(p), aw, ind)
            val cnt = lb.count
            val lh = fs * lineHeight(p)
            if (paged && !empty && isTitle(p) && next != null) {
                val want = when (next) { is ImageBlock -> h * 0.3f; is TableBlock -> 4 * em; else -> 2 * em * cfg.lineHeight + (if (isTitle(next)) 2.5f * em else 0f) }
                if (y + cnt * lh + 0.9f * em + want > h) newPage()
            }
            val justify = cfg.justify && paged && lb.hyphenate && !(lb.latin && aw < 13 * em) && !p.pre && p.heading == 0 && (align == Align.START || align == Align.JUSTIFY || align == Align.LEFT && !cfg.publisher)
            val multi = p.runStyle.size > 1
            for (k in 0 until cnt) {
                val s = lb.ls[k]; val e = lb.le[k]
                var h1 = lh; var ruby = 0f; var tall = 0f
                if (p.images.isNotEmpty()) for (im in p.images) if (im.at in s until e) tall = maxOf(tall, inlineSize(im, fs, aw)[1])
                if (tall > fs * 1.15f) h1 = maxOf(h1, tall + fs * 0.45f)
                if (multi) {
                    var r = p.runIndex(s)
                    while (r < p.runAt.size && p.runAt[r] < e) { val z = fonts.size(p.runStyle[r], p.heading > 0) * scale; if (z > fs * 1.05f && p.runStyle[r].shift == 0) h1 = maxOf(h1, z * 1.35f); r++ }
                }
                if (p.rubies.isNotEmpty()) for (r in p.rubies) if (r.start < e && r.end > s) { ruby = maxOf(0f, fs * 1.75f - lh).coerceAtLeast(fs * 0.12f); break }
                val half = (h1 - maxOf(fs, tall)) / 2
                if (empty && y == 0f) y = -half
                if (paged && !empty && y + ruby + h1 - half > h + 0.5f) { newPage(); if (y == 0f) y = -half }
                val top = y
                val base = y + ruby + (h1 - fs) / 2 + fs * 0.88f
                if (detail) {
                    val x0 = li + (if (k == 0) ind else 0f)
                    val x = lb.place(k, x0, aw - (if (k == 0) ind else 0f), align, justify)
                    val at = lb.chunkAt; val cx = lb.chunkX
                    var mk: String? = null; var mx = 0f
                    if (k == 0 && p.marker != null) { mk = p.marker; mx = maxOf(0f, x - markerWidth(mk!!, p) - 0.4f * fs) }
                    lines.add(TextLine(p, s, e, x, lb.right, top, y + ruby + h1, base, at, cx, lb.flag[k].toInt() == 1, mk, mx, scale))
                    if (p.images.isNotEmpty()) for (c in at.indices) if (p.text[at[c]] == OBJ) p.imageAt(at[c])?.let { im ->
                        val z = inlineSize(im, fs, aw)
                        val iy = if (z[1] > fs * 1.15f) y + ruby + (h1 - z[1]) / 2 else base - fs * 0.88f + (fs - z[1]) / 2
                        images.add(PageImage(im.img, p.start + im.at, cx[c], iy, z[0], z[1], p.links.firstOrNull { l -> im.at >= l.start && im.at < l.end }))
                    }
                }
                used(p.start + s, p.start + e)
                y += ruby + h1; lastHalf = half
            }
        }

        private fun markerWidth(s: String, p: ParaBlock): Float {
            val c = s.toCharArray(); val o = FloatArray(c.size)
            measurer.measure(c, 0, c.size, fonts.font(p.runStyle[0], false, false, scale), o, 0)
            return o.sum()
        }

        private fun blank(p: ParaBlock) { if (!empty) y += em * scale * cfg.lineHeight * (if (cfg.publisher) 1f else 0.6f) }

        private fun rule(b: RuleBlock) {
            if (!b.visible) { if (!empty) y += 0.8f * fem; return }
            ruleLine(if (cfg.publisher) b.widthPct else minOf(b.widthPct, 0.36f))
        }

        private fun ruleLine(pct: Float) {
            val hh = 1.2f * fem
            if (empty) return
            if (paged && y + hh > h) { newPage(); return }
            val rw = w * pct
            if (detail) rects.add(PageRect((w - rw) / 2, y + hh / 2, rw, maxOf(1.5f, em * 0.035f), PageRect.RULE, 0, 0))
            y += hh
        }

        // ---------- 图片 ----------

        private fun image(b: ImageBlock, next: Block?, only: Boolean) {
            val g = b.img; val ar = g.w.toFloat() / g.h
            if (paged && (only || g.fullPage)) {
                if (!empty) newPage()
                var ww = w; var hh = w / ar
                if (hh > h) { hh = h; ww = h * ar }
                val up = maxOf(3f, em / 16f)
                if (ww > g.w * up) { ww = g.w * up; hh = ww / ar }
                add(b, (w - ww) / 2, (h - hh) / 2, ww, hh); y = h; solo = true
                newPage(); return
            }
            val li = insetL(b.box); val ri = insetR(b.box); val aw = maxOf(w - li - ri, w * 0.5f)
            val limit = if (paged) h else cfg.height * 0.7f
            var ww: Float; var hh: Float
            val cap = if (g.maxWEm > 0) g.maxWEm * unit * scale else if (g.maxWPct > 0) g.maxWPct * aw else aw
            when {
                g.wPct > 0 -> { ww = minOf(g.wPct, 1f) * aw; hh = ww / ar }
                g.hPct > 0 && g.wEm <= 0 -> { hh = minOf(g.hPct, 1f) * limit; ww = hh * ar }
                g.wEm > 0 -> { ww = g.wEm * unit * scale; hh = ww / ar }
                g.hEm > 0 -> { hh = g.hEm * unit * scale; ww = hh * ar }
                else -> { ww = g.w * minOf(unit / 16f, 2.2f) * scale; hh = ww / ar }
            }
            val lim = minOf(aw, cap)
            if (ww > lim) { hh *= lim / ww; ww = lim }
            if (hh > limit) { ww *= limit / hh; hh = limit }
            var capH = 0f
            if (paged && next is ParaBlock && !next.blank && next.text.size <= 100 && (next.align == Align.CENTER || ratio(next) < 0.95f)) {
                val f = fonts.size(next.runStyle[0], false)
                capH = (Math.ceil((next.text.size * f / aw).toDouble()).toFloat()) * f * cfg.lineHeight + 0.4f * em
            }
            if (paged && empty && open.isEmpty() && hh + capH > h - maxOf(y, 0f)) y = maxOf(0f, h - hh - capH)
            if (paged && hh + capH > h - maxOf(y, 0f)) {
                val rem = h - maxOf(y, 0f) - capH
                val sc = rem / hh
                if (!empty && sc >= 0.7f && hh > 5 * em) { ww *= sc; hh *= sc }
                else {
                    if (!empty) newPage()
                    val room = h - maxOf(y, 0f)
                    if (hh + capH > room) { if (capH > room * 0.4f) capH = 0f; val z = minOf(1f, (room - capH) / hh); ww *= z; hh *= z }
                }
            }
            if (y < 0f) y = 0f
            val x = when { b.align == Align.RIGHT -> li + aw - ww; b.align == Align.LEFT && cfg.publisher -> li; else -> li + (aw - ww) / 2 }
            add(b, x, y, ww, hh); lastHalf = 0f
            y += hh + (if (capH > 0) 0f else 0.15f * fem)
        }

        private fun add(b: ImageBlock, x: Float, yy: Float, ww: Float, hh: Float) { if (detail) images.add(PageImage(b.img, b.start, x, yy, ww, hh, b.link)); used(b.start, b.end) }

        // ---------- 表格 ----------

        private inner class Placed(val cell: Cell, val row: Int, val col: Int, val span: Int, val rspan: Int) { var f: Flow? = null; var hh = 0f }

        private fun table(t: TableBlock) {
            // 铺成网格
            val cells = ArrayList<Placed>(); val busy = HashSet<Int>(); var cols = 0
            for ((r, row) in t.rows.withIndex()) {
                var c = 0
                for (cell in row.cells) {
                    while (busy.contains(r * 1000 + c)) c++
                    val rs = minOf(cell.rowspan, t.rows.size - r); val cs = minOf(cell.colspan, 60)
                    for (a in 0 until rs) for (b in 0 until cs) busy.add((r + a) * 1000 + c + b)
                    cells.add(Placed(cell, r, c, cs, rs)); c += cs; cols = maxOf(cols, c)
                }
            }
            // 把没有独立内容的列并掉,单列表格当普通段落流式排版
            if (cols <= 1 || cells.all { it.span == cols } || !paged && cols > 4) {
                for (c in cells) { var prev: Block? = null; for ((i, b) in c.cell.blocks.withIndex()) { transition(prev, b); one(b, c.cell.blocks.getOrNull(i + 1)); prev = b }; transition(prev, null); y += 0.3f * fem }
                return
            }
            val li = insetL(t.box); val aw = w - li - insetR(t.box)
            var sc = scale; var cw: FloatArray? = null
            for (s in floatArrayOf(1f, 0.86f, 0.74f, 0.62f)) { sc = scale * s; cw = columns(cells, cols, aw, sc, s == 0.62f); if (cw != null) break }
            val ws = cw!!; val pad = 0.4f * em * sc; val vpad = 0.28f * em * sc
            val tw = ws.sum(); val x0 = li + (if (tw < aw * 0.98f) (aw - tw) / 2 else 0f)
            val xs = FloatArray(cols + 1); for (k in 0 until cols) xs[k + 1] = xs[k] + ws[k]
            val rh = FloatArray(t.rows.size)
            for (c in cells) {
                val f = Flow(xs[c.col + c.span] - xs[c.col] - 2 * pad, Float.MAX_VALUE, false, detail, sc)
                f.run(c.cell.blocks, 0, c.cell.blocks.size); c.f = f
                c.hh = (if (f.empty) em * sc else f.bottom()) + 2 * vpad
                if (c.rspan == 1) rh[c.row] = maxOf(rh[c.row], c.hh)
            }
            for (c in cells) if (c.rspan > 1) { var s = 0f; for (k in 0 until c.rspan) s += rh[c.row + k]; if (c.hh > s) rh[c.row + c.rspan - 1] += c.hh - s }
            val grid = t.bordered; val lined = t.lined || grid || t.rows.first().header
            val thin = maxOf(1.5f, em * 0.03f)
            fun hline(yy: Float, bold: Boolean) { if (detail && lined) rects.add(PageRect(x0, yy - thin / 2, tw, if (bold) thin * 1.6f else thin, PageRect.LINE, 0, 1)) }
            var top = true
            for (r in t.rows.indices) {
                // 跨行单元格牵连的行尽量放在同一页
                var need = rh[r]; var k = r
                for (c in cells) if (c.row == r && c.rspan > 1) k = maxOf(k, r + c.rspan - 1)
                for (q in r + 1..k) need += rh[q]
                if (need > h) need = rh[r]
                if (y < 0f) y = 0f
                if (paged && !empty && y + minOf(need, h) > h + 0.5f && (need <= h || h - y < h * 0.3f)) { hline(y, false); newPage(); top = true }
                if (y < 0f) y = 0f
                if (top) { hline(y, true); top = false }
                if (paged && rh[r] > h - y + 0.5f) { tallRow(cells.filter { it.row == r }, xs, x0, pad, vpad, sc, lined) ; hline(y, r == t.rows.size - 1); continue }
                for (c in cells) if (c.row == r) {
                    val f = c.f!!
                    var ch = 0f; for (q in 0 until c.rspan) ch += rh[r + q]
                    if (detail && c.cell.bg != 0) rects.add(PageRect(x0 + xs[c.col], y, xs[c.col + c.span] - xs[c.col], ch, PageRect.FILL, c.cell.bg, 0))
                    val dy = y + vpad + (if (c.cell.middle && ch > c.hh) (ch - c.hh) / 2 else 0f)
                    merge(f, x0 + xs[c.col] + pad, dy)
                    if (grid && detail) { rects.add(PageRect(x0 + xs[c.col], y, thin, ch, PageRect.LINE, 0, 1)); if (c.col + c.span == cols) rects.add(PageRect(x0 + xs[cols], y, thin, ch, PageRect.LINE, 0, 1)) }
                    if (!f.empty) used(f.start, f.end)
                }
                if (empty) used(t.start, t.start + 1)
                y += rh[r]
                hline(y, r == t.rows.size - 1 || t.rows[r].header)
            }
        }

        private fun one(b: Block, next: Block?) { when (b) { is ParaBlock -> if (b.blank) blank(b) else para(b, next); is ImageBlock -> image(b, next, false); is RuleBlock -> rule(b); is TableBlock -> table(b) } }

        /** 内容底边:末行多出的半个行距不算。 */
        fun bottom(): Float = y - lastHalf

        private fun merge(f: Flow, dx: Float, dy: Float) {
            if (!detail) return
            for (l in f.lines) lines.add(l.shifted(dx, dy))
            for (i in f.images) images.add(i.shifted(dx, dy))
            for (q in f.rects) rects.add(q.shifted(dx, dy))
        }

        /** 比一页还高的行:各单元格按行切开,分到多页。 */
        private fun tallRow(cs: List<Placed>, xs: FloatArray, x0: Float, pad: Float, vpad: Float, sc: Float, lined: Boolean) {
            class It(val top: Float, val bottom: Float, val f: (Float, Float) -> Unit, val from: Int, val to: Int)
            val items = ArrayList<It>()
            for (c in cs) {
                val f = c.f!!; val dx = x0 + xs[c.col] + pad
                for (l in f.lines) items.add(It(l.top, l.bottom, { a, b -> lines.add(l.shifted(a, b)) }, l.from, l.to))
                for (g in f.images) if (f.lines.none { l -> g.offset >= l.from && g.offset < l.to }) items.add(It(g.y, g.y + g.h, { a, b -> images.add(g.shifted(a, b)) }, g.offset, g.offset + 1))
                val n0 = items.size - f.lines.size - f.images.count { g -> f.lines.none { l -> g.offset >= l.from && g.offset < l.to } }
                for (k in n0 until items.size) { val o = items[k]; items[k] = It(o.top, o.bottom, { _, b -> o.f(dx, b) }, o.from, o.to) }
            }
            if (items.isEmpty()) { if (!detail) { estimate(cs, vpad) }; return }
            var done = 0f; val total = items.maxOf { it.bottom }
            var left = items.sortedBy { it.top }
            while (left.isNotEmpty()) {
                val room = h - y - 2 * vpad
                var cut = done + room
                for (it in left) if (it.top < cut - 0.5f && it.bottom > cut + 0.5f && it.bottom - it.top < h * 0.9f) cut = minOf(cut, it.top)
                val now = left.filter { it.bottom <= cut + 0.5f || it.bottom - it.top >= h * 0.9f && it.top < cut }
                if (now.isEmpty()) { if (empty) { left[0].f(0f, y + vpad - left[0].top); used(left[0].from, left[0].to); left = left.drop(1); continue }; newPage(); if (y < 0f) y = 0f; continue }
                for (it in now) { it.f(0f, y + vpad - done); used(it.from, it.to) }
                left = left.filter { it !in now }
                y += minOf(cut, total) - done + 2 * vpad
                done = cut
                if (left.isNotEmpty()) { newPage(); if (y < 0f) y = 0f }
            }
        }

        /** 只求页数时的近似:按高度切页。 */
        private fun estimate(cs: List<Placed>, vpad: Float) {
            var rest = cs.maxOf { it.hh }; val st = cs.first().f!!.start; val en = cs.maxOf { it.f!!.end }
            while (rest > 0) { val room = h - y; used(maxOf(0, st), en); if (rest <= room) { y += rest; rest = 0f } else { rest -= room; newPage() } }
        }

        private fun columns(cells: List<Placed>, cols: Int, aw: Float, sc: Float, force: Boolean): FloatArray? {
            val pad = 0.8f * em * sc
            val mn = FloatArray(cols) { em * sc + pad }; val mx = FloatArray(cols) { em * sc + pad }
            for (pass in 0..1) for (c in cells) if ((pass == 0) == (c.span == 1)) {
                val e = extent(c.cell.blocks, sc, aw)
                if (c.span == 1) { mn[c.col] = maxOf(mn[c.col], e[0] + pad); mx[c.col] = maxOf(mx[c.col], e[1] + pad) }
                else {
                    var a = 0f; var b = 0f; for (k in 0 until c.span) { a += mn[c.col + k]; b += mx[c.col + k] }
                    if (e[0] + pad > a) for (k in 0 until c.span) mn[c.col + k] += (e[0] + pad - a) / c.span
                    if (e[1] + pad > b) for (k in 0 until c.span) mx[c.col + k] += (e[1] + pad - b) / c.span
                }
            }
            for (k in 0 until cols) mx[k] = maxOf(mx[k], mn[k])
            val smn = mn.sum(); val smx = mx.sum()
            if (smx <= aw) return mx
            if (smn > aw) return if (force) FloatArray(cols) { mn[it] * aw / smn } else null
            // 短列先给足宽度,剩下的宽度由长列按内容多少分
            val ws = FloatArray(cols); val done = BooleanArray(cols); var rest = aw; var left = cols; var again = true
            while (again && left > 0) { again = false; val share = rest / left; for (k in 0 until cols) if (!done[k] && mx[k] <= share) { ws[k] = mx[k]; done[k] = true; rest -= mx[k]; left--; again = true } }
            again = true
            while (again && left > 0) {
                again = false; var sum = 0.0; for (k in 0 until cols) if (!done[k]) sum += Math.pow(mx[k].toDouble(), 0.7)
                for (k in 0 until cols) if (!done[k]) { ws[k] = (rest * Math.pow(mx[k].toDouble(), 0.7) / sum).toFloat() }
                for (k in 0 until cols) if (!done[k] && ws[k] < mn[k]) { ws[k] = mn[k]; done[k] = true; rest -= mn[k]; left--; again = true; break }
            }
            // 列多而窄时,宁可整体缩小字号也不要每格只剩两三个字
            if (!force && sc > scale * 0.75f && (0 until cols).any { mx[it] > 12 * em * sc && ws[it] < 5 * em * sc }) return null
            return ws
        }

        private fun extent(bs: List<Block>, sc: Float, aw: Float): FloatArray {
            var a = 0f; var b = 0f
            for (x in bs) when (x) {
                is ParaBlock -> if (!x.blank) {
                    lb.prepare(x, sc) { inlineSize(it, em * sc, aw)[0] }
                    val e = lb.extents(contentStart(x)); a = maxOf(a, minOf(maxOf(e[0], minOf(e[1], 2.2f * em * sc)), aw * 0.5f)); b = maxOf(b, e[1] + 1f)
                }
                is ImageBlock -> { val ww = minOf(x.img.w * minOf(unit / 16f, 2.2f) * sc, aw * 0.6f); a = maxOf(a, ww * 0.4f); b = maxOf(b, ww) }
                is TableBlock -> { a = maxOf(a, 6 * em * sc); b = maxOf(b, aw * 0.7f) }
                is RuleBlock -> {}
            }
            return floatArrayOf(a, b)
        }
    }

    companion object {
        /** 纯装饰段落:1 = 一长串横线,2 = 星号等小符号,0 = 普通文字。 */
        fun ornament(p: ParaBlock): Int {
            if (p.images.isNotEmpty() || p.text.size > 400) return 0
            var dash = 0; var sym = 0
            for (c in p.text) when {
                c.isWhitespace() || c == '\u00A0' -> {}
                c in "-\u2014\u2013\u2500\u2501\u2015=_\uFF3F\uFF0D\uFF1D\u2550" -> dash++
                c in "*\uFF0A\u203B\u25C6\u25C7\u25CF\u25CB\u25A0\u25A1\u2605\u2606#~\uFF5E\u2042\u2766\u2767\u273B\u2731\u2217\u2022\u00B7." -> sym++
                else -> return 0
            }
            return if (dash >= 6 && sym == 0) 1 else if (sym in 1..24 && dash == 0 && !(sym == 1 && p.text.any { it == '.' })) 2 else 0
        }

        /** 把超长章节在标题或段落边界切开,每段单独排版,避免一次排几百万字。返回各段起始块下标。 */
        fun chunks(s: Section, soft: Int = 30_000, hard: Int = 60_000): IntArray {
            if (s.length <= hard) return intArrayOf(0)
            val out = ArrayList<Int>(); out.add(0); var from = 0
            for (i in s.blocks.indices) {
                val b = s.blocks[i]; val n = b.start - from
                if (i > 0 && n > 0 && (n >= hard || n >= soft && (b.breakBefore || b is ParaBlock && b.heading in 1..4))) { out.add(i); from = b.start }
            }
            return out.toIntArray()
        }

        /** 偏移所在的页。 */
        fun pageOf(pages: List<Page>, offset: Int): Int {
            var lo = 0; var hi = pages.size - 1
            while (lo < hi) { val m = (lo + hi + 1) ushr 1; if (pages[m].start <= offset) lo = m else hi = m - 1 }
            return maxOf(0, lo)
        }
    }
}
