package app.dengxia.reader

import android.app.Application
import android.os.Handler
import android.os.Looper
import android.os.Process
import app.dengxia.reader.data.Library
import app.dengxia.reader.data.Prefs
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class App : Application() {
    companion object {
        lateinit var ctx: App private set
        val main = Handler(Looper.getMainLooper())
        /** 数据库写入、封面读取等零碎后台工作。 */
        val io: ExecutorService = Executors.newFixedThreadPool(2) { r -> Thread({ Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND); r.run() }, "io") }
        /** 必须按顺序执行的写入。 */
        val writer: ExecutorService = Executors.newSingleThreadExecutor { r -> Thread({ Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND); r.run() }, "writer") }

        fun ui(f: () -> Unit) { main.post(f) }
        fun write(f: () -> Unit) { writer.execute { try { f() } catch (e: Throwable) { Logs.e("后台写入失败", e) } } }
        fun bg(f: () -> Unit) { io.execute { try { f() } catch (e: Throwable) { Logs.e("后台任务失败", e) } } }
    }

    override fun onCreate() {
        super.onCreate()
        ctx = this
        Logs.init(this)
        Prefs.init(this)
        Library.init(this)
    }
}
