package app.dengxia.bench

import app.dengxia.core.epub.EpubBook
import app.dengxia.core.html.*
import app.dengxia.core.layout.*
import java.awt.*
import java.awt.font.FontRenderContext
import java.awt.font.TextAttribute
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

/** 在电脑上测量和绘制,用来离线检查排版。 */
class AwtMeasurer(private val dir: File, private val serif: Boolean) : TextMeasurer {
    private val frc = FontRenderContext(null, true, true)
    private val cjk = Font.createFont(Font.TRUETYPE_FONT, File(dir, if (serif) "LXGWWenKaiScreen.ttf" else "NotoSansSC.ttf"))
    private val lat = Font.createFont(Font.TRUETYPE_FONT, File(dir, "Literata.ttf"))
    private val latI = Font.createFont(Font.TRUETYPE_FONT, File(dir, "Literata-Italic.ttf"))

    class F(val font: Font) { val w = FloatArray(65536) { -1f }; val lb = HashMap<Char, FloatArray>() }

    fun f(s: FontSpec): F = (s.tag as F?) ?: run {
        val base = if (s.cjk) cjk else if (s.italic) latI else lat
        var x = base.deriveFont(s.size)
        if (s.weight >= 600) x = x.deriveFont(mapOf(TextAttribute.WEIGHT to TextAttribute.WEIGHT_BOLD))
        F(x).also { s.tag = it }
    }

    override fun measure(text: CharArray, start: Int, end: Int, font: FontSpec, out: FloatArray, at: Int) {
        val f = f(font)
        for (i in start until end) {
            val c = text[i]
            out[at + i - start] = if (c.isLowSurrogate()) 0f else if (c.isHighSurrogate()) font.size else {
                if (f.w[c.code] < 0) f.w[c.code] = if (font.cjk && Cjk.isCjk(c)) font.size else f.font.createGlyphVector(frc, charArrayOf(c)).getGlyphMetrics(0).advance
                f.w[c.code]
            }
        }
    }
    private fun bear(c: Char, s: FontSpec) = f(s).lb.getOrPut(c) { val g = f(s).font.createGlyphVector(frc, charArrayOf(c)); val b = g.getGlyphMetrics(0).bounds2D; floatArrayOf(b.minX.toFloat(), g.getGlyphMetrics(0).advance - b.maxX.toFloat()) }
    override fun leftBlank(c: Char, font: FontSpec) = bear(c, font)[0]
    override fun rightBlank(c: Char, font: FontSpec) = bear(c, font)[1]
}

object Render {
    /** 生成双页展开图。 */
    fun spread(book: EpubBook, pages: List<Page>, first: Int, cfg: LayoutConfig, metrics: BookMetrics, m: AwtMeasurer, out: File, double: Boolean) {
        val im = BufferedImage(1920, 1080, BufferedImage.TYPE_INT_RGB); val g = im.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON); g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON)
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC); g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.color = Color(0xFAFAF8); g.fillRect(0, 0, 1920, 1080)
        val fonts = FontResolver(cfg, metrics)
        val cols = if (double) 2 else 1
        val colW = 1920f / cols; val top = (1080 - cfg.height) / 2
        for (k in 0 until cols) {
            val p = pages.getOrNull(first + k) ?: continue
            val ox = colW * k + (colW - cfg.width) / 2
            g.color = Color(0xEEEEEA); g.drawRect(ox.toInt(), top.toInt(), cfg.width.toInt(), cfg.height.toInt())
            for (r in p.rects) { g.color = when (r.kind) { PageRect.FILL -> Color(0xECECE6); PageRect.RULE -> Color(0xB0B0B0); else -> Color(0x9A9A9A) }; g.fill(java.awt.geom.Rectangle2D.Float(ox + r.x, top + r.y, r.w, r.h)) }
            for (i in p.images) { val b = runCatching { ImageIO.read(book.open(i.img.src)) }.getOrNull(); if (b != null) g.drawImage(b, (ox + i.x).toInt(), (top + i.y).toInt(), i.w.toInt(), i.h.toInt(), null) else { g.color = Color.PINK; g.fillRect((ox + i.x).toInt(), (top + i.y).toInt(), i.w.toInt(), i.h.toInt()) } }
            for (l in p.lines) {
                for (c in l.chunkAt.indices) {
                    val s = l.chunkAt[c]; var e = if (c + 1 < l.chunkAt.size) l.chunkAt[c + 1] else l.end
                    if (l.para.text[s] == OBJ) continue
                    while (e > s && (l.para.text[e - 1] == ' ' || l.para.text[e - 1] == '\n')) e--
                    val st = l.para.styleAt(s); val f = fonts.font(st, l.para.script!![s].toInt() == 0, l.para.heading > 0, l.scale)
                    g.font = m.f(f).font; g.color = if (st.inLink) Color(0x2F5D8A) else Color(0x1A1A1A)
                    val dy = if (st.shift == 1) -0.42f * f.size / 0.7f * 0.8f else if (st.shift == 2) 0.12f * f.size / 0.7f else 0f
                    g.drawString(String(l.para.text, s, e - s) + (if (l.hyphen && c == l.chunkAt.size - 1) "-" else ""), ox + l.chunkX[c], top + l.baseline + dy)
                }
                l.marker?.let { g.font = m.f(fonts.font(l.para.runStyle[0], false, false, l.scale)).font; g.color = Color(0x1A1A1A); g.drawString(it, ox + l.markerX, top + l.baseline) }
            }
        }
        g.dispose(); ImageIO.write(im, "png", out)
    }
}
