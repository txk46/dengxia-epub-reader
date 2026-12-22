package app.dengxia.reader.reader

import android.os.Debug
import android.os.SystemClock
import app.dengxia.reader.Logs

/** 记下按键到新画面的耗时和动画帧率，写进诊断日志，方便在真机上查快慢。 */
class TurnMeter {
    private val ms = IntArray(100); private var n = 0; private var at = 0L; private var fresh = false
    private var from = 0L; private var last = 0L; private var frames = 0; private var sumF = 0; private var sumT = 0L

    val full get() = n >= ms.size

    /** 按下翻页键。[t] 是系统收到按键的时刻。 */
    fun start(t: Long) { at = if (t > 0) t else SystemClock.uptimeMillis() }
    /** 新的一页已经就位，等下一次绘制。 */
    fun ready() { fresh = true }

    fun drawn(moving: Boolean) {
        val now = SystemClock.uptimeMillis()
        if (fresh) {
            fresh = false
            if (at > 0 && n < ms.size) ms[n++] = (now - at).toInt()
            at = 0; from = now; last = now; frames = 0
        } else if (moving && from > 0) { frames++; last = now }
        if (!moving && from > 0) { if (frames >= 3) { sumF += frames; sumT += last - from }; from = 0 }
    }

    fun report(id: Long) {
        if (n == 0) return
        val s = ms.copyOf(n); s.sort(); val rt = Runtime.getRuntime()
        Logs.i("翻页 $id：$n 次，按键到出画面 中位 ${s[n / 2]}ms 最慢 ${s[n - 1]}ms" + (if (sumT > 0) "，动画每秒 ${sumF * 1000 / sumT} 帧" else "") +
            "，内存 ${(rt.totalMemory() - rt.freeMemory()) shr 20}+${Debug.getNativeHeapAllocatedSize() shr 20}MB")
        n = 0; sumF = 0; sumT = 0
    }
}
