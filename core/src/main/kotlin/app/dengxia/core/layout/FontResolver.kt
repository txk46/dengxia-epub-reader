package app.dengxia.core.layout

import app.dengxia.core.html.*
import java.util.IdentityHashMap

/** 文字样式 → 实际字体规格。排版与绘制各持一个实例(不跨线程共享),规则一致。 */
class FontResolver(private val cfg: LayoutConfig, private val metrics: BookMetrics) {
    private data class Key(val cjk: Boolean, val family: String?, val weight: Int, val italic: Boolean, val mono: Boolean, val size: Float)
    private val specs = HashMap<Key, FontSpec>()
    private class Slot(val heading: Boolean, val scale: Float) { var cjk: FontSpec? = null; var latin: FontSpec? = null; var next: Slot? = null }
    private val byStyle = IdentityHashMap<TextStyle, Slot>()

    /** 像素字号。统一排版时,接近正文的字号归一,标题和小字限制在合适范围。 */
    fun size(st: TextStyle, heading: Boolean): Float {
        var r = st.size / metrics.bodySize
        if (cfg.publisher) r = r.coerceIn(0.5f, 3f)
        else if (st.shift != 0) r = r.coerceIn(0.56f, 0.8f)
        else if (r in 0.9f..1.1f) r = 1f
        else if (r > 1f) r = (1f + (r - 1f) * 0.75f).coerceAtMost(if (heading) 1.8f else 1.55f)
        else r = r.coerceAtLeast(0.76f)
        return cfg.fontSize * r
    }

    fun font(st: TextStyle, cjk: Boolean, heading: Boolean, scale: Float = 1f): FontSpec {
        var s = byStyle[st]
        while (s != null && (s.heading != heading || s.scale != scale)) s = s.next
        if (s == null) {
            if (byStyle.size > 600) byStyle.clear()
            s = Slot(heading, scale); s.next = byStyle[st]; byStyle[st] = s
        }
        (if (cjk) s.cjk else s.latin)?.let { return it }
        val w = (cfg.weight + (st.weight - 400)).coerceIn(100, 900)
        val k = Key(cjk, if (cfg.embeddedFonts) st.family else null, w, st.italic, st.mono, size(st, heading) * scale)
        val f = specs.getOrPut(k) { FontSpec(k.cjk, k.family, k.weight, k.italic, k.mono, k.size) }
        if (cjk) s.cjk = f else s.latin = f
        return f
    }
}
