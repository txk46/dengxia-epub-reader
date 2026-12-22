package app.dengxia.reader

import android.content.Context
import android.os.Build
import android.os.Process
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 自带的运行日志。有些投影仪系统会裁剪 logcat,所以错误和崩溃都写到应用自己的文件里，
 * 可以在传书网页上下载。只记录运行情况，不含书籍内容。
 */
object Logs {
    private lateinit var dir: File
    private val fmt = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)
    private const val MAX = 400_000L

    val file get() = File(dir, "log.txt")
    private val old get() = File(dir, "log-old.txt")

    fun init(ctx: Context) {
        dir = File(ctx.filesDir, "log").apply { mkdirs() }
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try { write("崩溃 线程=${t.name}\n" + Log.getStackTraceString(e)) } catch (_: Throwable) {}
            if (prev != null) prev.uncaughtException(t, e) else Process.killProcess(Process.myPid())
        }
        i("启动 ${BuildConfig.VERSION_NAME}(${BuildConfig.VERSION_CODE}) 安卓 ${Build.VERSION.RELEASE}(API ${Build.VERSION.SDK_INT}) ${Build.MANUFACTURER} ${Build.MODEL} 内存上限 ${Runtime.getRuntime().maxMemory() shr 20}MB 核心 ${Runtime.getRuntime().availableProcessors()}")
    }

    fun i(s: String) { Log.i("dengxia", s); try { write(s) } catch (_: Throwable) {} }
    fun e(s: String, e: Throwable? = null) { Log.e("dengxia", s, e); try { write("错误 $s" + if (e != null) "\n" + Log.getStackTraceString(e) else "") } catch (_: Throwable) {} }

    @Synchronized private fun write(s: String) {
        if (file.length() > MAX) { old.delete(); file.renameTo(old) }
        file.appendText(fmt.format(Date()) + " " + s + "\n")
    }

    @Synchronized fun text(): String = (if (old.exists()) old.readText() else "") + (if (file.exists()) file.readText() else "")
}
