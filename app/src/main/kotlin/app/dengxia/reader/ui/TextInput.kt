package app.dengxia.reader.ui

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import app.dengxia.reader.reader.Faces

/** 用系统输入法输入一段文字。 */
object TextInput {
    fun ask(stage: Stage, title: String, init: String, done: (String) -> Unit) {
        val ctx = stage.context; val p = Theme.p; val s = stage.s
        fun px(v: Float) = (v * s).toInt()
        val d = Dialog(ctx); d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val box = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(px(56f), px(34f), px(56f), px(32f)); background = GradientDrawable().apply { setColor(p.panel); cornerRadius = 24 * s } }
        box.addView(TextView(ctx).apply { text = title; setTextColor(p.ink); typeface = Faces.ui(700); setTextSize(TypedValue.COMPLEX_UNIT_PX, 36 * s) })
        val ed = EditText(ctx).apply {
            setText(init); setSelection(init.length); setTextColor(p.ink); setHintTextColor(p.sub); typeface = Faces.ui(400); setTextSize(TypedValue.COMPLEX_UNIT_PX, 32 * s); inputType = InputType.TYPE_CLASS_TEXT; maxLines = 3
            imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN
            background = GradientDrawable().apply { setColor(Color.TRANSPARENT); setStroke(px(2f), p.line); cornerRadius = 14 * s }; setPadding(px(24f), px(20f), px(24f), px(20f))
        }
        box.addView(ed, LinearLayout.LayoutParams(px(900f), ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = px(20f); bottomMargin = px(20f) })
        val row = LinearLayout(ctx).apply { gravity = Gravity.END }
        fun btn(t: String, f: () -> Unit) = TextView(ctx).apply {
            text = t; isFocusable = true; isFocusableInTouchMode = false; gravity = Gravity.CENTER; typeface = Faces.ui(500); setTextSize(TypedValue.COMPLEX_UNIT_PX, 28 * s); setPadding(px(44f), px(14f), px(44f), px(14f))
            background = StateListDrawable().apply { addState(intArrayOf(android.R.attr.state_focused), GradientDrawable().apply { setColor(p.acc); cornerRadius = 40 * s }); addState(intArrayOf(), GradientDrawable().apply { setColor(Color.TRANSPARENT); setStroke(px(1.5f), p.line); cornerRadius = 40 * s }) }
            setTextColor(android.content.res.ColorStateList(arrayOf(intArrayOf(android.R.attr.state_focused), intArrayOf()), intArrayOf(p.onAcc, p.ink))); setOnClickListener { f() }
        }
        // 有的系统关掉输入框后键盘还留在画面上,要自己收
        val imm = ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        fun shut() { imm.hideSoftInputFromWindow(ed.windowToken, 0); d.dismiss() }
        d.setOnDismissListener { imm.hideSoftInputFromWindow(stage.windowToken, 0); stage.requestFocus(); stage.invalidate() }
        var sent = false
        fun submit() { if (!sent) { sent = true; shut(); done(ed.text.toString()); stage.invalidate() } }
        row.addView(btn("确定") { submit() }); row.addView(btn("取消") { shut() }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { leftMargin = px(20f) })
        box.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        ed.setOnEditorActionListener { _, a, ev -> if (a == EditorInfo.IME_ACTION_DONE || ev?.keyCode == KeyEvent.KEYCODE_ENTER && ev.action == KeyEvent.ACTION_DOWN) { submit(); true } else false }
        d.setContentView(box)
        d.window?.apply { setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)); setGravity(Gravity.TOP or Gravity.CENTER_HORIZONTAL); attributes = attributes.apply { y = px(36f); dimAmount = .35f }; setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING) }
        d.show(); ed.requestFocus()
    }
}
