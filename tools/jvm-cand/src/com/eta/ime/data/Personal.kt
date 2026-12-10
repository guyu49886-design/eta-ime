package com.eta.ime.data

import android.content.Context

/**
 * JVM 测试桩：**只**实现 PinyinEngine 用到的四个方法，用于不开设备验证候选排序。
 *
 * 生产版 Personal 把所有可变状态放在 companion 里（进程内共享、落盘 personal.json），
 * 这里保留同样的 companion 语义，但完全不碰磁盘——测试要的是排序，不是持久化。
 */
class Personal(@Suppress("UNUSED_PARAMETER") ctx: Context) {

    fun onPick(code: String, word: String) {
        val c = code.lowercase()
        val m = codes.getOrPut(c) { HashMap() }
        m[word] = (m[word] ?: 0) + 1
        picks.getOrPut(c) { HashMap() }[word] = System.currentTimeMillis()
        rev++
    }

    fun revision(): Int = rev

    fun boost(code: String, word: String): Int = codes[code.lowercase()]?.get(word) ?: 0

    /** 与生产版同口径：最近选中时间降序 → 次数降序 → 词序 */
    fun topFor(code: String, limit: Int): List<String> {
        val k = code.lowercase()
        val m = codes[k] ?: return emptyList()
        val p = picks[k]
        return m.entries
            .map { Triple(it.key, it.value, p?.get(it.key) ?: 0L) }
            .sortedWith(
                compareByDescending<Triple<String, Int, Long>> { it.third }
                    .thenByDescending { it.second }
                    .thenBy { it.first }
            )
            .take(limit).map { it.first }
    }

    fun warmup() {}

    companion object {
        val codes = HashMap<String, HashMap<String, Int>>()
        val picks = HashMap<String, HashMap<String, Long>>()
        var rev = 0
    }

    fun flush() {
        // 测试桩：落盘是 Android 侧行为，这里只保证 API 对齐
    }
}
