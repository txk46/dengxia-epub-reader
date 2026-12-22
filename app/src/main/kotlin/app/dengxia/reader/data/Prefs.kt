package app.dengxia.reader.data

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONObject
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

/** 全部设置项。遥控器改动即时生效并保存。 */
object Prefs {
    lateinit var sp: SharedPreferences private set
    fun init(c: Context) { sp = c.getSharedPreferences("settings", Context.MODE_PRIVATE) }

    private class P<T>(val key: String, val def: T) : ReadWriteProperty<Any?, T> {
        @Suppress("UNCHECKED_CAST")
        override fun getValue(thisRef: Any?, property: KProperty<*>): T = when (def) {
            is Int -> sp.getInt(key, def); is Boolean -> sp.getBoolean(key, def); is Long -> sp.getLong(key, def); is Float -> sp.getFloat(key, def); else -> sp.getString(key, def as String)
        } as T
        override fun setValue(thisRef: Any?, property: KProperty<*>, value: T) {
            val e = sp.edit()
            when (value) { is Int -> e.putInt(key, value); is Boolean -> e.putBoolean(key, value); is Long -> e.putLong(key, value); is Float -> e.putFloat(key, value); else -> e.putString(key, value as String) }
            e.apply()
        }
    }

    val SIZES = intArrayOf(24, 26, 28, 30, 32, 34, 36, 38, 40, 43, 46, 50, 54, 58, 63, 68, 74, 80, 88, 96)
    val LINES = floatArrayOf(1.35f, 1.45f, 1.55f, 1.65f, 1.75f, 1.85f, 1.95f, 2.1f, 2.3f, 2.5f)
    val GAPS = floatArrayOf(0f, 0.2f, 0.35f, 0.5f, 0.75f, 1f, 1.5f)
    val WEIGHTS = intArrayOf(300, 350, 400, 450, 500, 600)

    // 版式
    var size by P("size", 40)
    var weight by P("weight", 400)
    var line by P("line", 1.75f)
    var gap by P("gap", 0.35f)
    var margin by P("margin", 1)
    var indent by P("indent", 0)
    var justify by P("justify", true)
    var double by P("double", true)
    var publisher by P("publisher", false)
    var cjkFont by P("cjkFont", "sans")
    var latinFont by P("latinFont", "auto")
    var anim by P("anim", 1)
    var footer by P("footer", 1)           // 0 不显示 1 页码 2 百分比 3 本章剩余
    var clock by P("clock", false)

    // 配色
    var palette by P("palette", "white")
    var nightPalette by P("nightPalette", "night")
    var autoNight by P("autoNight", false)
    var dayFrom by P("dayFrom", 7)
    var nightFrom by P("nightFrom", 20)
    var dim by P("dim", 0)                 // 0–70
    var warm by P("warm", 0)               // 0–100

    // 按键与行为
    var upDown by P("upDown", 0)           // 0 翻页 1 跳章节 2 调字号
    var volumeTurn by P("volumeTurn", false)
    var resume by P("resume", false)
    var autoSpeed by P("autoSpeed", 350)   // 字/分钟
    var sleepMin by P("sleepMin", 30)

    // 状态
    var onboarded by P("onboarded", false)
    var filter by P("filter", 0)
    var sort by P("sort", 0)
    var lastBook by P("lastBook", -1L)
    var hintKeys by P("hintKeys", 0)

    private val TRANSIENT = setOf("lastBook", "onboarded", "hintKeys")
    fun toJson(): JSONObject { val o = JSONObject(); for ((k, v) in sp.all) if (k !in TRANSIENT) o.put(k, v); return o }
    fun fromJson(o: JSONObject) {
        val e = sp.edit()
        for (k in o.keys()) {
            if (k in TRANSIENT) continue
            when (val cur = sp.all[k] ?: defaults[k]) {
                is Int -> e.putInt(k, o.optInt(k, cur)); is Boolean -> e.putBoolean(k, o.optBoolean(k, cur)); is Float -> e.putFloat(k, o.optDouble(k, cur.toDouble()).toFloat())
                is Long -> e.putLong(k, o.optLong(k, cur)); is String -> e.putString(k, o.optString(k, cur)); else -> {}
            }
        }
        e.apply()
    }
    private val defaults: Map<String, Any> = mapOf("size" to 40, "weight" to 400, "line" to 1.75f, "gap" to 0.35f, "margin" to 1, "indent" to 0, "justify" to true, "double" to true, "publisher" to false, "cjkFont" to "sans", "latinFont" to "auto", "anim" to 1,
        "footer" to 1, "clock" to false, "palette" to "white", "nightPalette" to "night", "autoNight" to false, "dayFrom" to 7, "nightFrom" to 20, "dim" to 0, "warm" to 0, "upDown" to 0, "volumeTurn" to false, "resume" to false, "autoSpeed" to 350, "sleepMin" to 30, "filter" to 0, "sort" to 0)
}
