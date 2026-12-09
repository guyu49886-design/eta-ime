package com.eta.ime.pinyin

import android.content.Context
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader

/**
 * 轻量拼音候选引擎：全拼精确匹配 + 前缀补全 + 用户新词记忆。
 * 词库格式（assets/pinyin.txt，UTF-8）：
 *      ni 你 呢 尼
 *      nihao 你好
 * 想接完整词库时，把 Rime 词表按同样格式导出覆盖即可（见 docs/DESIGN.md）。
 * 简拼/双拼/九宫格是后续扩展点，接口已留在 [candidates]。
 */
class PinyinEngine(private val ctx: Context) {

    // LinkedHashMap 保序：词库按词频写入，前缀补全时高频词自然排前面
    private val dict = LinkedHashMap<String, MutableList<String>>()
    private val keyOrder = ArrayList<String>()
    // 简拼索引：首字母串 -> 高频词（ni hao -> nh）
    private val initials = HashMap<String, MutableList<String>>()
    private val userFile = File(ctx.filesDir, "user_words.txt")

    init {
        load()
    }

    private fun load() {
        try {
            ctx.assets.open("pinyin.txt").use { ins ->
                BufferedReader(InputStreamReader(ins, Charsets.UTF_8)).forEachLine { raw ->
                    val line = raw.trim()
                    if (line.isEmpty() || line.startsWith("#")) return@forEachLine
                    val parts = line.split(Regex("\\s+"))
                    if (parts.size < 2) return@forEachLine
                    val py = parts[0].lowercase()
                    if (!dict.containsKey(py)) keyOrder.add(py)
                    val list = dict.getOrPut(py) { ArrayList() }
                    parts.drop(1).forEach { w -> if (w.isNotBlank() && !list.contains(w)) list.add(w) }
                }
            }
        } catch (_: Exception) {
        }
        try {
            ctx.assets.open("pinyin_initials.txt").use { ins ->
                BufferedReader(InputStreamReader(ins, Charsets.UTF_8)).forEachLine { raw ->
                    val line = raw.trim()
                    if (line.isEmpty() || line.startsWith("#")) return@forEachLine
                    val parts = line.split(Regex("\\s+"))
                    if (parts.size < 2) return@forEachLine
                    initials[parts[0]] = parts.drop(1).toMutableList()
                }
            }
        } catch (_: Exception) {
        }
        try {
            if (userFile.exists()) {
                userFile.readLines().forEach { line ->
                    val p = line.trim().split(Regex("\\s+"))
                    if (p.size >= 2) {
                        if (!dict.containsKey(p[0])) keyOrder.add(p[0])
                        dict.getOrPut(p[0]) { ArrayList() }.add(0, p[1])
                    }
                }
            }
        } catch (_: Exception) {
        }
    }

    /** 用户选过的词提到最前，并记住拼音映射（下次能直接打出来） */
    fun learn(pinyin: String, word: String) {
        if (pinyin.isBlank() || word.isBlank()) return
        val list = dict.getOrPut(pinyin) { ArrayList() }
        list.remove(word)
        list.add(0, word)
        try {
            userFile.appendText("$pinyin $word\n")
        } catch (_: Exception) {
        }
    }

    fun candidates(input: String, limit: Int = 24): List<String> {
        val py = input.lowercase()
        if (py.isEmpty()) return emptyList()
        val out = LinkedHashSet<String>()
        // 纯声母输入（nh / zj / wm）直接走简拼索引
        val pureInitials = py.length >= 2 && py.none { it in "aeiou" }
        if (pureInitials) {
            initials[py]?.let { out.addAll(it.take(limit)) }
            if (out.isNotEmpty()) return out.toList().take(limit)
        }
        val exact = dict[py]
        // 1) 前两个单字（最常用）
        exact?.take(6)?.let { out.addAll(it) }
        // 2) 前缀词：keyOrder 是按词频写入的顺序，等于「该拼音最好词」的频率序
        if (out.size < limit) {
            for (k in keyOrder) {
                if (k == py || !k.startsWith(py)) continue
                dict[k]?.firstOrNull()?.let { out.add(it) }
                if (out.size >= limit) break
            }
        }
        // 3) 剩下的同音单字
        exact?.drop(6)?.let { out.addAll(it) }
        if (out.isEmpty()) out.add(py)
        return out.toList().take(limit)
    }
}
