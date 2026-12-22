package app.dengxia.reader.ui

import app.dengxia.reader.data.Prefs
import java.util.Calendar

/** 一套配色。书架、菜单、阅读页共用。 */
class Palette(
    val id: String, val name: String, val dark: Boolean,
    val bg: Int, val ink: Int, val sub: Int, val line: Int, val acc: Int, val onAcc: Int, val panel: Int,
    /** 划线底色。 */ val mark: Int,
)

object Theme {
    private fun c(v: Long) = v.toInt()
    val all = listOf(
        Palette("white", "极简白", false, c(0xFFFAFAF8), c(0xFF1A1A1A), c(0xFF757575), c(0xFFDCDCD8), c(0xFF1A1A1A), c(0xFFFFFFFF), c(0xFFFFFFFF), c(0xFFE3E3DE)),
        Palette("paper", "暖纸", false, c(0xFFF3EBDC), c(0xFF3A3027), c(0xFF85745F), c(0xFFDACDB6), c(0xFF6B4A2B), c(0xFFFFF9EE), c(0xFFFBF6EB), c(0xFFE6D3AE)),
        Palette("green", "豆沙绿", false, c(0xFFDCE8D6), c(0xFF24301F), c(0xFF5E6F57), c(0xFFBFD0B6), c(0xFF2F4A28), c(0xFFF4FAF0), c(0xFFE9F2E4), c(0xFFBBD6AC)),
        Palette("gray", "浅灰", false, c(0xFFE6E6E4), c(0xFF222222), c(0xFF6A6A6A), c(0xFFC9C9C6), c(0xFF222222), c(0xFFFFFFFF), c(0xFFF1F1EF), c(0xFFCDCDC8)),
        Palette("night", "夜读褐", true, c(0xFF1C1815), c(0xFFCFC2AC), c(0xFF95866F), c(0xFF3D352D), c(0xFFD9A05B), c(0xFF241B12), c(0xFF2A2420), c(0xFF4E3F2A)),
        Palette("black", "纯黑", true, c(0xFF000000), c(0xFFB8B8B8), c(0xFF7C7C7C), c(0xFF303030), c(0xFFD6D6D6), c(0xFF000000), c(0xFF151515), c(0xFF38383A)),
    )
    fun of(id: String) = all.firstOrNull { it.id == id } ?: all[0]

    /** 当前配色。每次重绘都会读，所以做成字段。 */
    var p: Palette = all[0]; private set

    fun isNight(): Boolean {
        val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY); val a = Prefs.dayFrom; val b = Prefs.nightFrom
        return if (a < b) h < a || h >= b else h in b until a
    }

    /** 重新计算当前配色，变了返回 true。 */
    fun refresh(): Boolean {
        val n = of(if (Prefs.autoNight && isNight()) Prefs.nightPalette else Prefs.palette)
        if (n === p) return false
        p = n; return true
    }

    /** 选定一套配色：自动日夜开启时，改的是当前时段用的那套。 */
    fun choose(id: String) { if (Prefs.autoNight && isNight()) Prefs.nightPalette = id else Prefs.palette = id; refresh() }

    fun alpha(color: Int, a: Float) = (color and 0xFFFFFF) or ((a.coerceIn(0f, 1f) * (color ushr 24)).toInt() shl 24)
    fun mix(a: Int, b: Int, t: Float): Int {
        fun f(s: Int) = (((a ushr s) and 255) + (((b ushr s) and 255) - ((a ushr s) and 255)) * t).toInt().coerceIn(0, 255)
        return (f(24) shl 24) or (f(16) shl 16) or (f(8) shl 8) or f(0)
    }
}
