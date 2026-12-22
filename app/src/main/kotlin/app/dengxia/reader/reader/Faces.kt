package app.dengxia.reader.reader

import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.text.TextPaint
import app.dengxia.core.html.Cjk
import app.dengxia.core.layout.FontSpec
import app.dengxia.core.layout.TextMeasurer
import app.dengxia.reader.App
import app.dengxia.reader.Logs
import java.io.File

/**
 * 字体仓库。内置字体在安装包里不压缩存放，系统直接映射读取，不占多少内存。
 * 名称：sans 思源黑体、serif 思源宋体、kai 霞鹜文楷、literata 西文衬线，user:文件名 为用户上传的字体。
 */
object Faces {
    private val cache = HashMap<String, Typeface>()
    val userDir: File by lazy { File(App.ctx.filesDir, "fonts").apply { mkdirs() } }

    fun ui(weight: Int) = get("sans", weight)

    /** 能随字重变化的字体；其余字体靠描边加粗。 */
    fun variable(name: String) = name == "sans" || name == "serif" || name == "literata"

    @Synchronized fun get(name: String, weight: Int, italic: Boolean = false): Typeface {
        val w = if (variable(name)) weight.coerceIn(if (name == "serif") 200 else 100, 900) / 10 * 10 else 400
        return cache.getOrPut("$name/$w/$italic") {
            try {
                when {
                    name == "sans" -> asset("NotoSansSC.ttf", "'wght' $w")
                    name == "serif" -> asset("NotoSerifSC.ttf", "'wght' $w")
                    name == "kai" -> asset("LXGWWenKaiScreen.ttf", null)
                    name == "literata" -> asset(if (italic) "Literata-Italic.ttf" else "Literata.ttf", "'opsz' 14, 'wght' $w")
                    name.startsWith("user:") -> Typeface.Builder(File(userDir, name.substring(5))).build()
                    name.startsWith("file:") -> Typeface.Builder(File(name.substring(5))).build()
                    name == "mono" -> Typeface.MONOSPACE
                    else -> null
                } ?: throw IllegalStateException("字体无法载入")
            } catch (e: Throwable) { Logs.e("字体 $name 载入失败", e); if (name == "sans") Typeface.SANS_SERIF else get("sans", weight) }
        }
    }

    private fun asset(f: String, v: String?): Typeface? {
        val b = Typeface.Builder(App.ctx.assets, "fonts/$f")
        if (v != null) b.setFontVariationSettings(v)
        return b.build()
    }

    /** 检查一个文件是不是能用的字体。 */
    fun valid(f: File): Boolean = try {
        val h = ByteArray(4); f.inputStream().use { it.read(h) }
        val tag = ((h[0].toInt() and 255) shl 24) or ((h[1].toInt() and 255) shl 16) or ((h[2].toInt() and 255) shl 8) or (h[3].toInt() and 255)
        (tag == 0x00010000 || tag == 0x4F54544F || tag == 0x74727565 || tag == 0x74746366) && Typeface.Builder(f).build() != null
    } catch (e: Throwable) { false }

    fun userFonts(): List<String> = userDir.listFiles()?.filter { it.isFile && it.length() > 1000 }?.map { it.name }?.sorted() ?: emptyList()

    fun label(name: String): String = when {
        name == "sans" -> "思源黑体"; name == "serif" -> "思源宋体"; name == "kai" -> "霞鹜文楷"; name == "book" -> "书内字体"
        name == "auto" -> "自动"; name == "literata" -> "Literata"; name == "same" -> "与中文相同"
        name.startsWith("user:") -> name.substring(5).substringBeforeLast('.')
        else -> name
    }
}

/** 书内嵌入的字体：按字体族、粗细、斜体找到解压后的文件。 */
class BookFonts(private val files: Map<String, File>) {
    fun find(family: String, bold: Boolean, italic: Boolean): String? {
        for (f in family.split(',')) {
            val n = f.trim().trim('"', '\'').lowercase()
            (files["$n/$bold/$italic"] ?: files["$n/$bold/false"] ?: files["$n/false/$italic"] ?: files["$n/false/false"] ?: files["$n/true/false"])?.let { return "file:" + it.path }
        }
        return null
    }
}

/** 选定的正文字体组合。 */
class FontChoice(val cjk: String, val latin: String, val book: BookFonts?)

/** 安卓端的文字测量。绘制也用这里的画笔，保证量多宽就画多宽。实例不可跨线程共享。 */
class AndroidMeasurer(private val choice: FontChoice) : TextMeasurer {
    class Face(@JvmField val paint: TextPaint) { @JvmField val w = HashMap<Char, Float>(); @JvmField val b = HashMap<Char, FloatArray>() }

    private var tmp = FloatArray(512)
    private val one = CharArray(1)

    fun face(f: FontSpec): Face { (f.tag as Face?)?.let { return it }; return make(f).also { f.tag = it } }

    private fun make(f: FontSpec): Face {
        val embedded = f.family?.let { choice.book?.find(it, f.weight >= 600, f.italic) }
        var name = embedded ?: if (f.mono && !f.cjk) "mono" else if (f.cjk) choice.cjk else choice.latin
        var skew = false
        if (embedded == null && f.italic) {
            // 中文没有斜体的传统，强调改用楷体；西文字体自带斜体则用真斜体
            if (f.cjk) { if (name != "kai") name = "kai" else skew = true } else if (name != "literata") skew = true
        }
        val p = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
        p.hinting = Paint.HINTING_OFF
        p.textSize = f.size
        p.typeface = Faces.get(name, f.weight, f.italic)
        if (skew) p.textSkewX = -0.2f
        if (!Faces.variable(name) && f.weight > 420) {
            if (embedded == null || f.weight >= 600) { p.style = Paint.Style.FILL_AND_STROKE; p.strokeWidth = f.size * minOf(f.weight - 400, 320) * 0.00011f; p.strokeJoin = Paint.Join.ROUND }
        }
        // 思源字体的弯引号默认占一格，西文语境换成窄的；文楷相反，中文语境要换成宽的
        if (name == "sans" || name == "serif") { if (!f.cjk) p.fontFeatureSettings = "'pwid'" } else if (name == "kai" && f.cjk) p.fontFeatureSettings = "'fwid'"
        return Face(p)
    }

    override fun measure(text: CharArray, start: Int, end: Int, font: FontSpec, out: FloatArray, at: Int) {
        val fc = face(font)
        if (font.cjk) {
            for (i in start until end) {
                val c = text[i]
                out[at + i - start] = if (c.isLowSurrogate()) 0f else if (Cjk.isCjk(c) || c == '\u2014') font.size else fc.w.getOrPut(c) { one[0] = c; fc.paint.measureText(one, 0, 1) }
            }
        } else {
            val n = end - start
            if (tmp.size < n) tmp = FloatArray(n + 256)
            fc.paint.getTextWidths(text, start, n, tmp)
            System.arraycopy(tmp, 0, out, at, n)
            // 不换行空格常常不在字体里,系统会按上下文换别的字体来量,宽度飘忽;统一当普通空格
            for (i in 0 until n) if (text[start + i] == '\u00A0') out[at + i] = fc.w.getOrPut(' ') { one[0] = ' '; fc.paint.measureText(one, 0, 1) }
        }
    }

    private val rect = Rect()
    private fun blank(c: Char, f: FontSpec): FloatArray {
        val fc = face(f)
        return fc.b.getOrPut(c) {
            one[0] = c; fc.paint.getTextBounds(one, 0, 1, rect)
            floatArrayOf(rect.left.toFloat(), fc.paint.measureText(one, 0, 1) - rect.right)
        }
    }
    override fun leftBlank(c: Char, font: FontSpec) = blank(c, font)[0]
    override fun rightBlank(c: Char, font: FontSpec) = blank(c, font)[1]
}
