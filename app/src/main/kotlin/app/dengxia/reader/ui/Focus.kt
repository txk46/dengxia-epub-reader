package app.dengxia.reader.ui

import android.view.Window
import android.view.WindowManager.LayoutParams

/**
 * 安卓 9 的毛病：窗口建好以后、第一次排版之前要是就来了按键（比如确定键正好在这时抬起），
 * 它会以为自己没有焦点，从此什么键都收不到。办法是让系统重新给一次：先说不要焦点，排好版再说要。
 */
object Focus {
    private const val OFF = LayoutParams.FLAG_NOT_FOCUSABLE
    /** 新窗口显示之前叫一次。 */
    fun later(w: Window) { w.addFlags(OFF); w.decorView.post { w.clearFlags(OFF) } }
    /** 已经卡住的窗口，重新要一次。 */
    fun again(w: Window) { w.addFlags(OFF); w.decorView.postDelayed({ w.clearFlags(OFF) }, 120) }
}
