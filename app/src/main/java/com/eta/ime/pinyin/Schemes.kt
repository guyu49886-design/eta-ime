package com.eta.ime.pinyin

import android.content.Context
import java.io.BufferedReader
import java.io.InputStreamReader

/**
 * 双拼方案表：assets/shuangpin.txt 由 tools/gen_schemes.py 生成，
 * 内容只是「按键码 -> 全拼音节」的事实映射，运行期只做查表，不解码规则。
 *
 * 六套方案（ing 用 `;` 键的会在 27 键排布里自动补出分号键）：
 *   flypy 小鹤 / zrm 自然码 / mspy 微软 / sogou 搜狗 / abc 智能ABC / ziguang 紫光
 */
object Schemes {

    const val QP = "qp"

    /** 顺序即设置页展示顺序 */
    val LIST: List<Pair<String, String>> = listOf(
        QP to "全拼",
        "flypy" to "小鹤双拼",
        "zrm" to "自然码",
        "mspy" to "微软双拼",
        "sogou" to "搜狗双拼",
        "abc" to "智能ABC",
        "ziguang" to "紫光双拼",
    )

    fun label(id: String): String = LIST.firstOrNull { it.first == id }?.second ?: "全拼"

    fun isShuangpin(id: String): Boolean = id != QP && id.isNotEmpty()

    /** 微软 / 搜狗 / 紫光用 `;` 打 ing，键盘第二行要补一个分号键 */
    fun usesSemicolon(id: String): Boolean = id == "mspy" || id == "sogou" || id == "ziguang"

    /** 方案 -> (按键码 -> 全拼音节候选) */
    private val tables = HashMap<String, HashMap<String, List<String>>>()
    /** 方案 -> (首键 -> 该键开头的全部码)，用于「只打了一个键」时的前缀展开 */
    private val prefixes = HashMap<String, HashMap<Char, MutableList<String>>>()
    private var loaded = false

    @Synchronized
    fun ensureLoaded(ctx: Context) {
        if (loaded) return
        loaded = true
        try {
            ctx.assets.open("shuangpin.txt").use { ins ->
                BufferedReader(InputStreamReader(ins, Charsets.UTF_8)).forEachLine { raw ->
                    val line = raw.trim()
                    if (line.isEmpty() || line.startsWith("#")) return@forEachLine
                    val p = line.split('\t')
                    if (p.size < 3) return@forEachLine
                    val scheme = p[0]
                    val code = p[1].lowercase()
                    val sylls = p[2].split(',').filter { it.isNotBlank() }
                    if (code.isEmpty() || sylls.isEmpty()) return@forEachLine
                    tables.getOrPut(scheme) { HashMap() }[code] = sylls
                    prefixes.getOrPut(scheme) { HashMap() }
                        .getOrPut(code[0]) { ArrayList() }.add(code)
                }
            }
        } catch (_: Exception) {
        }
    }

    /**
     * 把一串双拼按键码解成全拼串（可能有多个候选）。
     * 最后一个键单独出现（半截输入）时按前缀展开，好让候选条立刻有东西。
     */
    fun decode(scheme: String, code: String): List<String> {
        val t = tables[scheme] ?: return listOf(code)
        var i = 0
        val parts = ArrayList<List<String>>(4)
        while (i < code.length) {
            val two = if (i + 2 <= code.length) code.substring(i, i + 2) else ""
            val c2 = if (two.isNotEmpty()) t[two] else null
            if (c2 != null) {
                parts.add(c2)
                i += 2
                continue
            }
            val one = code.substring(i, i + 1)
            val c1 = t[one]
            if (c1 != null) {
                parts.add(c1)
                i += 1
                continue
            }
            // 走到这里说明这一位不是完整码：按首键展开出所有可能的音节
            val pref = prefixes[scheme]?.get(one[0]) ?: return listOf(code)
            val sylls = LinkedHashSet<String>()
            pref.forEach { c -> t[c]?.let { sylls.addAll(it) } }
            if (sylls.isEmpty()) return listOf(code)
            parts.add(sylls.toList())
            i = code.length
        }
        if (parts.isEmpty()) return listOf(code)

        // 笛卡尔积，封顶 48 条，避免长码炸开
        var acc = listOf("")
        for (p in parts) {
            val next = ArrayList<String>(acc.size * p.size)
            for (a in acc) for (s in p) {
                next.add(a + s)
                if (next.size >= 48) break
            }
            acc = next
            if (acc.size >= 48) break
        }
        return acc
    }
}
