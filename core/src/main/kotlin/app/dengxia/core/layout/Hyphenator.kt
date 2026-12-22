package app.dengxia.core.layout

/** 英文断词(Liang 算法,使用 TeX 的 hyph-en-us 词表)。线程安全。 */
object Hyphenator {
    private const val MIN_LEFT = 2
    private const val MIN_RIGHT = 3

    // 用三个平行数组表示字典树:节点的 26+1 个子节点指针,和该节点的数字串
    private var child = IntArray(27 * 1024)
    private var values = arrayOfNulls<ByteArray>(1024)
    private var nodes = 1
    private val exceptions = HashMap<String, IntArray>()
    private val cache = object : LinkedHashMap<String, IntArray>(512, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, IntArray>) = size > 8000
    }
    private val NONE = IntArray(0)
    @Volatile private var ready = false

    private fun load() {
        synchronized(this) {
            if (ready) return
            res("en-us.pat.txt").forEach { insert(it) }
            res("en-us.hyp.txt").forEach { w ->
                val pts = ArrayList<Int>(); var n = 0
                for (c in w) if (c == '-') pts.add(n) else n++
                exceptions[w.replace("-", "")] = pts.toIntArray()
            }
            ready = true
        }
    }

    private fun res(n: String): List<String> = Hyphenator::class.java.getResourceAsStream("/hyph/$n")!!.bufferedReader().useLines { l -> l.map { it.trim() }.filter { it.isNotEmpty() && it[0] != '%' }.toList() }

    private fun idx(c: Char) = if (c == '.') 26 else c - 'a'

    private fun insert(p: String) {
        val v = ByteArray(p.length + 1); var n = 0; var node = 0
        for (c in p) {
            if (c.isDigit()) { v[n] = (c - '0').toByte(); continue }
            val k = idx(c); if (k !in 0..26) return
            var nx = child[node * 27 + k]
            if (nx == 0) {
                nx = nodes++
                if (nx * 27 + 27 > child.size) child = child.copyOf(child.size * 2)
                if (nx >= values.size) values = values.copyOf(values.size * 2)
                child[node * 27 + k] = nx
            }
            node = nx; n++
        }
        values[node] = v.copyOf(n + 1)
    }

    /** 返回可断位置(在第几个字母之后)。[word] 只含字母。 */
    fun points(word: String): IntArray {
        if (word.length < MIN_LEFT + MIN_RIGHT) return NONE
        if (!ready) load()
        synchronized(cache) { cache[word]?.let { return it } }
        val w = word.lowercase()
        val r = exceptions[w] ?: compute(w)
        synchronized(cache) { cache[word] = r }
        return r
    }

    private fun compute(w: String): IntArray {
        for (c in w) if (c !in 'a'..'z') return NONE
        val s = ".$w."; val lv = ByteArray(s.length + 1)
        for (i in s.indices) {
            var node = 0; var j = i
            while (j < s.length) {
                node = child[node * 27 + idx(s[j])]
                if (node == 0) break
                values[node]?.let { v -> for (k in v.indices) if (v[k] > lv[i + k]) lv[i + k] = v[k] }
                j++
            }
        }
        var n = 0; val out = IntArray(w.length)
        for (k in MIN_LEFT..w.length - MIN_RIGHT) if (lv[k + 1].toInt() and 1 == 1) out[n++] = k
        return if (n == 0) NONE else out.copyOf(n)
    }
}
