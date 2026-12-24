package app.dengxia.reader.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import app.dengxia.reader.App
import app.dengxia.reader.data.Prefs

enum class K { UP, DOWN, LEFT, RIGHT, OK, OK_LONG, BACK, MENU, NEXT, PREV, CH_NEXT, CH_PREV, PLAY, DEL, CHAR }

/** 一次按键。repeat 为按住不放时的重复次数。 */
class Key(val k: K, val repeat: Int = 0, val ch: Char = '\u0000')

/** 随时间变化的数值，到达目标后停止。只在界面线程使用。 */
class Anim(private val stage: Stage, @JvmField var v: Float = 0f) {
    private var from = 0f; private var t0 = 0L; private var dur = 0L; private var end: (() -> Unit)? = null
    var target = v; private set
    var running = false; private set

    fun to(x: Float, ms: Long, onEnd: (() -> Unit)? = null) {
        if (ms <= 0) { set(x); onEnd?.invoke(); return }
        from = v; target = x; dur = ms; t0 = SystemClock.uptimeMillis(); end = onEnd; running = true; stage.track(this)
    }
    fun set(x: Float) { v = x; target = x; running = false; end = null; stage.invalidate() }
    fun step(now: Long) {
        if (!running) return
        val t = ((now - t0).toFloat() / dur).coerceIn(0f, 1f); val e = 1 - (1 - t) * (1 - t) * (1 - t)
        v = from + (target - from) * e
        if (t >= 1f) { v = target; running = false; val f = end; end = null; f?.invoke() }
    }
}

/** 一层界面。坐标用 1920×1080 的设计尺寸，实际绘制时统一缩放。 */
abstract class Layer(@JvmField val stage: Stage) {
    /** 盖住下面所有内容。 */
    open val opaque get() = true
    /** 需要区分短按和长按确定键。 */
    open val longOk get() = false
    /** 正在输入文字：字母、数字、空格按原样送进来。 */
    open val typing get() = false
    /** 音量键可以用来翻页。 */
    open val volumeKeys get() = false
    open val enterMs get() = 160L
    open val exitMs get() = 120L
    @JvmField val vis = Anim(stage, 0f)
    @JvmField var closing = false
    val W get() = stage.W
    val H get() = 1080f
    val p get() = Theme.p

    private class Hit(val l: Float, val t: Float, val r: Float, val b: Float, val f: () -> Unit)
    private val hits = ArrayList<Hit>()
    /** 登记一块可点区域，供触摸和鼠标使用。 */
    fun hit(l: Float, t: Float, r: Float, b: Float, f: () -> Unit) { hits.add(Hit(l, t, r, b, f)) }
    fun render(c: Canvas) { hits.clear(); draw(c) }
    open fun tap(x: Float, y: Float) { hits.lastOrNull { x >= it.l && x <= it.r && y >= it.t && y <= it.b }?.f?.invoke() ?: miss() }
    /** 点在空白处。 */
    open fun miss() {}
    open fun wheel(dir: Int) { key(Key(if (dir > 0) K.DOWN else K.UP)) }
    open fun swipe(dir: Int) { key(Key(if (dir > 0) K.RIGHT else K.LEFT)) }

    open fun onShow() {}
    open fun onHide() {}
    /** 上层关闭、自己重新成为最上层。 */
    open fun onBack() {}
    open fun onTheme() {}
    open fun onPause() {}
    open fun onResume() {}
    abstract fun draw(c: Canvas)
    abstract fun key(e: Key): Boolean

    fun redraw() = stage.invalidate()
    fun close() = stage.pop(this)
}

/** 唯一的视图：自绘全部界面，管理各层的叠放、动画和按键。 */
class Stage(ctx: Context) : View(ctx) {
    private val layers = ArrayList<Layer>()
    private val anims = ArrayList<Anim>()
    var s = 1f; private set
    var W = 1920f; private set
    private var sized = false; private var ready = false
    /** 画面铺好以前交代的事，按先后排队。只留最后一件的话，应用被系统结束后再打开时，书架会建不起来，一片空白。 */
    private val waiting = ArrayList<() -> Unit>()
    var onEmpty: (() -> Unit)? = null

    init { isFocusable = true; isFocusableInTouchMode = true; keepScreenOn = true; defaultFocusHighlightEnabled = false }

    val top: Layer? get() = layers.lastOrNull { !it.closing }
    fun find(f: (Layer) -> Boolean): Layer? = layers.lastOrNull { !it.closing && f(it) }
    val depth get() = layers.count { !it.closing }

    fun whenReady(f: () -> Unit) { if (ready) f() else waiting.add(f) }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        if (w <= 0 || h <= 0) return
        s = h / 1080f; W = w / s
        if (!sized) { sized = true; App.main.post { ready = true; val l = waiting.toList(); waiting.clear(); for (f in l) f() } } else for (l in layers) l.onTheme()
    }

    fun push(l: Layer, animate: Boolean = true) {
        layers.add(l); l.closing = false
        if (toast != null) { removeCallbacks(hideToast); toastVis.to(0f, 80) { toast = null } }
        if (animate) { l.vis.v = 0f; l.vis.to(1f, l.enterMs) } else l.vis.set(1f)
        l.onShow(); invalidate()
    }

    fun pop(l: Layer, animate: Boolean = true) {
        if (l.closing || l !in layers) return
        l.closing = true; l.onHide()
        if (animate) l.vis.to(0f, l.exitMs) { layers.remove(l) } else { layers.remove(l) }
        val t = top; if (t == null) onEmpty?.invoke() else t.onBack()
        invalidate()
    }

    /** 回到最底下的一层(书架)。 */
    fun home() { while (layers.size > 1) { val t = top ?: return; if (t === layers[0]) return; pop(t, false) } }

    /** 换掉最上层之上的所有层。 */
    fun popTo(l: Layer) { while (true) { val t = top ?: return; if (t === l) return; pop(t, false) } }

    fun track(a: Anim) { if (a !in anims) anims.add(a); invalidate() }

    fun themeChanged() { for (l in layers) l.onTheme(); applyFilter(); invalidate() }
    fun eachLayer(f: (Layer) -> Unit) { for (l in layers.toList()) f(l) }

    // ---------- 调暗与暖色 ----------

    private var filterKey = -1
    /** 整个画面统一过一遍颜色矩阵：调暗按比例压低亮度，暖色减少蓝绿成分。 */
    fun applyFilter() {
        val key = Prefs.dim * 1000 + Prefs.warm
        if (key == filterKey) return
        filterKey = key
        if (key == 0) { setLayerType(LAYER_TYPE_NONE, null); return }
        val d = 1f - Prefs.dim / 100f; val w = Prefs.warm / 100f
        val m = ColorMatrix(); m.setScale(d, d * (1 - 0.18f * w), d * (1 - 0.48f * w), 1f)
        setLayerType(LAYER_TYPE_HARDWARE, Paint().apply { colorFilter = ColorMatrixColorFilter(m) })
    }

    // ---------- 绘制 ----------

    override fun onDraw(c: Canvas) {
        val now = SystemClock.uptimeMillis()
        if (anims.isNotEmpty()) { for (a in anims.toList()) a.step(now); anims.removeAll { !it.running } }
        val n = c.save(); c.scale(s, s)
        var base = 0
        for (i in layers.indices.reversed()) { val l = layers[i]; if (l.opaque && !l.closing && l.vis.v >= 1f) { base = i; break } }
        if (layers.isEmpty()) c.drawColor(Theme.p.bg)
        for (i in base until layers.size) {
            val l = layers[i]
            // 整屏的层淡入淡出；面板类的层自己处理进出场
            if (l.opaque && l.vis.v < 1f && layers.size > 1) { val k = c.saveLayerAlpha(0f, 0f, W, 1080f, (l.vis.v * 255).toInt()); l.render(c); c.restoreToCount(k) } else l.render(c)
        }
        drawToast(c)
        c.restoreToCount(n)
        if (anims.isNotEmpty()) postInvalidateOnAnimation()
    }

    // ---------- 提示条 ----------

    private var toast: String? = null
    private val toastVis = Anim(this, 0f)
    private val hideToast = Runnable { toastVis.to(0f, 200) { toast = null } }
    fun toast(s: String, ms: Long = 2200) { toast = s; toastVis.to(1f, 140); removeCallbacks(hideToast); postDelayed(hideToast, ms); invalidate() }
    private fun drawToast(c: Canvas) {
        val t = toast ?: return; val a = toastVis.v; if (a <= 0f) return
        val w = minOf(T.width(t, 28f, 500), W - 400f) + 80f; val y = 930f
        T.pill(c, (W - w) / 2, y - 36f, (W + w) / 2, y + 36f, Theme.alpha(Theme.p.acc, a))
        T.text(c, t, W / 2, y + 28f * .38f, 28f, Theme.alpha(Theme.p.onAcc, a), 500, 1, W - 400f)
    }

    // ---------- 输入 ----------

    /** 系统收到最近一次按键的时刻。 */
    var keyAt = 0L

    fun key(e: Key): Boolean {
        val t = top ?: return false
        if (t.key(e)) { invalidate(); return true }
        if (e.k == K.BACK && e.repeat == 0) { t.close(); return true }
        return false
    }

    private var downX = 0f; private var downY = 0f
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = e.x; downY = e.y }
            MotionEvent.ACTION_UP -> {
                val dx = e.x - downX; val dy = e.y - downY; val t = top ?: return true
                if (Math.abs(dx) > 120 * s && Math.abs(dx) > Math.abs(dy) * 1.5f) t.swipe(if (dx < 0) 1 else -1)
                else if (Math.abs(dy) > 120 * s) t.wheel(if (dy < 0) 1 else -1)
                else t.tap(e.x / s, e.y / s)
                invalidate()
            }
        }
        return true
    }
    override fun onGenericMotionEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_SCROLL) { top?.wheel(if (e.getAxisValue(MotionEvent.AXIS_VSCROLL) < 0) 1 else -1); invalidate(); return true }
        return super.onGenericMotionEvent(e)
    }
}
