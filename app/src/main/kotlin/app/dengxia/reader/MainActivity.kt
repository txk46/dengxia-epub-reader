package app.dengxia.reader

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import app.dengxia.core.epub.BookException
import app.dengxia.reader.data.Importer
import app.dengxia.reader.data.Library
import app.dengxia.reader.data.Prefs
import app.dengxia.reader.reader.ReaderLayer
import app.dengxia.reader.shelf.Covers
import app.dengxia.reader.shelf.NoticeLayer
import app.dengxia.reader.shelf.OnboardingLayer
import app.dengxia.reader.shelf.ShelfLayer
import app.dengxia.reader.ui.*
import java.io.File

/** 唯一的活动：承载自绘界面，翻译遥控器按键。 */
class MainActivity : Activity() {
    lateinit var stage: Stage private set
    private lateinit var shelf: ShelfLayer

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        if (Build.VERSION.SDK_INT >= 28) window.attributes = window.attributes.apply { layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES }
        Theme.refresh()
        stage = Stage(this); setContentView(stage); stage.requestFocus(); stage.applyFilter(); immersive()
        stage.onEmpty = { finish() }
        stage.whenReady {
            shelf = ShelfLayer(stage); stage.push(shelf, false)
            if (!handle(intent)) when {
                !Prefs.onboarded -> stage.push(OnboardingLayer(stage), false)
                Prefs.resume && Prefs.lastBook > 0 -> App.bg { val r = Library.get(Prefs.lastBook); if (r != null && r.path.exists()) App.ui { if (stage.top === shelf) stage.push(ReaderLayer(stage, r)) } }
            }
        }
    }

    override fun onNewIntent(i: Intent) { super.onNewIntent(i); setIntent(i); stage.whenReady { handle(i) } }

    /** 从文件管理器点开 EPUB:收进书库并直接打开。 */
    private fun handle(i: Intent?): Boolean {
        val u = i?.takeIf { it.action == Intent.ACTION_VIEW }?.data ?: return false
        i.action = null
        // 有的文件管理器只给文件路径，要先有存储权限才读得到
        if (u.scheme == "file" && checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            onPermission = { g -> if (g) open(u) else cannotOpen("没有读取存储的权限。可以在投影仪的系统设置里打开，或者改用无线传书。") }
            requestPermissions(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE), 7)
        } else open(u)
        return true
    }
    private fun cannotOpen(why: String) = stage.push(ConfirmLayer(stage, "打不开这个文件", why, listOf("知道了" to {})))
    private fun open(u: Uri) {
        val wait = NoticeLayer(stage, "正在打开…"); stage.push(wait)
        App.bg {
            try {
                val (f, name, temp) = fetch(u); val r = Importer.import(f, name, temp); val row = Library.get(r.id)
                App.ui { stage.pop(wait, false); stage.find { it is ReaderLayer }?.let { stage.popTo(shelf) }; if (row != null) stage.push(ReaderLayer(stage, row)) }
            } catch (e: Throwable) { Logs.e("打开外部文件失败 $u", e); App.ui { stage.pop(wait); cannotOpen((e as? BookException)?.message ?: "读取文件失败，可以改用传书或 U 盘导入。") } }
        }
    }
    private fun fetch(u: Uri): Triple<File, String, Boolean> {
        if (u.scheme == "file") { val f = File(u.path!!); if (f.canRead()) return Triple(f, f.name, false) }
        var name = "book.epub"
        try { contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) name = it.getString(0) ?: name } } catch (_: Exception) {}
        val t = File(Importer.tmpDir, "view-${System.nanoTime()}.epub")
        (contentResolver.openInputStream(u) ?: throw BookException("读不到这个文件")).use { a -> t.outputStream().use { a.copyTo(it, 1 shl 16) } }
        return Triple(t, name, true)
    }

    // ---------- 系统状态 ----------

    /** 打开应用的同时按了键，主窗口也可能以为自己没有焦点。开头几秒看几次，没有就重新要。 */
    private var front = false; private var tries = 0
    private val focus = object : Runnable { override fun run() { if (!front || tries++ >= 3 || TextInput.shown || window.decorView.hasWindowFocus()) return; Logs.i("窗口没接到焦点，重新要一次"); Focus.again(window); App.main.postDelayed(this, 1500) } }
    @Suppress("DEPRECATION")
    private fun immersive() { window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_STABLE }
    override fun onWindowFocusChanged(f: Boolean) { super.onWindowFocusChanged(f); if (f) { immersive(); downs.clear(); cancelLong() } }
    override fun onPause() { super.onPause(); front = false; if (::stage.isInitialized) stage.eachLayer { it.onPause() } }
    override fun onResume() { super.onResume(); front = true; tries = 0; App.main.removeCallbacks(focus); App.main.postDelayed(focus, 500); if (::stage.isInitialized) { if (Prefs.autoNight && Theme.refresh()) stage.themeChanged(); stage.eachLayer { it.onResume() } } }
    override fun onStop() { super.onStop(); Logs.i("进入后台") }
    override fun onDestroy() { TextInput.close(); if (::stage.isInitialized) stage.eachLayer { it.onHide() }; super.onDestroy() }
    override fun onConfigurationChanged(c: Configuration) { super.onConfigurationChanged(c) }
    override fun onTrimMemory(level: Int) { super.onTrimMemory(level); if (level >= TRIM_MEMORY_RUNNING_LOW && ::stage.isInitialized) { Logs.i("系统提示内存紧张 $level"); (stage.find { it is ReaderLayer } as ReaderLayer?)?.engine?.lowMemory(); if (level >= TRIM_MEMORY_BACKGROUND || level == TRIM_MEMORY_RUNNING_CRITICAL) Covers.trim() } }

    var onPermission: ((Boolean) -> Unit)? = null
    override fun onRequestPermissionsResult(code: Int, p: Array<out String>, r: IntArray) { val f = onPermission; onPermission = null; f?.invoke(r.isNotEmpty() && r[0] == 0) }

    // ---------- 按键 ----------

    /** 已经按下、等待抬起的键。没有按下记录的抬起一律忽略（比如关掉系统弹窗时漏过来的）。 */
    private val downs = HashSet<Int>()
    private val seen = HashSet<Int>()
    private var longFired = false
    private val longRun = Runnable { longFired = true; stage.key(Key(K.OK_LONG)) }
    private fun cancelLong() { App.main.removeCallbacks(longRun) }

    private fun map(code: Int, typing: Boolean): K? = when (code) {
        KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_SYSTEM_NAVIGATION_UP -> K.UP
        KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_SYSTEM_NAVIGATION_DOWN -> K.DOWN
        KeyEvent.KEYCODE_DPAD_LEFT -> K.LEFT
        KeyEvent.KEYCODE_DPAD_RIGHT -> K.RIGHT
        KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_BUTTON_SELECT -> K.OK
        KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_BUTTON_B -> K.BACK
        KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_SETTINGS, KeyEvent.KEYCODE_TV_CONTENTS_MENU, KeyEvent.KEYCODE_TV_MEDIA_CONTEXT_MENU, KeyEvent.KEYCODE_INFO, KeyEvent.KEYCODE_BUTTON_Y, KeyEvent.KEYCODE_BUTTON_START -> K.MENU
        KeyEvent.KEYCODE_PAGE_DOWN, KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, KeyEvent.KEYCODE_BUTTON_R1 -> K.NEXT
        KeyEvent.KEYCODE_PAGE_UP, KeyEvent.KEYCODE_MEDIA_PREVIOUS, KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.KEYCODE_BUTTON_L1 -> K.PREV
        KeyEvent.KEYCODE_CHANNEL_DOWN -> K.CH_NEXT
        KeyEvent.KEYCODE_CHANNEL_UP -> K.CH_PREV
        KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE -> K.PLAY
        KeyEvent.KEYCODE_DEL -> K.DEL
        KeyEvent.KEYCODE_SPACE -> if (typing) null else K.NEXT
        else -> null
    }

    override fun dispatchKeyEvent(ev: KeyEvent): Boolean {
        if (TextInput.shown) { downs.clear(); cancelLong(); return true }
        val top = stage.top ?: return super.dispatchKeyEvent(ev)
        val code = ev.keyCode; stage.keyAt = ev.eventTime
        // 每个键第一次按下时记一笔，用来确认遥控器上哪些键能传到应用；正在打字时不记
        if (ev.action == KeyEvent.ACTION_DOWN && !top.typing && seen.add(code)) Logs.i("首次按键 ${KeyEvent.keyCodeToString(code)} 扫描码 ${ev.scanCode}")
        if (code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN) {
            if (!Prefs.volumeTurn || !top.volumeKeys) return super.dispatchKeyEvent(ev)
            if (ev.action == KeyEvent.ACTION_DOWN) stage.key(Key(if (code == KeyEvent.KEYCODE_VOLUME_DOWN) K.NEXT else K.PREV, ev.repeatCount)); return true
        }
        val k = map(code, top.typing)
        if (k == null) {
            val ch = ev.unicodeChar.toChar()
            if (top.typing && ev.action == KeyEvent.ACTION_DOWN && (ch.isLetterOrDigit() || ch == ' ' || ch.code > 0x3400)) { stage.key(Key(K.CHAR, 0, ch)); return true }
            return super.dispatchKeyEvent(ev)
        }
        if (ev.action == KeyEvent.ACTION_DOWN) {
            if (ev.repeatCount == 0) downs.add(code) else if (code !in downs) return true
            if (k == K.OK) {
                if (ev.repeatCount > 0) { if (ev.isLongPress && top.longOk && !longFired) { cancelLong(); longRun.run() }; return true }
                longFired = false
                // 需要区分长短按的界面，短按在抬手时才算数
                if (top.longOk) { App.main.postDelayed(longRun, 520); return true }
                longFired = true; stage.key(Key(K.OK)); return true
            }
            stage.key(Key(k, ev.repeatCount)); return true
        }
        if (ev.action == KeyEvent.ACTION_UP) {
            if (!downs.remove(code)) return true
            if (k == K.OK) { cancelLong(); if (!longFired && !ev.isCanceled) { longFired = true; stage.key(Key(K.OK)) } }
            return true
        }
        return super.dispatchKeyEvent(ev)
    }
}
