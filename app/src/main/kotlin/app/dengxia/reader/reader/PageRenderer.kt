package app.dengxia.reader.reader

import android.graphics.*
import android.util.LruCache
import app.dengxia.core.epub.EpubBook
import app.dengxia.core.html.*
import app.dengxia.core.layout.*
import app.dengxia.reader.Logs
import app.dengxia.reader.data.Mark
import app.dengxia.reader.ui.Palette
import app.dengxia.reader.ui.Theme

/** 把排好的页画成位图。只在阅读线程使用。 */
class PageRenderer(private val book: EpubBook, private val geo: Geo, metrics: BookMetrics, private val m: AndroidMeasurer, private val images: ImageStore) {
    private val cfg = geo.cfg
    private val fonts = FontResolver(cfg, metrics)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pic = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val one = CharArray(1)
    private lateinit var pal: Palette

    fun draw(bmp: Bitmap, sp: Spread, palette: Palette, marks: List<Mark>) {
        pal = palette
        val c = Canvas(bmp); c.drawColor(pal.bg)
        for ((k, p) in sp.pages.withIndex()) page(c, p, geo.colX[minOf(k, geo.colX.size - 1)], geo.top, marks, sp)
    }

    private fun page(c: Canvas, p: Page, ox: Float, oy: Float, marks: List<Mark>, sp: Spread) {
        if (p.single) { full(c, p.images[0], sp); return }
        for (r in p.rects) if (r.kind == PageRect.FILL) { fill.color = Theme.mix(pal.bg, pal.ink, if (pal.dark) 0.08f else 0.05f); c.drawRect(ox + r.x, oy + r.y, ox + r.x + r.w, oy + r.y + r.h, fill) }
        for (h in marks) if (h.end > p.start && h.start < p.end) mark(c, p, ox, oy, h)
        for (i in p.images) image(c, i, ox + i.x, oy + i.y, i.w, i.h)
        for (r in p.rects) if (r.kind != PageRect.FILL) { fill.color = Theme.mix(pal.bg, pal.ink, if (r.kind == PageRect.RULE) 0.28f else 0.34f); c.drawRect(ox + r.x, oy + r.y, ox + r.x + r.w, oy + r.y + maxOf(r.h, 1f), fill) }
        for (l in p.lines) line(c, l, ox, oy)
    }

    // ---------- 文字 ----------

    private fun line(c: Canvas, l: TextLine, ox: Float, oy: Float) {
        val para = l.para; val t = para.text; val scr = para.script ?: return; val head = para.heading > 0
        val n = l.chunkAt.size
        for (k in 0 until n) {
            val s = l.chunkAt[k]; var e = if (k + 1 < n) l.chunkAt[k + 1] else l.end
            if (t[s] == OBJ) continue
            while (e > s && (t[e - 1] == ' ' || t[e - 1] == '\n')) e--
            if (e <= s) continue
            val st = para.styleAt(s); val cjk = scr[s].toInt() == 0
            val f = fonts.font(st, cjk, head, l.scale); val paint = m.face(f).paint
            val x = ox + l.chunkX[k]; var y = oy + l.baseline
            if (st.shift == 1) y -= 0.48f * f.size else if (st.shift == 2) y += 0.17f * f.size
            paint.color = color(st, para, s)
            if (cjk && dashes(t, s, e)) dashText(c, t, s, e, x, y, f, paint) else c.drawText(t, s, e - s, x, y, paint)
            if (l.hyphen && k == n - 1) c.drawText("-", x + paint.measureText(t, s, e - s), y, paint)
            val link = st.inLink && linkKind(para, s) == 1
            if (link || cfg.publisher && (st.underline || st.strike)) {
                val more = k + 1 < n && para.styleAt(l.chunkAt[k + 1]).let { it.inLink == st.inLink && it.underline == st.underline }
                val x1 = if (more) ox + l.chunkX[k + 1] else x + paint.measureText(t, s, e - s)
                fill.color = if (link) Theme.mix(pal.bg, pal.ink, 0.35f) else paint.color
                val th = maxOf(1.5f, cfg.fontSize * 0.035f); val yy = if (st.strike) y - f.size * 0.33f else oy + l.baseline + f.size * 0.2f
                c.drawRect(x, yy, x1, yy + th, fill)
            }
        }
        l.marker?.let { mk -> val f = fonts.font(para.runStyle[0], false, head, l.scale); val p = m.face(f).paint; p.color = pal.sub; c.drawText(mk, ox + l.markerX, oy + l.baseline, p) }
        if (para.rubies.isNotEmpty()) for (r in para.rubies) if (r.start < l.end && r.end > l.start) ruby(c, l, r, ox, oy)
    }

    private fun dashes(t: CharArray, s: Int, e: Int): Boolean { for (i in s until e) if (t[i] == '\u2014') return true; return false }

    /** 中文破折号画成一条连续的线，避免两个字符之间露出缝隙。 */
    private fun dashText(c: Canvas, t: CharArray, s: Int, e: Int, x0: Float, y: Float, f: FontSpec, paint: Paint) {
        var x = x0; var i = s
        while (i < e) {
            var j = i; val d = t[i] == '\u2014'
            while (j < e && (t[j] == '\u2014') == d) j++
            if (d) {
                val w = (j - i) * f.size; val th = maxOf(1.5f, f.size * (0.04f + (f.weight - 400) * 0.00007f)); val cy = y - f.size * 0.36f
                fill.color = paint.color; c.drawRect(x + f.size * 0.07f, cy - th / 2, x + w - f.size * 0.07f, cy + th / 2, fill); x += w
            } else { c.drawText(t, i, j - i, x, y, paint); for (q in i until j) x += adv(t[q], f) }
            i = j
        }
    }
    private fun adv(c: Char, f: FontSpec): Float { one[0] = c; m.measure(one, 0, 1, f, w1, 0); return w1[0] }
    private val w1 = FloatArray(1)

    private fun ruby(c: Canvas, l: TextLine, r: Ruby, ox: Float, oy: Float) {
        val a = xAt(l, maxOf(r.start, l.start)); val b = xAt(l, minOf(r.end, l.end)); val base = fonts.font(l.para.styleAt(r.start), true, l.para.heading > 0, l.scale)
        val p = rubyPaint; p.textSize = base.size * 0.44f; p.color = pal.sub
        var w = p.measureText(r.text); val room = (b - a) + base.size * 0.3f
        if (w > room) { p.textSize *= room / w; w = room }
        c.drawText(r.text, ox + (a + b) / 2 - w / 2, oy + l.baseline - base.size * 0.94f, p)
    }
    private val rubyPaint by lazy { Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply { typeface = Faces.get("sans", 400) } }

    /** 段内第 [i] 个字的左边缘（版心坐标）。 */
    fun xAt(l: TextLine, i: Int): Float {
        val n = l.chunkAt.size; if (n == 0) return l.x
        if (i >= l.end) return l.right
        var k = 0; while (k + 1 < n && l.chunkAt[k + 1] <= i) k++
        val s = l.chunkAt[k]; if (i <= s) return l.chunkX[k]
        val para = l.para; val f = fonts.font(para.styleAt(s), para.script!![s].toInt() == 0, para.heading > 0, l.scale)
        val buf = FloatArray(i - s); m.measure(para.text, s, i, f, buf, 0); var x = l.chunkX[k]; for (v in buf) x += v
        return minOf(x, if (k + 1 < n) l.chunkX[k + 1] else l.right)
    }

    /** 0 普通文字 1 普通链接 2 注释标号。 */
    private fun linkKind(p: ParaBlock, i: Int): Int {
        for (l in p.links) if (i >= l.start && i < l.end) return if (l.note || l.inlineNote != null || l.end - l.start <= 6 && p.styleAt(l.start).shift == 1 || label(p, l)) 2 else 1
        return 0
    }
    private fun label(p: ParaBlock, l: Link): Boolean {
        if (l.end - l.start > 7) return false
        var digit = false
        for (k in l.start until l.end) { val c = p.text[k]; if (c.isDigit() || c in '\u2460'..'\u2473' || c == '*' || c == '\u2020' || c == '\u6CE8') digit = true else if (c !in "[]()\u3014\u3015\u3010\u3011\uFF08\uFF09 ") return false }
        return digit
    }

    private fun color(st: TextStyle, p: ParaBlock, i: Int): Int {
        if (st.inLink && linkKind(p, i) == 2) return Theme.mix(pal.bg, pal.ink, 0.62f)
        if (!cfg.publisher || st.color == 0) return pal.ink
        val r = (st.color ushr 16) and 255; val g = (st.color ushr 8) and 255; val b = st.color and 255
        val mx = maxOf(r, g, b); val mn = minOf(r, g, b)
        if (mx - mn < 36) { val lum = (r + g + b) / 765f; return if (lum < 0.3f) pal.ink else Theme.mix(pal.bg, pal.ink, 0.65f) }     // 灰色归到墨色的深浅
        // 彩色文字保留色相，亮度调到在当前底色上看得清
        val hsv = FloatArray(3); Color.colorToHSV(st.color or (255 shl 24), hsv)
        if (pal.dark) { hsv[1] = minOf(hsv[1], 0.55f); hsv[2] = maxOf(hsv[2], 0.78f) } else { hsv[1] = maxOf(hsv[1], 0.5f); hsv[2] = minOf(hsv[2], 0.62f) }
        return Color.HSVToColor(hsv)
    }

    // ---------- 划线 ----------

    /** 一段文字在某页上占的矩形（版心坐标）。 */
    fun rectsOf(p: Page, from: Int, to: Int): List<RectF> {
        val out = ArrayList<RectF>()
        for (l in p.lines) {
            if (l.to <= from || l.from >= to) continue
            val a = maxOf(from, l.from) - l.para.start; val b = minOf(to, l.to) - l.para.start
            val sz = cfg.fontSize * l.scale; val x0 = xAt(l, a); val x1 = xAt(l, b)
            if (x1 > x0) out.add(RectF(x0, l.baseline - sz * 0.98f, x1, l.baseline + sz * 0.24f))
        }
        return out
    }

    private fun mark(c: Canvas, p: Page, ox: Float, oy: Float, h: Mark) {
        fill.color = pal.mark; val rs = rectsOf(p, h.start, h.end)
        for (r in rs) c.drawRect(ox + r.left, oy + r.top, ox + r.right, oy + r.bottom, fill)
        // 有批注的划线在末尾加一个小圆点
        if (h.note.isNotEmpty() && h.end <= p.end && rs.isNotEmpty()) { val r = rs.last(); fill.color = pal.acc; c.drawCircle(ox + r.right + cfg.fontSize * 0.1f, oy + r.top + cfg.fontSize * 0.06f, cfg.fontSize * 0.1f, fill) }
    }

    // ---------- 图片 ----------

    /** 整页图片。漫画和固定版式书撑满屏幕,封面这类单独成章的图四周略留白,正文里的大图给页脚让出位置。 */
    private fun full(c: Canvas, i: PageImage, sp: Spread) {
        val alone = sp.unit.section.length <= 1; val fixed = alone && book.spine[sp.unit.spine].fixed
        val maxW = if (fixed) geo.w.toFloat() else geo.w - 2 * 64f * geo.u
        val maxH = if (fixed) geo.h.toFloat() else if (alone) geo.h - 2 * 44 * geo.u else cfg.height + 40 * geo.u
        val ar = i.img.w.toFloat() / i.img.h
        var w = maxW; var h = w / ar; if (h > maxH) { h = maxH; w = h * ar }
        val lim = i.img.w * 4f * geo.u; if (w > lim) { w = lim; h = w / ar }
        image(c, i, (geo.w - w) / 2, (geo.h - h) / 2, w, h)
    }

    private val dst = RectF()
    private fun image(c: Canvas, i: PageImage, x: Float, y: Float, w: Float, h: Float) {
        dst.set(x, y, x + w, y + h)
        val b = images.get(i.img.src, w.toInt(), h.toInt())
        if (b == null) {
            fill.color = Theme.mix(pal.bg, pal.ink, 0.07f); c.drawRect(dst, fill)
            val s = i.img.alt?.takeIf { it.isNotBlank() } ?: "图片无法显示"
            if (h > cfg.fontSize) { rubyPaint.textSize = minOf(cfg.fontSize * 0.6f, h * 0.5f); rubyPaint.color = pal.sub; val tw = rubyPaint.measureText(s); if (tw < w) c.drawText(s, x + (w - tw) / 2, y + h / 2 + rubyPaint.textSize * 0.36f, rubyPaint) }
            return
        }
        pic.colorFilter = null; pic.xfermode = null
        if (b.art) { if (pal.dark) pic.colorFilter = invert() else pic.xfermode = PorterDuffXfermode(PorterDuff.Mode.MULTIPLY) }
        else if (pal.dark) pic.colorFilter = dimmer
        c.drawBitmap(b.bmp, null, dst, pic)
    }

    private val dimmer = ColorMatrixColorFilter(ColorMatrix().apply { setScale(0.82f, 0.82f, 0.82f, 1f) })
    /** 夜间把白底黑线的插图反过来：白变底色，黑变墨色。 */
    private fun invert(): ColorFilter {
        val m = FloatArray(20)
        for (k in 0..2) {
            val sh = 16 - 8 * k; val bg = ((pal.bg ushr sh) and 255).toFloat(); val ink = ((pal.ink ushr sh) and 255).toFloat(); val q = (bg - ink) / 255f
            m[k * 5] = 0.299f * q; m[k * 5 + 1] = 0.587f * q; m[k * 5 + 2] = 0.114f * q; m[k * 5 + 4] = ink
        }
        m[18] = 1f
        return ColorMatrixColorFilter(m)
    }
}

/** 书内图片的解码与缓存。 */
class ImageStore(private val book: EpubBook) {
    /** [art] 为真表示白底（或透明底）的线稿、公式、造字图，可以随配色变化。 */
    class Pic(val bmp: Bitmap, val art: Boolean)

    private val cache = object : LruCache<String, Pic>(28 shl 20) { override fun sizeOf(k: String, v: Pic) = v.bmp.byteCount }
    private val bad = HashSet<String>()

    @Synchronized fun get(path: String, w: Int, h: Int): Pic? {
        if (path in bad || w <= 0 || h <= 0) return null
        val o = BitmapFactory.Options()
        val size = book.imageSize(path); val iw = (size ushr 32).toInt(); var s = 1
        while (iw / (s * 2) >= w) s *= 2
        val key = "$path/$s"; cache.get(key)?.let { return it }
        return try {
            o.inSampleSize = s; o.inPreferredConfig = Bitmap.Config.ARGB_8888
            val b = book.open(path)?.use { BitmapFactory.decodeStream(it.buffered(32768), null, o) }
            if (b == null) { bad.add(path); null } else Pic(b, art(b)).also { cache.put(key, it) }
        } catch (e: Throwable) { Logs.e("图片解码失败 $path", e); bad.add(path); null }
    }
    @Synchronized fun clear() = cache.evictAll()

    private fun art(b: Bitmap): Boolean {
        var white = 0; var clear = 0; var color = 0; var dark = 0; var n = 0
        val gx = 18; val gy = 18
        for (j in 0 until gy) for (i in 0 until gx) {
            val c = b.getPixel((i * (b.width - 1)) / (gx - 1), (j * (b.height - 1)) / (gy - 1)); n++
            if ((c ushr 24) < 40) { clear++; continue }
            val r = (c ushr 16) and 255; val g = (c ushr 8) and 255; val bl = c and 255
            if (maxOf(r, g, bl) - minOf(r, g, bl) > 40) color++
            if (r > 232 && g > 232 && bl > 225) white++ else if (r + g + bl < 240) dark++
        }
        return color * 20 <= n && (white * 100 >= (n - clear) * 62 && white > 0 || clear * 2 > n && dark > 0 && dark >= (n - clear) / 2)
    }
}
